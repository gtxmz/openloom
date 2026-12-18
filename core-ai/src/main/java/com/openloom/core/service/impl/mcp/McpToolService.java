package com.openloom.core.service.impl.mcp;

import com.openloom.common.annotation.Cache;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.exception.NotLoginException;
import com.openloom.common.exception.PermissionException;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.dyapi.DyApiCrudEnum;
import com.openloom.core.domain.dyapi.DyApiTypeEnum;
import com.openloom.core.domain.dyapi.SysDyApiDTO;
import com.openloom.core.domain.dyapi.SysDyApiEntity;
import com.openloom.core.domain.mcp.*;
import com.openloom.core.domain.mcp.proxy.SysMcpToolEntityProxy;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.dyapi.IDynamicApiService;
import com.openloom.core.service.log.ILogService;
import com.openloom.core.service.mcp.*;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.LogPayloadMasker;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.Valid;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.SQLTimeoutException;
import java.util.*;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

/**
 * MCP 工具实现：工具定义（缓存，不含权限过滤）→ 权限过滤后的清单 → 调用（参数桥 + 只读策略 + 原执行器）。
 * <p>清单缓存只放"与调用者无关"的内容（含 inputSchema）；权限点过滤每次实时做，
 * 避免把某个用户的可见范围缓存给其他人。</p>
 */
@Valid
@Component
@XSlf4j
public class McpToolService extends BaseService<SysMcpToolEntity, SysMcpToolEntityProxy> implements IMcpToolService {
    /**
     * 结果文本上限（字符数，约 1MB UTF-8）
     */
    private static final int MAX_TEXT_LENGTH = 1024 * 1024;
    /**
     * 调用日志参数文本上限（UTF-8 字节数，8KB）
     */
    private static final int MAX_PENDING_ARGS_LENGTH = 8 * 1024;
    /**
     * 平台单次工具调用超时上限（秒）
     */
    private static final int MAX_TIMEOUT_SECONDS = 30;

    @Inject
    protected McpToolService self;
    @Inject
    protected IMcpServerService serverService;
    @Inject
    protected IMcpKeyService keyService;
    @Inject
    protected IDynamicApiService dyApiService;
    @Inject
    protected ILogService logService;

    /**
     * 服务内可调用工具定义（工具启用 + 接口已发布；不考虑调用者权限），带缓存。
     * 接口发布/停用/删除与工具变更都会清 {@link CacheKey#MCP_TOOL_TAG}。
     *
     * @param serverKey 服务键
     * @return 工具定义清单
     */
    @Cache(key = CacheKey.MCP_TOOL_LIST + "${serverKey}", seconds = 600, tags = CacheKey.MCP_TOOL_TAG)
    @NonNull
    public List<SysMcpToolDTO> listToolDefs(@Nullable String serverKey) {
        var server = serverService.getEnabledByKey(serverKey);
        if (server == null) {
            return List.of();
        }
        var tools = db.queryable(SysMcpToolEntity.class)
                .where(t -> {
                    t.serverId().eq(server.getId());
                    t.enable().eq(true);
                })
                .orderBy(t -> t.sort().asc())
                .orderBy(t -> t.createTime().asc())
                .toList();
        if (tools.isEmpty()) {
            return List.of();
        }
        var apiIds = tools.stream().map(SysMcpToolEntity::getApiId).filter(Objects::nonNull).distinct().toList();
        var apiById = db.queryable(SysDyApiEntity.class)
                .where(a -> {
                    a.id().in(apiIds);
                    a.enable().eq(true);
                    a.version().gt(0);
                })
                .select(SysDyApiDTO.class)
                .toList().stream()
                .collect(Collectors.toMap(SysDyApiDTO::getId, a -> a, (a, _) -> a));
        var prefix = StringUtils.isEmpty(server.getToolNamePrefix()) ? "" : server.getToolNamePrefix();
        var result = new ArrayList<SysMcpToolDTO>(tools.size());
        for (var tool : tools) {
            var api = apiById.get(tool.getApiId());
            if (api == null) {
                //绑定接口未发布/停用：工具不可见
                continue;
            }
            var dto = tool.toVo();
            dto.setApiName(api.getName());
            dto.setApiPath(api.getPath());
            dto.setApiType(api.getApiType());
            dto.setApiVersion(api.getVersion());
            dto.setApiPerms(api.getPerms());
            dto.setExternalName(prefix + tool.getToolName());
            dto.setInputSchema(McpSchemaBuilder.build(api.getParams()));
            result.add(dto);
        }
        return result;
    }

    @Override
    @NonNull
    public List<McpToolViewDTO> listTools(@Nullable String serverKey, @Nullable Long keyId) {
        var server = serverService.getEnabledByKey(serverKey);
        if (server == null) {
            return List.of();
        }
        var defs = self.listToolDefs(serverKey);
        if (keyId != null) {
            //外部调用：可见范围完全由密钥授权清单决定
            var authorized = keyService.authorizedToolIds(keyId, server.getId());
            if (authorized.isEmpty()) {
                return List.of();
            }
            return defs.stream()
                    .filter(def -> authorized.contains(def.getId()))
                    .map(def -> toView(def, server))
                    .toList();
        }
        return defs.stream()
                .filter(this::accessible)
                .map(def -> toView(def, server))
                .toList();
    }

    @Override
    @NonNull
    public List<McpToolViewDTO> listAiTools() {
        var result = new ArrayList<McpToolViewDTO>();
        for (var server : serverService.listAiEnabled()) {
            for (var def : self.listToolDefs(server.getServerKey())) {
                if (accessible(def)) {
                    result.add(toView(def, server));
                }
            }
        }
        return result;
    }

    /**
     * 转换对外视图
     *
     * @param def    工具定义
     * @param server 所属服务
     * @return 对外工具视图
     */
    private McpToolViewDTO toView(SysMcpToolDTO def, SysMcpServerDTO server) {
        var view = new McpToolViewDTO();
        view.setName(def.getExternalName());
        view.setTitle(StringUtils.isEmpty(def.getTitle()) ? def.getToolName() : def.getTitle());
        view.setDescription(def.getDescription());
        view.setInputSchema(def.getInputSchema());
        view.setServerKey(server.getServerKey());
        view.setReadonly(def.getReadonly());
        return view;
    }

    /**
     * 权限点可见性：接口未配置权限点=仅要求登录；配置了则要求调用者具备全部权限点
     *
     * @param def 工具定义
     * @return 可见返回true
     */
    private boolean accessible(SysMcpToolDTO def) {
        if (ListUtils.isEmpty(def.getApiPerms())) {
            return true;
        }
        return AuthSupport.hasPerms(def.getApiPerms()).isEmpty();
    }

    /**
     * 调用授权：携带密钥（外部调用）时按密钥授权清单校验；未携带（平台内 AI 调用）时按接口权限点校验
     *
     * @param def    工具定义
     * @param caller 调用方
     */
    private void assertCallable(SysMcpToolDTO def, @Nullable McpCaller caller) {
        if (caller != null && caller.keyId() != null) {
            if (!keyService.authorizedToolIds(caller.keyId(), def.getServerId()).contains(def.getId())) {
                throw new McpException(McpErrors.FORBIDDEN, "当前密钥未授权调用工具[" + def.getExternalName() + "]");
            }
            return;
        }
        if (!accessible(def)) {
            throw new McpException(McpErrors.FORBIDDEN, "缺少工具所需权限点");
        }
    }

    @Override
    @NonNull
    public McpToolCallResult call(@Nullable String serverKey, @Nullable String toolName,
                                  @Nullable Map<String, Object> arguments, @Nullable McpCaller caller) {
        var start = System.currentTimeMillis();
        var args = arguments == null ? Map.<String, Object>of() : arguments;
        var entry = new SysMcpCallLogEntity();
        entry.setServerKey(serverKey);
        entry.setToolName(toolName);
        entry.setTraceId(caller == null || StringUtils.isEmpty(caller.traceId()) ? IdUtils.getUUID() : caller.traceId());
        entry.setArgsDigest(digest(args));
        entry.setIp(caller == null ? null : caller.ip());
        entry.setKeyId(caller == null ? null : caller.keyId());
        entry.setSessionId(caller == null ? null : caller.sessionId());
        entry.setUserId(caller != null && caller.userId() != null ? caller.userId() : AuthSupport.getLoginId());
        McpToolCallResult result;
        try {
            result = doCall(serverKey, toolName, args, entry, caller);
        } catch (McpException e) {
            result = McpToolCallResult.failure(e.getCode(), e.getMessage());
        } catch (ArgumentException e) {
            result = McpToolCallResult.failure(McpErrors.INVALID_PARAMS, e.getMessage());
        } catch (PermissionException e) {
            result = McpToolCallResult.failure(McpErrors.FORBIDDEN, e.getMessage());
        } catch (NotLoginException e) {
            result = McpToolCallResult.failure(McpErrors.UNAUTHORIZED, "调用身份无效或已失效");
        } catch (BusinessException e) {
            result = McpToolCallResult.failure(McpErrors.INTERNAL_ERROR, message(e, "工具执行失败"));
        } catch (Exception e) {
            log.warn("[MCP] 工具[{}]执行异常", toolName, e);
            result = McpToolCallResult.failure(isTimeout(e) ? McpErrors.TIMEOUT : McpErrors.INTERNAL_ERROR,
                    isTimeout(e) ? "工具执行超时" : "工具执行失败");
        }
        entry.setCostMs((int) Math.min(Integer.MAX_VALUE, System.currentTimeMillis() - start));
        entry.setOk(result.ok());
        entry.setErrorCode(result.errorCode());
        entry.setRowCount(result.rowCount());
        if (!result.ok()) {
            var message = result.text();
            entry.setErrorMessage(message == null || message.length() <= 1000 ? message : message.substring(0, 1000));
        }
        logService.addMcpCallLog(entry);
        return result;
    }

    /**
     * 执行工具调用（异常由外层统一转结果与日志）
     *
     * @param serverKey 服务键
     * @param toolName  对外工具名
     * @param args      工具参数
     * @param entry     调用日志（回填接口ID）
     * @param caller    调用方（授权校验用）
     * @return 调用结果
     */
    private McpToolCallResult doCall(@Nullable String serverKey, @Nullable String toolName,
                                     Map<String, Object> args, SysMcpCallLogEntity entry, @Nullable McpCaller caller) {
        if (StringUtils.isEmpty(serverKey) || StringUtils.isEmpty(toolName)) {
            throw new McpException(McpErrors.INVALID_PARAMS, "服务键与工具名不能为空");
        }
        var server = serverService.getEnabledByKey(serverKey);
        if (server == null) {
            throw new McpException(McpErrors.SERVER_UNAVAILABLE, "MCP服务[" + serverKey + "]不存在或已停用");
        }
        var def = self.listToolDefs(serverKey).stream()
                .filter(d -> toolName.equals(d.getExternalName()))
                .findFirst().orElse(null);
        if (def == null) {
            throw new McpException(McpErrors.TOOL_NOT_FOUND, "工具[" + toolName + "]不存在或其绑定的接口未发布");
        }
        entry.setApiId(def.getApiId());
        assertCallable(def, caller);
        //鉴权通过后才落参数：脱敏 + 限长，未授权调用不留原始参数
        entry.setPendingArgs(pendingArgs(args));
        var api = dyApiService.getPublishedById(def.getApiId());
        if (api == null) {
            throw new McpException(McpErrors.TOOL_NOT_FOUND, "工具[" + toolName + "]绑定的接口未发布或已停用");
        }
        //只读工具拒绝写操作：SCRIPT 无法静态判定一律视为可写；SQL 由执行器限定只读
        if (Boolean.TRUE.equals(def.getReadonly()) && isWritable(api)) {
            throw new McpException(McpErrors.FORBIDDEN, "工具[" + toolName + "]为只读工具，不允许执行写操作");
        }
        McpArgumentBridge.validate(api.getParams(), args);
        var exec = McpArgumentBridge.toExecution(api, args, def.getMaxRows());
        api.setTimeout(resolveTimeout(api.getTimeout(), def.getTimeout()));
        //密钥调用不校验接口权限点（能调哪些工具由密钥授权清单决定）；平台内AI/管理调试仍按权限点校验
        var data = caller != null && caller.keyId() != null
                ? dyApiService.invokeForMcp(api, exec.query(), exec.body(), exec.header(), args)
                : dyApiService.invoke(api, null, exec.query(), exec.body(), exec.header(), args);
        var rowCount = rowCount(data);
        //限长序列化：超过上限即中止写出，不再生成完整 JSON 后再截断
        var json = JsonUtils.serializeLimited(data, MAX_TEXT_LENGTH);
        if (json.truncated()) {
            //超限截断：保留前缀让模型看到部分数据，同时以错误码告知结果不完整
            return McpToolCallResult.failure(McpErrors.RESULT_TOO_LARGE,
                    json.text() + "...（结果超过" + (MAX_TEXT_LENGTH / 1024) + "KB已截断）");
        }
        return McpToolCallResult.success(json.text(), rowCount);
    }

    /**
     * 参数落库文本：键名命中凭证关键字时值打码，Map/List/数组递归处理；超长只保留前缀。
     *
     * @param args 工具参数
     * @return 可落库的参数文本；序列化失败返回null（宁可不落也不改变调用结果）
     */
    @Nullable
    private String pendingArgs(Map<String, Object> args) {
        JsonUtils.LimitedJson json;
        try {
            json = JsonUtils.serializeLimited(maskArgs(args), MAX_PENDING_ARGS_LENGTH);
        } catch (Exception e) {
            log.warn("[MCP] 调用参数序列化失败，跳过参数落库", e);
            return null;
        }
        return json.truncated()
                ? json.text() + "...（参数超过" + (MAX_PENDING_ARGS_LENGTH / 1024) + "KB已截断）"
                : json.text();
    }

    /**
     * 参数脱敏：键名命中凭证关键字（password/token/secret/credential/authorization 等）时值替换为 ***，
     * 不修改原始参数对象（原始参数仍要交给执行器）
     *
     * @param value 参数值
     * @return 脱敏后的副本
     */
    @Nullable
    private Object maskArgs(@Nullable Object value) {
        if (value instanceof Map<?, ?> map) {
            var masked = new LinkedHashMap<Object, Object>(Math.max(map.size(), 1));
            map.forEach((k, v) -> masked.put(k, k instanceof String name && LogPayloadMasker.isSensitiveName(name)
                    ? (v == null ? null : LogPayloadMasker.MASK)
                    : maskArgs(v)));
            return masked;
        }
        if (value instanceof Collection<?> collection) {
            var masked = new ArrayList<Object>(collection.size());
            collection.forEach(item -> masked.add(maskArgs(item)));
            return masked;
        }
        if (value instanceof Object[] array) {
            var masked = new Object[array.length];
            for (int i = 0; i < array.length; i++) {
                masked[i] = maskArgs(array[i]);
            }
            return masked;
        }
        return value;
    }

    /**
     * 判断接口是否可能写数据
     *
     * @param api 接口配置
     * @return 可能写返回true
     */
    private boolean isWritable(SysDyApiDTO api) {
        var type = api.getApiType() == null ? DyApiTypeEnum.SCRIPT : api.getApiType();
        return switch (type) {
            //脚本无法静态判定，按可写处理
            case SCRIPT -> true;
            case TABLE -> api.getCrudType() != null
                    && api.getCrudType() != DyApiCrudEnum.LIST && api.getCrudType() != DyApiCrudEnum.DETAIL;
            //手写SQL由执行器强制只读
            case SQL -> false;
            //数据处理流不区分读写，一律放行（写风险由流程自身配置与数据源账号权限兜底）
            case DATA_FLOW -> false;
        };
    }

    /**
     * 计算实际超时：工具配置、接口配置与平台上限取最小；都为空取平台上限
     *
     * @param apiTimeout  接口配置超时
     * @param toolTimeout 工具配置超时
     * @return 超时秒数
     */
    private int resolveTimeout(@Nullable Integer apiTimeout, @Nullable Integer toolTimeout) {
        var value = MAX_TIMEOUT_SECONDS;
        if (apiTimeout != null && apiTimeout > 0) {
            value = Math.min(value, apiTimeout);
        }
        if (toolTimeout != null && toolTimeout > 0) {
            value = Math.min(value, toolTimeout);
        }
        return value;
    }

    /**
     * 结果行数（列表或分页结果才有）
     *
     * @param data 执行结果
     * @return 行数，非列表返回null
     */
    @Nullable
    private Integer rowCount(@Nullable Object data) {
        if (data instanceof List<?> list) {
            return list.size();
        }
        if (data instanceof com.easy.query.core.api.pagination.EasyPageResult<?> page && page.getData() != null) {
            return page.getData().size();
        }
        return null;
    }

    /**
     * 参数摘要：SHA-256 十六进制前16位（不落参数原文）
     *
     * @param args 工具参数
     * @return 摘要
     */
    private String digest(Map<String, Object> args) {
        try {
            var json = JsonUtils.serialize(args);
            var bytes = MessageDigest.getInstance("SHA-256").digest(json.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes).substring(0, 16);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 判断异常是否为超时
     *
     * @param e 异常
     * @return 超时返回true
     */
    private boolean isTimeout(Throwable e) {
        var current = e;
        while (current != null) {
            if (current instanceof TimeoutException || current instanceof SQLTimeoutException) {
                return true;
            }
            var msg = current.getMessage();
            if (msg != null && (msg.toLowerCase(Locale.ROOT).contains("timeout") || msg.contains("超时"))) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    /**
     * 异常消息（兜底默认文案）
     *
     * @param e        异常
     * @param fallback 默认文案
     * @return 异常消息
     */
    private String message(Throwable e, String fallback) {
        return StringUtils.isEmpty(e.getMessage()) ? fallback : e.getMessage();
    }
}
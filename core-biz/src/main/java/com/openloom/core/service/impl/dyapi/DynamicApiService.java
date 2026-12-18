package com.openloom.core.service.impl.dyapi;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.HttpStatus;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.exception.InsertException;
import com.openloom.common.exception.NotLoginException;
import com.openloom.common.exception.PermissionException;
import com.openloom.common.exception.UpdateException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.BeanUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.dataflow.engine.DefinitionValidator;
import com.openloom.dataflow.engine.DfDefinition;
import com.openloom.core.dataflow.engine.DfTableColumnsEnricher;
import com.openloom.dataflow.engine.FlowRunSpec;
import com.openloom.dataflow.engine.TriggerContext;
import com.openloom.dataflow.engine.node.NodeScene;
import com.openloom.dataflow.engine.node.builtin.DfApiOutNode;
import com.openloom.dataflow.spi.DfOwnerTypeEnum;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import com.openloom.core.service.dataflow.IDataFlowRunService;
import com.openloom.core.utils.ContextUtils;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.core.kernel.common.VersionListDTO;
import com.openloom.core.domain.dyapi.DyApiDebugDTO;
import com.openloom.core.domain.dyapi.DyApiDebugResult;
import com.openloom.core.domain.dyapi.DyApiCrudEnum;
import com.openloom.core.domain.dyapi.DyApiField;
import com.openloom.core.domain.dyapi.DyApiOriginEnum;
import com.openloom.core.domain.dyapi.DyApiParam;
import com.openloom.core.domain.dyapi.DyApiParamLocationEnum;
import com.openloom.core.domain.dyapi.DyApiParamTypeEnum;
import com.openloom.core.domain.dyapi.DyApiQuery;
import com.openloom.core.domain.dyapi.DyApiTableMeta;
import com.openloom.core.domain.dyapi.DyApiTypeEnum;
import com.openloom.core.domain.dyapi.DyApiValidateResultDTO;
import com.openloom.core.domain.dyapi.SysDyApiDTO;
import com.openloom.core.domain.dyapi.SysDyApiEntity;
import com.openloom.core.domain.dyapi.SysDynamicApiVersionDTO;
import com.openloom.core.domain.dyapi.SysDynamicApiVersionEntity;
import com.openloom.core.domain.dyapi.proxy.SysDyApiEntityProxy;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.domain.bizDesign.SysBizDataModelEntity;
import com.openloom.core.domain.mcp.SysMcpToolEntity;
import com.openloom.core.domain.user.SimpleSysUserDTO;
import com.openloom.core.script.OpenloomScripts;
import com.openloom.core.script.ScriptIdentity;
import com.openloom.core.script.ScriptScene;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.dyapi.IDynamicApiService;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.utils.VersionUtils;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.liquor.eval.CodeSpec;
import org.noear.liquor.eval.ParamSpec;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.util.MultiMap;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.io.IOException;
import java.math.BigInteger;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Component
@XSlf4j
@Valid
public class DynamicApiService extends BaseService<SysDyApiEntity, SysDyApiEntityProxy> implements IDynamicApiService, TableSyncProvider {
    @Inject
    protected DynamicApiService self;
    @Inject
    protected DyApiTableExecutor tableExecutor;
    @Inject
    protected DyApiSqlExecutor sqlExecutor;
    @Inject
    protected IUserService userService;
    /**
     * 数据处理流运行服务（DATA_FLOW 类型接口执行）
     */
    @Inject
    protected IDataFlowRunService dataFlowRunService;
    /**
     * 数据处理流定义校验器（DATA_FLOW 类型发布校验）
     */
    @Inject
    protected DefinitionValidator streamValidator;
    protected final Map<String, CodeSpec> codeSpecCache = new ConcurrentHashMap<>();
    protected final String businessName = "动态接口";
    /**
     * 业务数据模型元数据表（动态接口禁止写入）
     */
    private static final String BIZ_DATA_MODEL_TABLE = "sys_biz_data_model";
    protected static final List<String> EXIST_PATH = List.of("/getById", "/list", "/saveDraft", "/publish", "/getVersions"
            , "/restoreVersion", "/deleteVersion", "/delete", "/changeStatus"
            , "/debug", "/inferFields", "/metaTables", "/metaColumns", "/responseFields", "/validateDraft");
    public static final Class<?>[] SYNC_TABLES = {SysDyApiEntity.class, SysDynamicApiVersionEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    @Override
    @Cache(key = CacheKey.DY_API_ID + ":${id}", seconds = 16 * 3600, tags = CacheKey.DY_API_TAG)
    public SysDyApiDTO getById(@NotNull(message = "接口ID不能为空") Long id) {
        var result = queryById(id, SysDyApiDTO.class);
        AssertUtils.notNull(result, "接口ID[" + id + "]不存在");
        result.setHasDraft(result.getDraftUpdateTime() != null);
        result.setLatestVersion(VersionUtils.latestVersion(result.getVersion(), maxApiVersionRow(id)));
        if (Boolean.TRUE.equals(result.getHasDraft())) {
            var draft = query(dyApi -> dyApi.id().eq(id)).select(dyApi -> dyApi.FETCHER.draftDefinition()).firstOrNull();
            result.setDraftDefinition(draft == null ? null : draft.getDraftDefinition());
        }
        if (resolveApiType(result) == DyApiTypeEnum.DATA_FLOW) {
            var flow = query(dyApi -> dyApi.id().eq(id)).select(dyApi -> dyApi.FETCHER.flowDefinition()).firstOrNull();
            result.setFlow(flow == null ? null : flowParse(flow.getFlowDefinition()));
            //编辑页只回显已解析的 flow 对象；flowDefinition 属运行时/版本比对内部字段，回传会让旧定义随保存请求回流
            result.setFlowDefinition(null);
        }
        return result;
    }

    @Override
    public EasyPageResult<SysDyApiDTO> getPageList(@Validated @NotNull(message = "请求参数不能为null") DyApiQuery query) {
        var page = query()
                .whereObject(query)
                .orderByObject(query.getSortParam() != null, query.getSortParam())
                .select(SysDyApiDTO.class)
                .toPageResult(query.getPageNum(), query.getPageSize());
        var list = page.getData();
        var ids = list.stream().filter(item -> item.getId() != null).map(SysDyApiDTO::getId).toList();
        Map<Long, Integer> maxVersionByApi = new HashMap<>();
        if (!ids.isEmpty()) {
            var rows = db.queryable(SysDynamicApiVersionEntity.class)
                    .where(v -> v.apiId().in(ids))
                    .select(SysDynamicApiVersionDTO.class)
                    .toList();
            for (var row : rows) {
                if (row.getApiId() != null && row.getVersion() != null) {
                    maxVersionByApi.merge(row.getApiId(), row.getVersion(), Math::max);
                }
            }
        }
        for (var item : list) {
            item.setHasDraft(item.getDraftUpdateTime() != null);
            item.setLatestVersion(VersionUtils.latestVersion(item.getVersion(), maxVersionByApi.get(item.getId())));
        }
        return page;
    }

    @Override
    public Object execute(Context ctx, @NotBlank(message = "prefix不能为空") String prefix) {
        var path = ctx.path().substring(prefix.length());
        //即便类内部间调用也要获取bean后再调，否则AOP失效，缓存不起作用
        long perfStart = System.currentTimeMillis();
        var dto = self.getByPath(path);
        // 性能埋点：按路径取接口定义（走缓存）耗时（DEBUG 级别按需开启）
        log.debug("[DF-PERF] api getByPath path={} cost={}ms", path, System.currentTimeMillis() - perfStart);
        if (dto == null) {
            return apiNotFound(prefix + path);
        }
        HttpServletRequest request = null;
        try {
            request = (HttpServletRequest) ctx.request();
        } catch (Exception _) {
        }
        return invoke(dto, ctx.method(), getQueryParams(ctx), getBodyText(ctx), getHeaderMap(ctx),
                null, request, ctx);
    }

    /**
     * 统一执行入口（HTTP 与 MCP 共用）：方法校验、访问控制、平台写保护与三类执行器
     *
     * @param dto        接口配置
     * @param httpMethod HTTP 请求方法；null=调用方无方法语义（MCP），跳过方法匹配
     * @param query      URL/表单参数（每键首值）
     * @param body       请求体原文
     * @param header     请求头（每键首值）
     * @param args       脚本额外参数（MCP 工具 arguments 原对象）；HTTP 调用为 null
     * @return 执行结果
     */
    public Object invoke(SysDyApiDTO dto, @Nullable String httpMethod,
                         Map<String, String> query, @Nullable String body,
                         Map<String, String> header, @Nullable Map<String, Object> args) {
        return invoke(dto, httpMethod, query, body, header, args, null, null, false);
    }

    /**
     * MCP 调用执行入口：身份由密钥归属账号建立，不校验接口配置的权限点
     * （能调用哪些工具由密钥授权清单决定），平台写保护/租户注入/只读判定等约束不变
     */
    @Override
    public Object invokeForMcp(SysDyApiDTO dto, Map<String, String> query, @Nullable String body,
                               Map<String, String> header, @Nullable Map<String, Object> args) {
        return invoke(dto, null, query, body, header, args, null, null, true);
    }

    /**
     * 统一执行入口（带 HTTP 上下文：脚本内 request/context 仍可访问）
     *
     * @param dto        接口配置
     * @param httpMethod HTTP 请求方法；null=调用方无方法语义（MCP），跳过方法匹配
     * @param query      URL/表单参数（每键首值）
     * @param body       请求体原文
     * @param header     请求头（每键首值）
     * @param args       脚本额外参数（MCP 工具 arguments 原对象）
     * @param request    HTTP 请求对象（仅 HTTP 调用提供，供脚本访问）
     * @param context    请求上下文（仅 HTTP 调用提供，供脚本访问）
     * @return 执行结果
     */
    public Object invoke(SysDyApiDTO dto, @Nullable String httpMethod,
                         Map<String, String> query, @Nullable String body,
                         Map<String, String> header, @Nullable Map<String, Object> args,
                         @Nullable HttpServletRequest request, @Nullable Context context) {
        return invoke(dto, httpMethod, query, body, header, args, request, context, false);
    }

    private Object invoke(SysDyApiDTO dto, @Nullable String httpMethod,
                          Map<String, String> query, @Nullable String body,
                          Map<String, String> header, @Nullable Map<String, Object> args,
                          @Nullable HttpServletRequest request, @Nullable Context context, boolean mcpMode) {
        if (httpMethod != null && dto.getMethods() != null && !dto.getMethods().contains(httpMethod)) {
            return apiNotFound(dto.getPath());
        }
        long perfStart = System.currentTimeMillis();
        //访问控制：未登录仅允许显式开启匿名且未配置权限点的只读接口；MCP 调用不校验接口权限点
        authenticate(dto, mcpMode);
        long perfAuth = System.currentTimeMillis();
        //动态接口不得写平台业务数据（登录态同样禁止）：业务数据写入只能走工作流
        assertNotPlatformBizWrite(dto);
        long perfBiz = System.currentTimeMillis();
        var apiType = resolveApiType(dto);
        Object result = switch (apiType) {
            case SCRIPT -> OpenloomScripts.evalDynamicApi(ScriptScene.DYNAMIC_API, getCodeSpecByScript(dto.getScript()),
                    getScriptParams(header, body, args, request, context), dto.getTimeout(),
                    ScriptIdentity.of("sys_dynamic_api", dto.getId(), "script", dto.getVersion()));
            case TABLE -> tableExecutor.execute(dto, query, body);
            case SQL -> sqlExecutor.execute(dto, query, body, header);
            case DATA_FLOW -> executeFlow(dto, query, body, header);
        };
        // 性能埋点：鉴权、平台写保护与执行器耗时（DEBUG 级别按需开启）
        log.debug("[DF-PERF] api invoke path={} type={} auth={}ms bizCheck={}ms exec={}ms",
                dto.getPath(), apiType, perfAuth - perfStart, perfBiz - perfAuth,
                System.currentTimeMillis() - perfBiz);
        return result;
    }

    /**
     * 执行数据处理流接口：按当前生效定义构建运行规格，运行结束后按「接口输出」节点组装响应
     *
     * @param dto    接口配置（flowDefinition=当前生效定义）
     * @param query  URL/表单参数（进入变量通道的 query 变量）
     * @param body   请求体原文（进入变量通道的 body/jsonBody 变量）
     * @param header 请求头（进入变量通道的 header 变量）
     * @return 数据行模式=行列表；变量模式=所选变量映射；异步模式=运行实例标识
     */
    private Object executeFlow(SysDyApiDTO dto, Map<String, String> query, @Nullable String body,
                               Map<String, String> header) {
        AssertUtils.notEmpty(dto.getFlowDefinition(), "接口[" + dto.getName() + "]尚未发布数据处理流定义");
        var user = AuthSupport.getUserInfo();
        var trigger = TriggerContext.api(AuthSupport.getLoginId(), user == null ? null : user.getName(),
                AuthSupport.getCompId(), ContextUtils.getIp(),
                DyApiSqlExecutor.buildContext(query, body, header), dto.getId());
        var spec = new FlowRunSpec(DfOwnerTypeEnum.API, dto.getId(), dto.getVersion(),
                dto.getFlowDefinition(), trigger);
        if (Boolean.TRUE.equals(dto.getAsyncEnabled())) {
            return Map.of("runId", dataFlowRunService.runDefinitionAsync(spec),
                    "status", DfRunStatusEnum.RUNNING.name());
        }
        var result = dataFlowRunService.runDefinition(spec);
        if (result.getStatus() == DfRunStatusEnum.FAILED) {
            throw new BusinessException("数据处理流执行失败",
                    StringUtils.isEmpty(result.getErrorMessage()) ? null : result.getErrorMessage());
        }
        if (result.getStatus() == DfRunStatusEnum.WAITING_PLUGIN) {
            throw new BusinessException("数据处理流等待插件装载",
                    StringUtils.isEmpty(result.getErrorMessage()) ? null : result.getErrorMessage());
        }
        if (DfApiOutNode.MODE_VARS.equals(result.getOutputMode())) {
            var vars = result.getVars() == null ? Map.<String, Object>of() : result.getVars();
            var selected = new LinkedHashMap<String, Object>();
            if (result.getOutputVars() != null) {
                for (var name : result.getOutputVars()) {
                    selected.put(name, vars.get(name));
                }
            }
            return selected;
        }
        return result.getOutput() == null ? List.of() : result.getOutput();
    }

    /**
     * 动态接口运行时访问控制：登录态按接口配置的权限点校验（未配置=仅要求登录）；
     * MCP 调用不校验接口权限点（工具授权清单已在调用链路前置校验），但必须有登录身份；
     * 未登录仅允许接口显式开启匿名访问且未配置权限点，并且只能执行只读操作
     *
     * @param dto     接口配置
     * @param mcpMode 是否 MCP 调用入口（true=跳过接口权限点校验）
     * @throws NotLoginException     未登录且接口未开启匿名/匿名接口仍要求权限点时抛出（401）
     * @throws PermissionException   登录态缺少接口权限点，或匿名请求执行写操作时抛出
     */
    private void authenticate(SysDyApiDTO dto, boolean mcpMode) {
        var loginId = AuthSupport.getLoginId();
        if (loginId != null) {
            if (shouldCheckPerms(mcpMode, dto.getPerms())) {
                var msg = AuthSupport.hasPerms(dto.getPerms());
                if (!msg.isEmpty()) {
                    throw new PermissionException("缺少权限[" + msg + "]");
                }
            }
            return;
        }
        //MCP 调用必须带密钥归属账号身份，走到这里说明身份未建立
        if (mcpMode) {
            throw new NotLoginException();
        }
        //未登录：接口必须显式开启匿名访问，且不能要求权限点（匿名请求无法具备权限点）
        if (!Boolean.TRUE.equals(dto.getAnonymous()) || ListUtils.isNotEmpty(dto.getPerms())) {
            throw new NotLoginException();
        }
        assertAnonymousReadOnly(dto);
    }

    /**
     * 是否需要校验接口权限点：MCP 调用由密钥授权清单决定可用工具，不再叠加接口权限点
     *
     * @param mcpMode 是否 MCP 调用入口
     * @param perms   接口配置的权限点
     * @return true=需要按权限点校验
     */
    static boolean shouldCheckPerms(boolean mcpMode, @Nullable List<String> perms) {
        return !mcpMode && ListUtils.isNotEmpty(perms);
    }

    /**
     * 匿名请求只读校验：脚本一律拒绝；表绑定仅允许列表/详情；手写SQL由执行器限定为查询语句；
     * 数据处理流定义为匿名时不得包含写节点
     *
     * @param dto 接口配置
     * @throws PermissionException 匿名请求尝试写操作或执行脚本时抛出
     */
    private void assertAnonymousReadOnly(SysDyApiDTO dto) {
        switch (resolveApiType(dto)) {
            case SCRIPT -> throw new PermissionException("匿名接口不允许执行脚本，请登录后访问");
            case TABLE -> {
                var crudType = dto.getCrudType();
                AssertUtils.isTrue(crudType == DyApiCrudEnum.LIST || crudType == DyApiCrudEnum.DETAIL,
                        "匿名接口仅允许只读操作（列表/详情）");
            }
            case SQL -> {
                //SQL 执行器统一限定为只读查询语句
            }
            case DATA_FLOW -> {
                var definition = StringUtils.isNotEmpty(dto.getFlowDefinition())
                        ? dto.getFlowDefinition() : flowJsonOf(dto);
                AssertUtils.notEmpty(definition, "接口[" + dto.getName() + "]尚未发布数据处理流定义");
                var writeNode = streamValidator.findWriteNode(streamValidator.parse(definition));
                AssertUtils.isNull(writeNode, "匿名接口的数据处理流不能包含写节点[" + writeNode + "]，请登录后访问");
            }
        }
    }

    /**
     * 平台业务数据写保护：表绑定类写操作的目标表命中模型元数据表或任一业务数据模型物理表时拒绝
     * （业务数据写入只能走工作流，动态接口不得绕过）
     *
     * @param dto 接口配置
     * @throws ArgumentException 目标表属于平台业务数据时抛出
     */
    private void assertNotPlatformBizWrite(SysDyApiDTO dto) {
        if (resolveApiType(dto) != DyApiTypeEnum.TABLE) {
            return;
        }
        var crudType = dto.getCrudType();
        if (crudType != DyApiCrudEnum.ADD && crudType != DyApiCrudEnum.UPDATE && crudType != DyApiCrudEnum.DELETE) {
            return;
        }
        var tableName = dto.getTableName();
        if (StringUtils.isEmpty(tableName)) {
            return;
        }
        var table = tableName.trim();
        AssertUtils.isFalse(BIZ_DATA_MODEL_TABLE.equalsIgnoreCase(table),
                "动态接口不允许写入数据模型元数据表[" + table + "]");
        //业务数据物理表名 = 数据模型code
        var exists = db.queryable(SysBizDataModelEntity.class)
                .where(model -> model.code().toUpper().eq(table.toUpperCase()))
                .any();
        AssertUtils.isFalse(exists, "动态接口不允许写入业务数据模型表[" + table + "]，业务数据写入请走工作流");
    }

    @Override
    @Nullable
    public SysDyApiDTO getPublishedById(@Nullable Long apiId) {
        if (apiId == null) {
            return null;
        }
        return query(dyApi -> {
            dyApi.id().eq(apiId);
            dyApi.enable().eq(true);
            dyApi.version().gt(0);
        }).select(SysDyApiDTO.class).firstOrNull();
    }

    @Cache(key = CacheKey.DY_API_PATH + ":${path}", seconds = 16 * 3600, tags = CacheKey.DY_API_TAG)
    public SysDyApiDTO getByPath(String path) {
        if (StringUtils.isEmpty(path)) {
            return null;
        }
        return query(dyApi -> {
            dyApi.path().toUpper().eq(path.toUpperCase());
            dyApi.enable().eq(true);
            dyApi.version().gt(0);
            //MCP 服务内建接口只能由 MCP 调用，不可被外部 HTTP 路径访问
            dyApi.origin().ne(DyApiOriginEnum.MCP);
        }).select(SysDyApiDTO.class).firstOrNull();
    }

    /**
     * 动态接口管理面来源断言：MCP 服务内建接口不允许通过动态接口端点管理
     *
     * @param dto 保存/发布请求（按 id 查库；新增按请求来源判定）
     * @throws ArgumentException 命中 MCP 来源时抛出
     */
    @Override
    public void assertHttpOrigin(@Nullable SysDyApiDTO dto) {
        if (dto == null) {
            return;
        }
        if (dto.getId() == null) {
            if (dto.getOrigin() == DyApiOriginEnum.MCP) {
                throw new ArgumentException("MCP服务内建接口请在MCP服务中维护");
            }
            return;
        }
        assertHttpOriginByIds(List.of(dto.getId()));
    }

    /**
     * 按ID校验接口均非 MCP 来源
     *
     * @param ids 接口ID清单
     * @throws ArgumentException 存在 MCP 来源接口时抛出
     */
    @Override
    public void assertHttpOriginByIds(@Nullable List<Long> ids) {
        if (ListUtils.isEmpty(ids)) {
            return;
        }
        var mcpIds = query(dyApi -> dyApi.id().in(ids)).select(dyApi -> dyApi.FETCHER.origin()).toList()
                .stream().filter(item -> item.getOrigin() == DyApiOriginEnum.MCP)
                .map(SysDyApiEntity::getId).toList();
        if (!mcpIds.isEmpty()) {
            throw new ArgumentException("接口ID[" + mcpIds.get(0) + "]由MCP服务创建，请到MCP服务中维护");
        }
    }

    /**
     * 保存 MCP 服务内建接口并自动发布：仅 MCP 域调用
     * <p>来源固定 MCP、启用、方法 POST、无权限点、非匿名；路径为空时自动生成；
     * 名称为空取「MCP工具」，与既有接口重名时追加短后缀保证全局唯一</p>
     *
     * @param dto 接口配置
     * @return 接口ID
     * @throws ArgumentException 目标记录不是 MCP 内建接口时抛出
     */
    @Override
    public Long saveMcpApi(@NotNull(message = "接口定义不能为空") SysDyApiDTO dto) {
        var mcpDto = BeanUtils.copyProperties(dto, SysDyApiDTO.class);
        if (mcpDto.getId() != null) {
            assertMcpOrigin(mcpDto.getId());
        }
        var rawName = mcpDto.getName() == null ? "" : mcpDto.getName().trim();
        var name = rawName.length() > 40 ? rawName.substring(0, 40) : rawName;
        if (name.isEmpty()) {
            name = "MCP工具";
        }
        if (mcpDto.getId() == null) {
            var target = name;
            var exists = query(dyApi -> dyApi.name().toUpper().eq(target.toUpperCase())).any();
            if (exists) {
                name = target + "-" + Math.abs(IdUtils.getId() % 10000);
            }
            mcpDto.setName(name);
        }
        mcpDto.setOrigin(DyApiOriginEnum.MCP);
        mcpDto.setEnable(true);
        mcpDto.setMethods(List.of("POST"));
        mcpDto.setPerms(null);
        mcpDto.setAnonymous(false);
        if (StringUtils.isEmpty(mcpDto.getPath())) {
            var suffix = mcpDto.getId() != null ? mcpDto.getId() : IdUtils.getId();
            mcpDto.setPath("/_mcp/" + suffix);
        }
        var apiId = self.saveDraft(mcpDto);
        var publishDto = BeanUtils.copyProperties(mcpDto, SysDyApiDTO.class);
        publishDto.setId(apiId);
        self.publish(publishDto);
        return apiId;
    }

    /**
     * 按ID取 MCP 服务内建接口（工具编辑回显）
     *
     * @param apiId 接口ID
     * @return 接口配置；不存在或非 MCP 来源返回null
     */
    @Override
    @Nullable
    public SysDyApiDTO getMcpApiById(@Nullable Long apiId) {
        if (apiId == null) {
            return null;
        }
        var dto = self.getById(apiId);
        return dto != null && dto.getOrigin() == DyApiOriginEnum.MCP ? dto : null;
    }

    /**
     * 清理无工具引用的 MCP 内建接口（逻辑删除）
     *
     * @param apiIds 候选接口ID
     */
    @Override
    public void deleteOrphanMcpApis(@Nullable Collection<Long> apiIds) {
        if (apiIds == null || apiIds.isEmpty()) {
            return;
        }
        var candidates = apiIds.stream().filter(Objects::nonNull).distinct().toList();
        if (candidates.isEmpty()) {
            return;
        }
        var mcpIds = query(dyApi -> dyApi.id().in(candidates)).select(dyApi -> dyApi.FETCHER.origin()).toList()
                .stream().filter(item -> item.getOrigin() == DyApiOriginEnum.MCP)
                .map(SysDyApiEntity::getId).toList();
        if (mcpIds.isEmpty()) {
            return;
        }
        var referenced = db.queryable(SysMcpToolEntity.class)
                .where(tool -> tool.apiId().in(mcpIds))
                .select(tool -> tool.FETCHER.apiId()).toList()
                .stream().map(SysMcpToolEntity::getApiId).filter(Objects::nonNull).collect(Collectors.toSet());
        var orphans = mcpIds.stream().filter(id -> !referenced.contains(id)).toList();
        if (!orphans.isEmpty()) {
            self.delete(orphans);
        }
    }

    /**
     * 校验目标记录为 MCP 内建接口
     *
     * @param apiId 接口ID
     * @throws ArgumentException 记录不存在或非 MCP 来源时抛出
     */
    private void assertMcpOrigin(@NotNull(message = "接口ID不能为空") Long apiId) {
        var row = query(dyApi -> dyApi.id().eq(apiId)).select(dyApi -> dyApi.FETCHER.origin()).firstOrNull();
        AssertUtils.notNull(row, "接口ID[" + apiId + "]不存在");
        AssertUtils.isTrue(row.getOrigin() == DyApiOriginEnum.MCP,
                "该工具绑定的不是MCP内建接口，不允许在MCP内修改其定义");
    }

    @Override
    @Lock(value = LockKey.DY_API_EDIT, name = businessName)
    @Transaction
    @CacheRemove(keys = CacheKey.DY_API_ID + ":${dto.id}", tags = CacheKey.DY_API_TAG)
    public Long saveDraft(@NotNull(message = "请求参数不能为null") SysDyApiDTO dto) {
        AssertUtils.notEmpty(dto.getName(), "接口名称不能为空");
        AssertUtils.notEmpty(dto.getPath(), "接口路径不能为空");
        AssertUtils.notNull(dto.getEnable(), "`是否启用`不能为空");
        var old = checkDTO(dto);
        checkParams(dto.getParams());
        //表绑定类草稿与发布同口径复核目标表/操作类型/租户列白名单（配置不完整时留给发布校验）
        if (resolveApiType(dto) == DyApiTypeEnum.TABLE && StringUtils.isNotEmpty(dto.getTableName())
                && dto.getCrudType() != null) {
            dto.setResponseFields(tableExecutor.validateAndFilterFields(dto));
            assertNotPlatformBizWrite(dto);
        }
        enrichDesignFlow(dto, false);
        var definition = buildDefinition(dto);
        if (dto.getId() == null) {
            var entity = dto.toEntity();
            entity.setId(IdUtils.getId());
            entity.setOrigin(dto.getOrigin() == null ? DyApiOriginEnum.HTTP : dto.getOrigin());
            entity.setVersion(0);
            entity.setMaxVersion(0);
            entity.setAnonymous(Boolean.TRUE.equals(dto.getAnonymous()));
            entity.setDraftDefinition(definition);
            entity.setDraftUpdateTime(LocalDateTime.now());
            if (insert(entity) == 0) {
                throw new InsertException();
            }
            codeSpecCache.remove(entity.getPath());
            return entity.getId();
        }
        var oldPath = old.getPath();
        applyMeta(old, dto);
        old.setDraftDefinition(definition);
        old.setDraftUpdateTime(LocalDateTime.now());
        if (update(old) == 0) {
            throw new UpdateException();
        }
        //草稿未发布，路径上的脚本缓存一律清掉，等发布时再编译重建
        removeCodeSpec(oldPath);
        removeCodeSpec(old.getPath());
        return old.getId();
    }

    @Override
    @Lock(value = LockKey.DY_API_EDIT, name = businessName)
    @Transaction
    @CacheRemove(keys = CacheKey.DY_API_ID + ":${dto.id}", tags = CacheKey.DY_API_TAG + "," + CacheKey.MCP_TOOL_TAG)
    public boolean publish(@Validated @NotNull(message = "请求参数不能为null") SysDyApiDTO dto) {
        AssertUtils.notNull(dto.getId(), "接口ID不能为空");
        var entity = checkDTO(dto);
        var oldPath = entity.getPath();
        var hasDraft = StringUtils.isNotEmpty(entity.getDraftDefinition());
        //列表页发布只同步元数据（metaOnly）：设计内容取草稿/当前生效版本，避免 methods 等必填元数据被误判为设计内容
        var content = Boolean.TRUE.equals(dto.getMetaOnly()) || !carriesDesign(dto)
                ? hasDraft ? entity.getDraftDefinition() : buildDefinition(entityDesign(entity))
                : buildDefinition(dto);
        var design = toDesignDto(content);
        //仅元数据发布（列表页开关等）不触碰流定义，避免新增快照误判内容变更而建新版本
        if (!Boolean.TRUE.equals(dto.getMetaOnly())) {
            enrichDesignFlow(design, carriesDesign(dto));
        }
        checkParams(design.getParams());
        var codeSpec = checkByType(design);
        //发布与运行时同口径：表绑定写操作不得命中平台业务数据物理表
        assertNotPlatformBizWrite(design);
        content = buildDefinition(design);
        var changed = VersionUtils.shouldCreateVersion(hasDraft, entity.getVersion(),
                content, buildDefinition(entityDesign(entity)));
        applyMeta(entity, dto);
        if (!changed) {
            if (update(entity) == 0) {
                throw new UpdateException();
            }
            refreshCodeSpec(oldPath, entity.getPath(), codeSpec);
            OpenloomScripts.discard("sys_dynamic_api", entity.getId(), "script");
            return false;
        }
        var next = VersionUtils.nextVersion(entity.getMaxVersion(), entity.getVersion(), maxApiVersionRow(entity.getId()));
        var ver = new SysDynamicApiVersionEntity();
        ver.setId(IdUtils.getId());
        ver.setApiId(entity.getId());
        ver.setVersion(next);
        ver.setDefinition(content);
        if (db.insertable(ver).executeRows() == 0) {
            throw new InsertException();
        }
        applyDefinition(entity, design);
        entity.setVersion(next);
        entity.setMaxVersion(next);
        entity.setDraftDefinition(null);
        entity.setDraftUpdateTime(null);
        if (update(entity) == 0) {
            throw new UpdateException();
        }
        refreshCodeSpec(oldPath, entity.getPath(), codeSpec);
        OpenloomScripts.discard("sys_dynamic_api", entity.getId(), "script");
        return true;
    }

    @Override
    public DyApiValidateResultDTO validateDraft(@NotNull(message = "请求参数不能为null") SysDyApiDTO dto) {
        var result = new DyApiValidateResultDTO();
        var apiType = resolveApiType(dto);
        result.setApiType(apiType);
        //元信息：必填项 + 路径格式 + 名称/路径唯一性（与保存草稿同口径，只读不落库）
        var metaComplete = true;
        try {
            AssertUtils.notEmpty(dto.getName(), "接口名称不能为空");
            AssertUtils.notEmpty(dto.getPath(), "接口路径不能为空");
            AssertUtils.notNull(dto.getEnable(), "`是否启用`不能为空");
        } catch (Throwable e) {
            metaComplete = false;
            result.getIssues().add(toIssue("meta", e));
        }
        if (metaComplete) {
            try {
                checkDTO(dto);
            } catch (Throwable e) {
                result.getIssues().add(toIssue("meta", e));
            }
        }
        //类型校验：脚本=编译（含沙箱禁用规则）；手写SQL=数据源可达+只读语法+表达式安全+单语句；
        //表绑定=数据源可达+表存在+操作类型/租户列校验，并把清洗后的启用字段清单回写到 dto；
        //数据处理流=结构化校验（问题定位到节点与分类），并按输出节点勾选字段派生 responseFields
        if (apiType == DyApiTypeEnum.DATA_FLOW) {
            validateFlowDraft(dto, result);
        } else {
            try {
                checkByType(dto);
            } catch (Throwable e) {
                result.getIssues().add(toIssue(apiType == DyApiTypeEnum.TABLE ? "tableName" : "script", e));
            }
        }
        //入参定义：名称/位置/类型/默认值/枚举/子结构
        try {
            checkParams(dto.getParams());
        } catch (Throwable e) {
            result.getIssues().add(toIssue("params", e));
        }
        //运行时同口径保护：表绑定写操作不得命中平台业务数据模型物理表
        try {
            assertNotPlatformBizWrite(dto);
        } catch (Throwable e) {
            result.getIssues().add(toIssue("tableName", e));
        }
        if (apiType == DyApiTypeEnum.TABLE || apiType == DyApiTypeEnum.DATA_FLOW) {
            result.setResponseFields(dto.getResponseFields());
        }
        result.setOk(result.getIssues().stream()
                .noneMatch(issue -> DyApiValidateResultDTO.LEVEL_ERROR.equals(issue.getLevel())));
        return result;
    }

    /**
     * 把校验异常转为问题项（业务异常拼接标题与明细，其余异常取消息）
     *
     * @param field 关联配置项
     * @param e     校验异常
     * @return 错误级问题项
     */
    private DyApiValidateResultDTO.Issue toIssue(String field, Throwable e) {
        var message = StringUtils.isEmpty(e.getMessage()) ? "校验失败" : e.getMessage();
        if (e instanceof BusinessException business) {
            var title = business.getTitle();
            var msg = business.getMsg();
            if (StringUtils.isNotEmpty(msg)) {
                message = StringUtils.isNotEmpty(title) && !title.equals(msg) ? title + "：" + msg : msg;
            }
        }
        return new DyApiValidateResultDTO.Issue(DyApiValidateResultDTO.LEVEL_ERROR, field, message);
    }

    /**
     * 数据处理流草稿校验（收集模式）：与保存/发布同一套校验口径，只读不落库
     * <p>问题项统一挂在 flow 配置项下，并透传节点ID与问题分类，供界面定位到具体节点。</p>
     *
     * @param dto    接口配置
     * @param result 校验结果（问题项追加到该结果）
     */
    private void validateFlowDraft(SysDyApiDTO dto, DyApiValidateResultDTO result) {
        var report = streamValidator.validateReport(flowJsonOf(dto), NodeScene.API);
        for (var issue : report.issues()) {
            result.getIssues().add(new DyApiValidateResultDTO.Issue(DyApiValidateResultDTO.LEVEL_ERROR,
                    "flow", issue.message(), issue.nodeId(), issue.code()));
        }
        if (report.definition() != null) {
            dto.setResponseFields(deriveOutputFields(report.definition()));
        }
    }

    @Override
    public @NonNull VersionListDTO<SysDynamicApiVersionDTO> getVersions(
            @NotNull(message = "id不能为空") Long id,
            @NotNull(message = "页码不能为空") Integer pageNum,
            @NotNull(message = "每页条数不能为空") Integer pageSize) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "ID[" + id + "]不存在");
        var page = db.queryable(SysDynamicApiVersionEntity.class)
                .where(v -> v.apiId().eq(id))
                .orderBy(v -> v.version().desc())
                .select(SysDynamicApiVersionDTO.class)
                .toPageResult(pageNum, pageSize);
        var result = new VersionListDTO<SysDynamicApiVersionDTO>();
        result.setCurrentVersion(entity.getVersion() == null ? 0 : entity.getVersion());
        result.setLatestVersion(VersionUtils.latestVersion(entity.getVersion(), maxApiVersionRow(id)));
        var rows = page.getData();
        fillCreatorNames(rows);
        result.setList(rows);
        result.setTotal(page.getTotal());
        result.setPageNum((long) pageNum);
        result.setPageSize((long) pageSize);
        return result;
    }

    /**
     * 回填版本行发布人姓名
     *
     * @param rows 版本行
     */
    private void fillCreatorNames(List<SysDynamicApiVersionDTO> rows) {
        var ids = rows.stream().map(SysDynamicApiVersionDTO::getCreateBy)
                .filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return;
        }
        var nameById = userService.getByIds(ids, null).stream()
                .collect(Collectors.toMap(SimpleSysUserDTO::getId, SimpleSysUserDTO::getName, (a, _) -> a));
        rows.forEach(row -> row.setCreateByName(nameById.get(row.getCreateBy())));
    }

    @Override
    @Lock(value = LockKey.DY_API_EDIT, name = businessName)
    @Transaction
    @CacheRemove(keys = CacheKey.DY_API_ID + ":${id}", tags = CacheKey.DY_API_TAG + "," + CacheKey.MCP_TOOL_TAG)
    public void restoreVersion(@NotNull(message = "id不能为空") Long id,
                               @NotNull(message = "版本号不能为空") Integer version) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "ID[" + id + "]不存在");
        var ver = db.queryable(SysDynamicApiVersionEntity.class)
                .where(v -> {
                    v.apiId().eq(id);
                    v.version().eq(version);
                }).firstOrNull();
        AssertUtils.notNull(ver, "版本[" + version + "]不存在");
        AssertUtils.isFalse(Objects.equals(entity.getVersion(), version), "版本[" + version + "]已是当前生效版本");
        var design = toDesignDto(ver.getDefinition());
        enrichDesignFlow(design, false);
        //脚本类恢复前必须重新编译，编译不过则不切换生效版本
        var codeSpec = resolveApiType(design) == DyApiTypeEnum.SCRIPT ? checkScript(design) : null;
        applyDefinition(entity, design);
        entity.setVersion(version);
        if (update(entity) == 0) {
            throw new UpdateException();
        }
        refreshCodeSpec(entity.getPath(), entity.getPath(), codeSpec);
        OpenloomScripts.discard("sys_dynamic_api", entity.getId(), "script");
    }

    @Override
    @Lock(value = LockKey.DY_API_EDIT, name = businessName)
    @Transaction
    @CacheRemove(keys = CacheKey.DY_API_ID + ":${id}", tags = CacheKey.DY_API_TAG + "," + CacheKey.MCP_TOOL_TAG)
    public void deleteVersion(@NotNull(message = "id不能为空") Long id,
                              @NotNull(message = "版本号不能为空") Integer version) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "ID[" + id + "]不存在");
        AssertUtils.isFalse(Objects.equals(entity.getVersion(), version), "当前生效版本[" + version + "]不允许删除");
        var rows = db.deletable(SysDynamicApiVersionEntity.class)
                .where(v -> {
                    v.apiId().eq(id);
                    v.version().eq(version);
                }).executeRows();
        AssertUtils.isTrue(rows > 0, "版本[" + version + "]不存在");
    }

    @Override
    @CacheRemove(tags = CacheKey.DY_API_TAG + "," + CacheKey.MCP_TOOL_TAG)
    @Lock(value = LockKey.DY_API_EDIT, name = businessName)
    @Transaction
    public void delete(@NotNull(message = "请求参数不能为null") List<Long> ids) {
        AssertUtils.notEmpty(ids, "id数组不能为空数组");
        var paths = query(dyApi -> dyApi.id().in(ids)).select(dyApi -> dyApi.FETCHER.path()).toList()
                .stream().map(SysDyApiEntity::getPath).toList();
        deleteByIds(ids);
        db.deletable(SysDynamicApiVersionEntity.class)
                .where(v -> v.apiId().in(ids))
                .executeRows();
        paths.forEach(this::removeCodeSpec);
        ids.forEach(id -> OpenloomScripts.discard("sys_dynamic_api", id, "script"));
    }

    @Override
    @CacheRemove(tags = CacheKey.DY_API_TAG + "," + CacheKey.MCP_TOOL_TAG)
    @Lock(value = LockKey.DY_API_EDIT, name = businessName)
    public void changeStatus(List<Long> ids, @NotNull(message = "是否启用不能为空") Boolean enable) {
        AssertUtils.notEmpty(ids, "id数组不能为空数组");
        updatable(dyApi -> dyApi.id().in(ids)).setColumns(dyApi -> dyApi.enable().set(enable)).executeRows();
    }

    @Override
    public DyApiDebugResult debug(@NotNull(message = "请求参数不能为null") DyApiDebugDTO dto, Context ctx) {
        AssertUtils.notNull(dto.getApi(), "接口配置不能为空");
        var start = System.currentTimeMillis();
        var result = new DyApiDebugResult();
        try {
            var api = dto.getApi();
            result.setData(switch (resolveApiType(api)) {
                case SCRIPT -> {
                    AssertUtils.notEmpty(api.getScript(), "代码不能为空");
                    yield OpenloomScripts.evalDynamicApi(ScriptScene.DYNAMIC_API, getCodeSpecByScript(api.getScript()), getDebugParamsMap(dto, ctx), api.getTimeout());
                }
                case TABLE -> tableExecutor.execute(api, getQueryParams(dto), dto.getBody());
                case SQL -> sqlExecutor.execute(api, getQueryParams(dto), dto.getBody(), getHeaderMap(dto));
                case DATA_FLOW -> throw new ArgumentException("数据处理流接口请在流程设计面板内试运行");
            });
            result.setCode(HttpStatus.SUCCESS);
            result.setTitle("执行成功");
            result.setMsg("执行成功");
        } catch (Throwable e) {
            //调试为草稿试运行：异常转为结果返回，不抛给全局异常处理器（前端按状态码展示而不弹全局错误）
            log.warn("[dyApi]调试执行失败: {}", e.getMessage());
            result.setCode(HttpStatus.ERROR);
            result.setTitle("执行失败");
            result.setMsg(StringUtils.isNotEmpty(e.getMessage()) ? e.getMessage() : e.getClass().getSimpleName());
        }
        result.setElapsedMs(System.currentTimeMillis() - start);
        return result;
    }

    @Override
    public List<DyApiField> inferFields(@NotNull(message = "请求参数不能为null") DyApiDebugDTO dto) {
        AssertUtils.notNull(dto.getApi(), "接口配置不能为空");
        var api = dto.getApi();
        return switch (resolveApiType(api)) {
            case TABLE -> tableExecutor.validateAndInferFields(api);
            case SQL -> sqlExecutor.inferFields(api, getQueryParams(dto), dto.getBody(), getHeaderMap(dto));
            case SCRIPT -> throw new ArgumentException("脚本类接口不支持推算响应字段");
            case DATA_FLOW -> throw new ArgumentException("数据处理流接口的响应字段由「接口输出」节点定义");
        };
    }

    @Override
    public List<DyApiTableMeta> metaTables(@Nullable String dsName) {
        return DynamicTableFacade.metaTables(dsName);
    }

    @Override
    public List<DyApiField> metaColumns(@Nullable String dsName, @NotBlank(message = "表名不能为空") String table) {
        var columns = DynamicTableFacade.importColumns(dsName, table);
        return DyApiTableExecutor.toFields(dsName, columns);
    }

    @Override
    public List<DyApiField> responseFields(@NotBlank(message = "接口路径不能为空") String path) {
        var api = self.getByPath(path);
        AssertUtils.notNull(api, "接口[" + path + "]不存在或未启用");
        var fields = api.getResponseFields();
        return fields == null ? List.of() : fields;
    }

    /**
     * 读取调试请求的 URL/表单参数
     *
     * @param dto 调试请求
     * @return 参数 map（未传时为空 map）
     */
    protected Map<String, String> getQueryParams(DyApiDebugDTO dto) {
        return dto.getQuery() == null ? Map.of() : dto.getQuery();
    }

    /**
     * 读取调试请求的请求头
     *
     * @param dto 调试请求
     * @return 请求头 map（未传时为空 map）
     */
    protected Map<String, String> getHeaderMap(DyApiDebugDTO dto) {
        return dto.getHeader() == null ? Map.of() : dto.getHeader();
    }

    /**
     * 构建脚本调试的求值上下文（header/body/jsonBody 取调试参数，request/context 用调试请求自身）
     *
     * @param dto 调试请求
     * @param ctx 调试请求上下文
     * @return 脚本求值参数 map
     */
    protected Map<String, Object> getDebugParamsMap(DyApiDebugDTO dto, Context ctx) {
        Map<String, Object> map = new HashMap<>();
        var header = new MultiMap<String>();
        if (dto.getHeader() != null) {
            dto.getHeader().forEach(header::put);
        }
        map.put("header", header);
        map.put("body", dto.getBody());
        Object jsonBody = null;
        try {
            jsonBody = JsonUtils.deserialize(dto.getBody());
        } catch (Exception _) {
        }
        map.put("jsonBody", jsonBody);
        HttpServletRequest request = null;
        try {
            request = (HttpServletRequest) ctx.request();
        } catch (Exception _) {
        }
        map.put("request", request);
        map.put("context", ctx);
        //调试无 MCP 调用语义，args 固定为空
        map.put("args", null);
        return map;
    }

    /**
     * 保存前业务校验（路径合法性、名称/路径唯一性）
     *
     * @param dto 接口配置
     * @return 更新场景=库中旧实体；新增场景=null
     */
    @Nullable
    protected SysDyApiEntity checkDTO(SysDyApiDTO dto) {
        if (!dto.getPath().startsWith("/") || dto.getPath().endsWith("/")) {
            throw new ArgumentException("path应当以/开头并且不以/结尾");
        }
        AssertUtils.isFalse(EXIST_PATH.contains(dto.getPath()), "路径[" + dto.getPath() + "]已存在");
        if (dto.getId() != null) {//更新的情况
            var dbEntity = queryById(dto.getId());
            AssertUtils.notNull(dbEntity, "id[" + dto.getId() + "]不存在");
            if (!dbEntity.getName().equals(dto.getName())) {//修改了name，检查该name是否已存在
                AssertUtils.isFalse(query(dyApi -> dyApi.name().toUpper().eq(dto.getName().toUpperCase())).any()
                        , "名称[" + dto.getName() + "]已存在");
            }
            if (!dbEntity.getPath().equals(dto.getPath())) {//修改了path，检查该path是否已存在
                AssertUtils.isFalse(query(dyApi -> dyApi.path().toUpper().eq(dto.getPath().toUpperCase())).any()
                        , "路径[" + dto.getPath() + "]已存在");
            }
            return dbEntity;
        } else {//新增的情况
            AssertUtils.isFalse(query(dyApi -> dyApi.name().toUpper().eq(dto.getName().toUpperCase())).any()
                    , "名称[" + dto.getName() + "]已存在");
            AssertUtils.isFalse(query(dyApi -> dyApi.path().toUpper().eq(dto.getPath().toUpperCase())).any()
                    , "路径[" + dto.getPath() + "]已存在");
        }
        return null;
    }

    /**
     * 构建接口设计定义JSON（草稿与版本快照共用同一序列化口径，保证内容比对稳定）
     *
     * @param dto 接口配置
     * @return 设计定义JSON
     */
    protected String buildDefinition(SysDyApiDTO dto) {
        var map = new LinkedHashMap<String, Object>();
        map.put("methods", dto.getMethods());
        map.put("script", dto.getScript());
        map.put("timeout", dto.getTimeout());
        map.put("apiType", dto.getApiType());
        map.put("dsName", dto.getDsName());
        map.put("tableName", dto.getTableName());
        map.put("crudType", dto.getCrudType());
        map.put("tenantColumn", dto.getTenantColumn());
        map.put("params", dto.getParams());
        map.put("responseFields", dto.getResponseFields());
        map.put("flow", dto.getFlow() != null ? dto.getFlow() : flowParse(dto.getFlowDefinition()));
        return JsonUtils.serialize(map);
    }

    /**
     * 由实体构建设计 DTO（补充仅存于独立列的流程定义，避免发布校验与版本比对丢流定义）
     *
     * @param entity 接口实体
     * @return 设计 DTO
     */
    private SysDyApiDTO entityDesign(SysDyApiEntity entity) {
        var vo = entity.toVo();
        vo.setFlow(flowParse(entity.getFlowDefinition()));
        return vo;
    }

    /**
     * 富化设计内容中的数据处理流列结构快照（数据库输入选表模式 / 数据库输出已存在表模式）。
     * <p>富化失败时保留节点旧快照仅告警；{@code rejectMissing} 为真（编辑器发布）时，
     * 无可用快照的节点直接拒绝发布并列出节点名。</p>
     *
     * @param design        设计内容（flow 或 flowDefinition 承载流定义）
     * @param rejectMissing 是否拒绝缺快照的节点
     */
    private void enrichDesignFlow(SysDyApiDTO design, boolean rejectMissing) {
        var flowJson = flowJsonOf(design);
        if (StringUtils.isEmpty(flowJson)) {
            return;
        }
        var enriched = DfTableColumnsEnricher.enrich(flowJson);
        if (!enriched.failures().isEmpty()) {
            log.warn("数据处理流列结构固化部分失败，已保留旧快照：{}", enriched.failures());
        }
        if (rejectMissing && !enriched.missingNodes().isEmpty()) {
            throw new BusinessException("以下节点缺少列结构快照，请在设计器中重新选择表并保存后发布："
                    + String.join("、", enriched.missingNodes()));
        }
        design.setFlowDefinition(enriched.flowJson());
        design.setFlow(null);
    }

    /**
     * 数据处理流定义 JSON（设计 DTO 的 flow 键非空时优先，否则用 flowDefinition 原文）
     *
     * @param dto 接口配置
     * @return 定义 JSON；无定义返回 null
     */
    @Nullable
    static String flowJsonOf(SysDyApiDTO dto) {
        var flow = flowJson(dto.getFlow());
        if (flow != null) {
            return flow;
        }
        return dto.getFlowDefinition();
    }

    /**
     * 把 flow 键（对象/JSON 文本）统一为 JSON 文本
     *
     * @param flow flow 键值
     * @return JSON 文本；空返回 null
     */
    @Nullable
    static String flowJson(@Nullable Object flow) {
        if (flow == null) {
            return null;
        }
        if (flow instanceof String text) {
            return text.isBlank() ? null : text;
        }
        return JsonUtils.serialize(flow);
    }

    /**
     * 把已落库的 flowDefinition 文本解析为 flow 键对象（设计内容回填）
     *
     * @param flowDefinition 定义 JSON
     * @return 解析后的对象；空返回 null
     */
    @Nullable
    static Object flowParse(@Nullable String flowDefinition) {
        if (StringUtils.isEmpty(flowDefinition)) {
            return null;
        }
        try {
            return JsonUtils.deserialize(flowDefinition);
        } catch (Exception e) {
            return flowDefinition;
        }
    }

    /**
     * 解析接口设计定义JSON
     *
     * @param definition 设计定义JSON
     * @return 仅含设计字段的接口配置
     */
    protected SysDyApiDTO toDesignDto(String definition) {
        SysDyApiDTO design;
        try {
            design = JsonUtils.deserialize(definition, SysDyApiDTO.class);
        } catch (Exception e) {
            throw new BusinessException("接口设计定义JSON格式不正确", e.getMessage());
        }
        AssertUtils.notNull(design, "接口设计定义不能为空");
        return design;
    }

    /**
     * 判断请求是否携带了设计内容（编辑器发布时携带；仅元数据请求时回落到草稿/主表内容）
     *
     * @param dto 接口配置
     * @return 是否携带设计内容
     */
    protected boolean carriesDesign(SysDyApiDTO dto) {
        return ListUtils.isNotEmpty(dto.getMethods()) || StringUtils.isNotEmpty(dto.getScript())
                || dto.getTimeout() != null || dto.getApiType() != null || StringUtils.isNotEmpty(dto.getDsName())
                || StringUtils.isNotEmpty(dto.getTableName()) || dto.getCrudType() != null
                || StringUtils.isNotEmpty(dto.getTenantColumn()) || dto.getParams() != null
                || dto.getResponseFields() != null || dto.getFlow() != null
                || StringUtils.isNotEmpty(dto.getFlowDefinition());
    }

    /**
     * 应用即时生效的接口元数据
     *
     * @param entity 接口实体
     * @param dto    接口配置
     */
    protected void applyMeta(SysDyApiEntity entity, SysDyApiDTO dto) {
        entity.setName(dto.getName());
        entity.setPath(dto.getPath());
        entity.setPerms(dto.getPerms());
        entity.setRemark(dto.getRemark());
        entity.setEnable(dto.getEnable());
        //请求未携带匿名开关时保持原值，避免部分元数据发布（列表页 metaOnly）把开关误关
        if (dto.getAnonymous() != null) {
            entity.setAnonymous(dto.getAnonymous());
        }
        if (dto.getAsyncEnabled() != null) {
            entity.setAsyncEnabled(dto.getAsyncEnabled());
        }
    }

    /**
     * 把设计内容写入接口实体
     *
     * @param entity 接口实体
     * @param design 设计内容
     */
    protected void applyDefinition(SysDyApiEntity entity, SysDyApiDTO design) {
        entity.setMethods(design.getMethods());
        entity.setScript(design.getScript());
        entity.setTimeout(design.getTimeout());
        entity.setApiType(design.getApiType());
        entity.setDsName(design.getDsName());
        entity.setTableName(design.getTableName());
        entity.setCrudType(design.getCrudType());
        entity.setTenantColumn(design.getTenantColumn());
        entity.setParams(design.getParams());
        entity.setResponseFields(design.getResponseFields());
        entity.setFlowDefinition(flowJsonOf(design));
    }

    /**
     * 刷新脚本编译缓存：路径变更清旧键，脚本类写入新键，非脚本类清掉新键
     *
     * @param oldPath  变更前路径
     * @param newPath  变更后路径
     * @param codeSpec 编译结果（非脚本类为null）
     */
    protected void refreshCodeSpec(String oldPath, String newPath, @Nullable CodeSpec codeSpec) {
        if (oldPath != null && !oldPath.equals(newPath)) {
            removeCodeSpec(oldPath);
        }
        if (codeSpec != null) {
            codeSpecCache.put(newPath, codeSpec);
        } else {
            removeCodeSpec(newPath);
        }
    }

    /**
     * 清理指定路径的脚本编译缓存
     *
     * @param path 接口路径
     */
    protected void removeCodeSpec(@Nullable String path) {
        if (StringUtils.isEmpty(path)) {
            return;
        }
        codeSpecCache.remove(path);
    }

    /**
     * 读取接口版本表现存最大版本号
     *
     * @param apiId 接口ID
     * @return 最大版本号（无版本为0）
     */
    private int maxApiVersionRow(Long apiId) {
        var row = db.queryable(SysDynamicApiVersionEntity.class)
                .where(v -> v.apiId().eq(apiId))
                .orderBy(v -> v.version().desc())
                .select(v -> v.FETCHER.version())
                .firstOrNull();
        return row == null || row.getVersion() == null ? 0 : row.getVersion();
    }

    protected CodeSpec checkScript(SysDyApiDTO dto) {
        try {
            var script = dto.getScript();
            AssertUtils.notEmpty(script, "代码不能为空");
            //编译脚本，一方面是检查有无错误（含运行时同一套沙箱约束），另一方面编译后会自动缓存
            var codeSpec = getCodeSpecByScript(script);
            OpenloomScripts.compileDynamicApi(codeSpec);
            return codeSpec;
        } catch (Throwable e) {
            throw new BusinessException("脚本编译失败", e.getMessage());
        }
    }

    /**
     * 保存校验按接口类型分支
     * <p>脚本类=编译校验；手写SQL类=数据源可达+表达式安全+单语句校验；表绑定类=数据源可达+表存在+操作类型/租户列校验，
     * 并按前端勾选清单筛选 responseFields（清单列须在表列中、表有 id 列须含 id；列名/类型/注释以实时列元数据刷新；未传清单保持全列语义；
     * 新增/修改类保存时自动剔除系统维护列——deleted/审计/租户，id 保留）；
     * 数据处理流类=场景校验（API 场景必须恰好一个末端「接口输出」节点），并按输出节点勾选字段派生 responseFields</p>
     *
     * @param dto 接口配置
     * @return 脚本类=编译后的 CodeSpec（供执行缓存）；其余类型=null
     */
    @Nullable
    protected CodeSpec checkByType(SysDyApiDTO dto) {
        return switch (resolveApiType(dto)) {
            case SCRIPT -> checkScript(dto);
            case TABLE -> {
                dto.setResponseFields(tableExecutor.validateAndFilterFields(dto));
                yield null;
            }
            case SQL -> {
                sqlExecutor.validate(dto);
                yield null;
            }
            case DATA_FLOW -> {
                var definition = streamValidator.validate(flowJsonOf(dto), NodeScene.API);
                dto.setResponseFields(deriveOutputFields(definition));
                yield null;
            }
        };
    }

    /**
     * 按「接口输出」节点勾选字段派生接口启用字段清单（数据行模式且勾选了字段时生效）
     *
     * @param definition 数据处理流定义
     * @return 字段清单；非数据行模式或未勾选字段时返回 null（保持原清单）
     */
    @Nullable
    private List<DyApiField> deriveOutputFields(DfDefinition definition) {
        var node = streamValidator.apiOutNode(definition);
        var config = DfApiOutNode.readConfig(node == null ? Map.of() : node.getProperties());
        if (!DfApiOutNode.MODE_DATA.equals(config.mode()) || config.fields().isEmpty()) {
            return null;
        }
        return config.fields().stream().map(name -> {
            var field = new DyApiField();
            field.setName(name);
            return field;
        }).toList();
    }

    /**
     * 入参定义校验：名称唯一非空、请求头名合法、默认值与类型匹配、枚举仅标量、子结构为合法 JSON
     *
     * @param params 入参定义（为空时不校验）
     * @throws ArgumentException 校验不通过
     */
    protected void checkParams(@Nullable List<DyApiParam> params) {
        if (ListUtils.isEmpty(params)) {
            return;
        }
        var names = new HashSet<String>();
        for (var param : params) {
            AssertUtils.notNull(param, "入参定义存在空项");
            AssertUtils.notEmpty(param.getName(), "入参名称不能为空");
            var name = param.getName().trim();
            AssertUtils.isTrue(names.add(name), "入参名称[" + name + "]重复");
            var type = param.getType() == null ? DyApiParamTypeEnum.STRING : param.getType();
            var location = param.getLocation() == null ? DyApiParamLocationEnum.QUERY : param.getLocation();
            if (location == DyApiParamLocationEnum.HEADER) {
                AssertUtils.isTrue(name.matches("^[A-Za-z0-9-]+$"),
                        "入参[" + name + "]为请求头参数，名称只能包含字母、数字与中划线");
            }
            if (ListUtils.isNotEmpty(param.getEnums())) {
                AssertUtils.isTrue(type != DyApiParamTypeEnum.OBJECT && type != DyApiParamTypeEnum.ARRAY,
                        "入参[" + name + "]为对象/数组类型，不支持配置可选值清单");
            }
            if (param.getDefaultValue() != null) {
                AssertUtils.isTrue(matchesType(param.getDefaultValue(), type),
                        "入参[" + name + "]默认值与类型[" + type + "]不匹配");
            }
            if (StringUtils.isNotEmpty(param.getSchema())) {
                AssertUtils.isTrue(type == DyApiParamTypeEnum.OBJECT || type == DyApiParamTypeEnum.ARRAY,
                        "入参[" + name + "]只有对象/数组类型才允许配置子结构schema");
                try {
                    JsonUtils.deserialize(param.getSchema());
                } catch (Exception _) {
                    throw new ArgumentException("入参[" + name + "]子结构schema不是合法JSON");
                }
            }
        }
    }

    /**
     * 判断默认值是否与声明类型匹配（字符串形式的数字/布尔按宽松口径接受）
     *
     * @param value 默认值
     * @param type  声明类型
     * @return 是否匹配
     */
    private boolean matchesType(Object value, DyApiParamTypeEnum type) {
        return switch (type) {
            case STRING -> value instanceof String;
            case INTEGER -> value instanceof Integer || value instanceof Long || value instanceof BigInteger
                    || (value instanceof String text && text.matches("-?\\d+"));
            case NUMBER -> value instanceof Number
                    || (value instanceof String text && text.matches("-?\\d+(\\.\\d+)?"));
            case BOOLEAN -> value instanceof Boolean
                    || (value instanceof String text && ("true".equalsIgnoreCase(text) || "false".equalsIgnoreCase(text)));
            case OBJECT -> value instanceof Map;
            case ARRAY -> value instanceof List;
        };
    }

    /**
     * 解析接口类型（空按 SCRIPT 处理，存量数据自然生效）
     *
     * @param dto 接口配置
     * @return 接口类型
     */
    protected DyApiTypeEnum resolveApiType(SysDyApiDTO dto) {
        return dto.getApiType() == null ? DyApiTypeEnum.SCRIPT : dto.getApiType();
    }

    /**
     * 读取上下文 URL/表单参数（每键取首值）
     *
     * @param ctx 请求上下文
     * @return 参数 map
     */
    protected Map<String, String> getQueryParams(Context ctx) {
        return ctx.paramMap().toValueMap();
    }

    /**
     * 读取上下文请求头（每键取首值）
     *
     * @param ctx 请求上下文
     * @return 请求头 map
     */
    protected Map<String, String> getHeaderMap(Context ctx) {
        return ctx.headerMap().toValueMap();
    }

    /**
     * 读取上下文请求体原文（读取失败返回 null）
     *
     * @param ctx 请求上下文
     * @return 请求体原文；读取失败为 null
     */
    @Nullable
    protected String getBodyText(Context ctx) {
        try {
            return ctx.body();
        } catch (IOException _) {
            return null;
        }
    }

    /**
     * 构建脚本求值参数（header/body/jsonBody/request/context 与 MCP 的 args）
     *
     * @param header  请求头（每键首值）
     * @param body    请求体原文
     * @param args    脚本额外参数（MCP 工具 arguments；HTTP 调用为 null）
     * @param request HTTP 请求对象（MCP 调用为 null）
     * @param context 请求上下文（MCP 调用为 null）
     * @return 脚本求值参数 map
     */
    protected Map<String, Object> getScriptParams(Map<String, String> header, @Nullable String body,
                                                  @Nullable Map<String, Object> args,
                                                  @Nullable HttpServletRequest request, @Nullable Context context) {
        Map<String, Object> map = new HashMap<>();
        var multiHeader = new MultiMap<String>();
        if (header != null) {
            header.forEach(multiHeader::put);
        }
        map.put("header", multiHeader);
        map.put("body", body);
        Object jsonBody = null;
        try {
            jsonBody = JsonUtils.deserialize(body);
        } catch (Exception _) {
        }
        map.put("jsonBody", jsonBody);
        map.put("request", request);
        map.put("context", context);
        map.put("args", args);
        return map;
    }

    public CodeSpec getCodeSpecByScript(String script) {
        return new CodeSpec(script)
                .parameters(new ParamSpec("header", MultiMap.class),
                        new ParamSpec("body", String.class),
                        new ParamSpec("jsonBody", Map.class),
                        new ParamSpec("request", HttpServletRequest.class),
                        new ParamSpec("context", Context.class),
                        new ParamSpec("args", Map.class))
                .returnType(Object.class);
    }

    protected ApiResult apiNotFound(String path) {
        return new ApiResult(HttpStatus.NOT_FOUND, "接口[" + path + "]不存在");
    }
}

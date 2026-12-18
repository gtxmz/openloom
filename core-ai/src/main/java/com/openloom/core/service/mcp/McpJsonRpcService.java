package com.openloom.core.service.mcp;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.Constants;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.mcp.McpCaller;
import com.openloom.core.domain.security.RateLimitDim;
import com.openloom.core.domain.security.RateLimitScene;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.security.IRateLimiterService;
import com.openloom.core.utils.ContextUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP JSON-RPC 协议分派：initialize / ping / tools/list / tools/call 与通知。
 * <p>只做协议适配，工具解析、权限过滤、只读策略与执行全部委托 {@link IMcpToolService}</p>
 */
@Component
@XSlf4j
public class McpJsonRpcService {
    /**
     * JSON-RPC 版本
     */
    private static final String JSON_RPC_VERSION = "2.0";
    /**
     * 客户端未声明协议版本时的回显值
     */
    private static final String DEFAULT_PROTOCOL_VERSION = "2025-06-18";
    /**
     * 批量请求条目数硬上限：单次 HTTP 请求最多放大的子调用条数（超出按 -32600 拒绝）
     */
    private static final int MAX_BATCH_SIZE = 20;
    /**
     * 批量请求整体时间预算（毫秒）：避免总耗时随条数线性放大（单条仍受 30s 工具超时约束）
     */
    private static final long BATCH_TIME_BUDGET_MS = 60_000L;
    @Inject
    protected IMcpToolService toolService;
    @Inject
    protected McpSessionService sessionService;
    @Inject
    protected IConfigService configService;
    @Inject
    protected ICacheService cacheService;
    @Inject
    protected IRateLimiterService rateLimiterService;

    /**
     * 处理请求体（单条或批量 JSON-RPC），返回响应 JSON。
     * <p>全部为通知（无 id）时返回 null，调用方应以 202 空体响应</p>
     *
     * @param serverKey 服务键
     * @param body      请求体原文
     * @param caller    调用者信息
     * @return 响应 JSON，无需响应返回null
     */
    public String handle(String serverKey, String body, McpCaller caller) {
        Object parsed;
        try {
            parsed = JsonUtils.deserialize(body);
        } catch (Exception e) {
            return JsonUtils.serialize(error(null, McpErrors.PARSE_ERROR, "请求体不是合法的JSON"));
        }
        if (parsed == null) {
            return JsonUtils.serialize(error(null, McpErrors.INVALID_REQUEST, "请求体为空"));
        }
        if (parsed instanceof List<?> list) {
            if (list.isEmpty()) {
                return JsonUtils.serialize(error(null, McpErrors.INVALID_REQUEST, "批量请求不能为空数组"));
            }
            if (list.size() > MAX_BATCH_SIZE) {
                log.warn("[MCP] 批量请求条目数[{}]超过上限[{}]，已拒绝", list.size(), MAX_BATCH_SIZE);
                return JsonUtils.serialize(error(null, McpErrors.INVALID_REQUEST,
                        "批量请求条目数不能超过" + MAX_BATCH_SIZE));
            }
            //按子调用条数抵扣限流配额：首条已在HTTP请求级限流中计过，其余逐条取令牌
            if (!consumeBatchQuota(list.size() - 1)) {
                log.warn("[MCP] 批量请求[{}]条超出MCP调用限流配额，已拒绝", list.size());
                return JsonUtils.serialize(error(null, McpErrors.INVALID_REQUEST, "批量调用超出限流配额，请减少批量条数"));
            }
            //串行执行并共享整体时间预算（不并行：工具调用依赖调用方线程上下文，跨线程会丢失登录与租户身份）
            var deadline = System.currentTimeMillis() + BATCH_TIME_BUDGET_MS;
            var results = new ArrayList<Map<String, Object>>(list.size());
            for (var item : list) {
                if (System.currentTimeMillis() > deadline) {
                    var id = item instanceof Map<?, ?> raw ? raw.get("id") : null;
                    results.add(error(id, McpErrors.TIMEOUT, "批量请求整体时间预算["
                            + (BATCH_TIME_BUDGET_MS / 1000) + "s]已耗尽，剩余条目未执行"));
                    continue;
                }
                var response = processItem(serverKey, item, caller);
                if (response != null) {
                    results.add(response);
                }
            }
            return results.isEmpty() ? null : JsonUtils.serialize(results);
        }
        var response = processItem(serverKey, parsed, caller);
        return response == null ? null : JsonUtils.serialize(response);
    }

    /**
     * 按子调用条数抵扣 MCP 调用场景的 IP 配额（逐条取令牌，任一失败即整批拒绝）。
     * <p>配置口径与 {@code RateLimitService} 一致：场景+维度的容量/速率配置优先，未配置取场景默认值；
     * 容量或速率非正数表示该维度未开启限流，此时不计配额的放行。</p>
     *
     * @param count 需要额外抵扣的子调用条数
     * @return 配额足够返回true
     */
    private boolean consumeBatchQuota(int count) {
        if (count <= 0) {
            return true;
        }
        try {
            var scene = RateLimitScene.MCP_CALL;
            var dim = RateLimitDim.IP;
            var configPre = ConfigKey.RATE_LIMIT_PRE + scene.getKeyName() + "." + dim.getInfix();
            Integer capacity = configService.getInteger(configPre + "-capacity");
            if (capacity == null) {
                capacity = scene.defaultCapacity(dim);
            }
            var rate = configService.getFloat(configPre + "-rate");
            double refillPerSecond = rate == null ? scene.defaultRate(dim) : rate.doubleValue();
            if (capacity <= 0 || refillPerSecond <= 0) {
                return true;
            }
            var ip = ContextUtils.getIp();
            if (StringUtils.isEmpty(ip)) {
                return true;
            }
            var bucketKey = cacheService.getFinalKey(Constants.RATE_LIMIT_PRE_SYMBOLS + scene.getKeyName()
                    + ":" + dim.getInfix() + ":" + ip);
            for (int i = 0; i < count; i++) {
                if (!rateLimiterService.tryAcquire(bucketKey, capacity, refillPerSecond)) {
                    return false;
                }
            }
            return true;
        } catch (Throwable e) {
            //限流组件异常不阻断协议主流程（与HTTP请求级限流口径一致）
            log.warn("[MCP] 批量请求配额检查异常，按放行处理", e);
            return true;
        }
    }

    /**
     * 处理单条请求
     *
     * @param serverKey 服务键
     * @param item      请求项
     * @param caller    调用者信息
     * @return 响应对象，通知返回null
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> processItem(String serverKey, Object item, McpCaller caller) {
        if (!(item instanceof Map<?, ?> raw)) {
            return error(null, McpErrors.INVALID_REQUEST, "请求项必须是JSON对象");
        }
        var id = raw.get("id");
        var method = raw.get("method") instanceof String value ? value : null;
        var params = raw.get("params") instanceof Map<?, ?>
                ? (Map<String, Object>) raw.get("params") : Map.<String, Object>of();
        if (StringUtils.isEmpty(method)) {
            return error(id, McpErrors.INVALID_REQUEST, "method不能为空");
        }
        try {
            return switch (method) {
                case "initialize" -> success(id, initialize(serverKey, params, caller));
                case "ping" -> success(id, Map.of());
                case "tools/list" -> success(id, toolsList(serverKey, caller));
                case "tools/call" -> toolsCall(id, serverKey, params, caller);
                case "notifications/initialized" -> null;
                default -> method.startsWith("notifications/")
                        ? null : error(id, McpErrors.METHOD_NOT_FOUND, "不支持的方法[" + method + "]");
            };
        } catch (McpException e) {
            return error(id, e.getCode(), e.getMessage());
        } catch (Exception e) {
            log.warn("[MCP] 协议请求处理异常，method={}", method, e);
            return error(id, McpErrors.INTERNAL_ERROR, "服务端处理请求异常");
        }
    }

    /**
     * 初始化：回显客户端协议版本、声明工具能力，并登记在线会话
     *
     * @param serverKey 服务键
     * @param params    请求参数
     * @param caller    调用者信息
     * @return 初始化结果
     */
    private Map<String, Object> initialize(String serverKey, Map<String, Object> params, McpCaller caller) {
        var protocolVersion = params.get("protocolVersion") instanceof String value && StringUtils.isNotEmpty(value)
                ? value : DEFAULT_PROTOCOL_VERSION;
        String clientName = null;
        String clientVersion = null;
        if (params.get("clientInfo") instanceof Map<?, ?> clientInfo) {
            if (clientInfo.get("name") instanceof String name && StringUtils.isNotEmpty(name)) {
                clientName = name;
            }
            if (clientInfo.get("version") instanceof String version && StringUtils.isNotEmpty(version)) {
                clientVersion = version;
            }
        }
        if (caller != null) {
            sessionService.registerOrTouch(serverKey, caller.sessionId(), caller, caller.transport(),
                    clientName, clientVersion, protocolVersion);
        }
        var serverInfo = new LinkedHashMap<String, Object>();
        serverInfo.put("name", "openloom-mcp");
        serverInfo.put("version", Solon.cfg().get(ConfigKey.VERSION, "unknown"));
        var result = new LinkedHashMap<String, Object>();
        result.put("protocolVersion", protocolVersion);
        result.put("capabilities", Map.of("tools", Map.of("listChanged", false)));
        result.put("serverInfo", serverInfo);
        return result;
    }

    /**
     * 工具清单（外部调用按密钥授权过滤，平台内调用按权限点过滤）
     *
     * @param serverKey 服务键
     * @param caller    调用者信息
     * @return 工具清单结果
     */
    private Map<String, Object> toolsList(String serverKey, McpCaller caller) {
        var tools = toolService.listTools(serverKey, caller == null ? null : caller.keyId()).stream()
                .map(view -> {
                    var item = new LinkedHashMap<String, Object>();
                    item.put("name", view.getName());
                    if (StringUtils.isNotEmpty(view.getTitle())) {
                        item.put("title", view.getTitle());
                    }
                    if (StringUtils.isNotEmpty(view.getDescription())) {
                        item.put("description", view.getDescription());
                    }
                    item.put("inputSchema", view.getInputSchema() == null
                            ? Map.of("type", "object", "properties", Map.of()) : view.getInputSchema());
                    return item;
                })
                .toList();
        return Map.of("tools", tools);
    }

    /**
     * 调用工具：执行错误按协议错误返回（错误码与 MCP 端点口径一致）
     *
     * @param id        请求id
     * @param serverKey 服务键
     * @param params    请求参数
     * @param caller    调用者信息
     * @return 调用结果
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> toolsCall(Object id, String serverKey, Map<String, Object> params, McpCaller caller) {
        var toolName = params.get("name") instanceof String value ? value : null;
        if (StringUtils.isEmpty(toolName)) {
            return error(id, McpErrors.INVALID_PARAMS, "工具名不能为空");
        }
        var rawArguments = params.get("arguments");
        final Map<String, Object> arguments;
        if (rawArguments == null) {
            arguments = Map.of();
        } else if (rawArguments instanceof Map<?, ?>) {
            arguments = (Map<String, Object>) rawArguments;
        } else {
            return error(id, McpErrors.INVALID_PARAMS, "arguments必须是JSON对象");
        }
        var result = toolService.call(serverKey, toolName, arguments, caller);
        if (!result.ok()) {
            return error(id, result.errorCode() == null ? McpErrors.INTERNAL_ERROR : result.errorCode(), result.text());
        }
        return success(id, Map.of(
                "content", List.of(Map.of("type", "text", "text", result.text() == null ? "" : result.text())),
                "isError", false));
    }

    /**
     * 成功响应
     *
     * @param id    请求id
     * @param result 结果体
     * @return 响应对象
     */
    private Map<String, Object> success(Object id, Object result) {
        var response = new LinkedHashMap<String, Object>();
        response.put("jsonrpc", JSON_RPC_VERSION);
        response.put("id", id);
        response.put("result", result);
        return response;
    }

    /**
     * 错误响应
     *
     * @param id      请求id
     * @param code    错误码
     * @param message 错误消息
     * @return 响应对象
     */
    private Map<String, Object> error(Object id, int code, String message) {
        var error = new LinkedHashMap<String, Object>();
        error.put("code", code);
        error.put("message", message == null ? "" : message);
        var response = new LinkedHashMap<String, Object>();
        response.put("jsonrpc", JSON_RPC_VERSION);
        response.put("id", id);
        response.put("error", error);
        return response;
    }
}
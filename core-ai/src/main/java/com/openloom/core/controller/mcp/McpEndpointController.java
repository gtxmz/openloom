package com.openloom.core.controller.mcp;

import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.annotation.RateLimit;
import com.openloom.core.annotation.auth.AuthIgnore;
import com.openloom.core.domain.mcp.McpCaller;
import com.openloom.core.domain.mcp.McpSessionInfo;
import com.openloom.core.domain.security.RateLimitDim;
import com.openloom.core.domain.security.RateLimitScene;
import com.openloom.core.service.mcp.*;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Path;
import org.noear.solon.core.handle.Context;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.web.sse.SseEmitter;
import org.noear.solon.web.sse.SseEvent;

import java.util.LinkedHashMap;
import java.util.Locale;

/**
 * MCP 协议端点：Streamable HTTP（POST /mcp/{serverKey}）与旧版 HTTP+SSE（/sse + /message）。
 * <p>类级免登录：API Key 由 {@link McpAuthService} 解析并建立登录身份；
 * 所有响应裸输出并 setHandled，避免被全局过滤器包装成 ApiResult 或回落 404</p>
 */
@Controller
@Mapping("/mcp")
@AuthIgnore
@Valid
@XSlf4j
public class McpEndpointController {
    /**
     * 会话头（Streamable HTTP 无状态实现：回显或生成，非空时续期已登记会话）
     */
    private static final String SESSION_HEADER = "Mcp-Session-Id";
    @Inject
    protected McpAuthService authService;
    @Inject
    protected McpJsonRpcService jsonRpcService;
    @Inject
    protected McpSseSessionRegistry sseRegistry;
    @Inject
    protected McpSessionService sessionService;
    @Inject
    protected McpSseForwardService forwardService;

    /**
     * 主端点：POST 处理 JSON-RPC；GET 按规范返回 405（不支持服务端主动 SSE）；DELETE 结束会话返回 204
     *
     * @param serverKey 服务键
     * @param ctx       请求上下文
     */
    @Mapping("/{serverKey}")
    @RateLimit(scene = RateLimitScene.MCP_CALL, dims = {RateLimitDim.IP})
    public Object endpoint(@Path("serverKey") String serverKey, Context ctx) {
        var method = ctx.method() == null ? "" : ctx.method().toUpperCase(Locale.ROOT);
        if (log.isDebugEnabled()) {
            log.debug("{} /mcp/{} session={} ua={}", method, serverKey,
                    ctx.header(SESSION_HEADER), ctx.header("User-Agent"));
        }
        switch (method) {
            case "POST" -> handlePost(serverKey, ctx);
            case "GET" -> {
                return handleGet(serverKey, ctx);
            }
            case "DELETE" -> handleDelete(serverKey, ctx);
            default -> {
                ctx.headerSet("Allow", "POST, GET, DELETE");
                ctx.status(405);
                ctx.setHandled(true);
            }
        }
        return null;
    }

    /**
     * Streamable HTTP 推送流（GET）：会话存在时建立 SSE 长连接，连接断开即移除会话（在线状态实时）
     *
     * @param serverKey 服务键
     * @param ctx       请求上下文
     * @return SSE 发送器；校验失败时返回 null（已输出错误）
     */
    private Object handleGet(String serverKey, Context ctx) {
        try {
            authService.checkOrigin(ctx);
            var caller = authService.authenticate(serverKey, ctx);
            var sessionId = ctx.header(SESSION_HEADER);
            if (StringUtils.isEmpty(sessionId)) {
                writeError(ctx, 400, McpErrors.INVALID_REQUEST, "缺少 " + SESSION_HEADER);
                return null;
            }
            var existing = sessionService.get(serverKey, sessionId);
            if (existing == null) {
                //会话不存在或已过期，按规范通知客户端重新 initialize
                writeError(ctx, 404, McpErrors.INVALID_REQUEST, "会话不存在或已过期");
                return null;
            }
            //归属校验：只有建立该会话的密钥/用户才能建立推送流并认领会话归属节点，防止他人接管会话
            if (!isOwnedBy(existing, caller)) {
                log.warn("[MCP] 拒绝为他人会话建立推送流，serverKey={},sessionId={},callerKeyId={},ownerKeyId={}",
                        serverKey, sessionId, caller.keyId(), existing.getKeyId());
                writeError(ctx, 403, McpErrors.FORBIDDEN, "该会话不属于当前调用方");
                return null;
            }
            var emitter = new SseEmitter(-1L);
            sessionService.markConnected(serverKey, sessionId, true);
            //推送流归属本节点：后续 message/DELETE 落到其他节点时按此归属转发
            sessionService.claimNode(serverKey, sessionId, forwardService.currentNodeId());
            emitter.onCompletion(() -> sessionService.remove(serverKey, sessionId));
            emitter.onError(e -> {
                log.warn("[MCP] 推送流异常关闭，serverKey={},sessionId={}", serverKey, sessionId, e);
                sessionService.remove(serverKey, sessionId);
            });
            ctx.headerSet(SESSION_HEADER, sessionId);
            return emitter;
        } catch (McpException e) {
            writeError(ctx, httpStatus(e.getCode()), e.getCode(), e.getMessage());
            return null;
        } catch (Throwable e) {
            log.warn("[MCP] 推送流建立失败，serverKey={}", serverKey, e);
            writeError(ctx, 500, McpErrors.INTERNAL_ERROR, "推送流建立失败");
            return null;
        } finally {
            AuthSupport.clear();
        }
    }

    /**
     * 旧版 HTTP+SSE：建立连接并下发 endpoint 事件
     *
     * @param serverKey 服务键
     * @param ctx       请求上下文
     * @return SSE 发送器
     */
    @Mapping("/{serverKey}/sse")
    @RateLimit(scene = RateLimitScene.MCP_CALL, dims = {RateLimitDim.IP})
    public SseEmitter sse(@Path("serverKey") String serverKey, Context ctx) {
        try {
            authService.checkOrigin(ctx);
            var caller = authService.authenticate(serverKey, ctx);
            var emitter = new SseEmitter(-1L);
            var sessionId = sseRegistry.register(serverKey, emitter, caller.keyId(), caller.userId());
            if (StringUtils.isEmpty(sessionId)) {
                //单密钥/单实例连接数超限：明确拒绝，避免连接无上限累积
                writeError(ctx, 429, McpErrors.INVALID_REQUEST, "SSE连接数超限，请关闭空闲连接后重试");
                return null;
            }
            sessionService.registerOrTouch(serverKey, sessionId, caller,
                    McpSessionService.TRANSPORT_SSE, null, null, null);
            //SSE 长连接归属本节点：后续 message/DELETE 落到其他节点时按此归属转发
            sessionService.claimNode(serverKey, sessionId, forwardService.currentNodeId());
            //相对路径：客户端按 SSE 地址解析为 /mcp/{serverKey}/message（保留其接入前缀）
            emitter.send(new SseEvent().name("endpoint").data("message?sessionId=" + sessionId));
            return emitter;
        } catch (McpException e) {
            writeError(ctx, httpStatus(e.getCode()), e.getCode(), e.getMessage());
            return null;
        } catch (Throwable e) {
            log.warn("[MCP] SSE连接建立失败", e);
            writeError(ctx, 500, McpErrors.INTERNAL_ERROR, "SSE连接建立失败");
            return null;
        } finally {
            AuthSupport.clear();
        }
    }

    /**
     * 旧版 HTTP+SSE：接收消息并通过对应 SSE 连接回传结果（本请求返回 202）
     *
     * @param serverKey 服务键
     * @param ctx       请求上下文（query 带 sessionId）
     */
    @Mapping("/{serverKey}/message")
    @RateLimit(scene = RateLimitScene.MCP_CALL, dims = {RateLimitDim.IP})
    public void message(@Path("serverKey") String serverKey, Context ctx) {
        try {
            authService.checkOrigin(ctx);
            var caller = authService.authenticate(serverKey, ctx);
            var sessionId = ctx.param("sessionId");
            var session = sseRegistry.get(sessionId);
            if (session == null) {
                //SSE 长连接在其他节点：按会话登记归属转发，由归属节点经原连接回传结果
                var info = sessionService.get(serverKey, sessionId);
                if (info != null && forwardService.forwardToOwner(info.getNodeId(), ctx)) {
                    return;
                }
                ctx.status(404);
                ctx.setHandled(true);
                return;
            }
            if (!serverKey.equals(session.serverKey())) {
                ctx.status(404);
                ctx.setHandled(true);
                return;
            }
            //归属校验：只有建立该连接的密钥/用户才能向其推送，防止任一合法密钥向他人的流注入响应
            if (!session.ownedBy(caller.keyId(), caller.userId())) {
                log.warn("[MCP] 拒绝向他人的SSE会话推送消息，serverKey={},sessionId={},callerKeyId={},ownerKeyId={}",
                        serverKey, sessionId, caller.keyId(), session.keyId());
                writeError(ctx, 403, McpErrors.FORBIDDEN, "该SSE会话不属于当前调用方");
                return;
            }
            //二次核对：登记服务里的会话归属（同一 sessionId 被他人续期/伪造时同样拒绝）
            if (!matchesRegisteredOwner(serverKey, sessionId, caller)) {
                log.warn("[MCP] SSE会话归属与登记信息不一致，拒绝推送，serverKey={},sessionId={},callerKeyId={}",
                        serverKey, sessionId, caller.keyId());
                writeError(ctx, 403, McpErrors.FORBIDDEN, "该SSE会话不属于当前调用方");
                return;
            }
            sseRegistry.touch(sessionId);
            sessionService.touch(serverKey, sessionId);
            var response = jsonRpcService.handle(serverKey, ctx.body(),
                    caller.withSession(sessionId, McpSessionService.TRANSPORT_SSE));
            if (response != null) {
                //推送前最后核对一次归属：处理期间会话可能已被回收并被他人重新占用
                var current = sseRegistry.get(sessionId);
                if (current == null || !current.ownedBy(caller.keyId(), caller.userId())) {
                    log.warn("[MCP] SSE会话归属在推送前发生变化，已放弃推送，serverKey={},sessionId={}", serverKey, sessionId);
                    writeError(ctx, 403, McpErrors.FORBIDDEN, "该SSE会话不属于当前调用方");
                    return;
                }
                current.emitter().send(new SseEvent().name("message").data(response));
            }
            ctx.status(202);
            ctx.setHandled(true);
        } catch (McpException e) {
            writeError(ctx, httpStatus(e.getCode()), e.getCode(), e.getMessage());
        } catch (Throwable e) {
            log.warn("[MCP] 消息处理失败，serverKey={}", serverKey, e);
            writeError(ctx, 500, McpErrors.INTERNAL_ERROR, "服务端处理请求异常");
        } finally {
            AuthSupport.clear();
        }
    }

    /**
     * 与会话登记信息核对归属（登记信息缺失时以注册表中的归属为准，视为一致）
     *
     * @param serverKey 服务键
     * @param sessionId 会话标识
     * @param caller    调用方
     * @return 归属一致返回true
     */
    private boolean matchesRegisteredOwner(String serverKey, String sessionId, McpCaller caller) {
        var info = sessionService.get(serverKey, sessionId);
        if (info == null) {
            return true;
        }
        return isOwnedBy(info, caller);
    }

    /**
     * 判定会话登记信息是否属于当前调用方（调用方密钥/用户与会话登记一致）
     *
     * @param info   会话登记信息
     * @param caller 调用方
     * @return 归属一致返回true
     */
    private static boolean isOwnedBy(McpSessionInfo info, McpCaller caller) {
        if (info.getKeyId() != null && !info.getKeyId().equals(caller.keyId())) {
            return false;
        }
        return info.getUserId() == null || info.getUserId().equals(caller.userId());
    }

    /**
     * Streamable HTTP 请求处理
     *
     * @param serverKey 服务键
     * @param ctx       请求上下文
     */
    private void handlePost(String serverKey, Context ctx) {
        try {
            authService.checkOrigin(ctx);
            var caller = authService.authenticate(serverKey, ctx);
            var headerSession = ctx.header(SESSION_HEADER);
            if (StringUtils.isNotEmpty(headerSession)) {
                //已登记的会话续期；initialize 由协议层在解析 clientInfo 时登记（鉴权后再续期，避免未授权请求续期他人会话）
                sessionService.touch(serverKey, headerSession);
            }
            var sessionId = StringUtils.isEmpty(headerSession) ? IdUtils.getUUID() : headerSession;
            caller = caller.withSession(sessionId, McpSessionService.TRANSPORT_HTTP);
            var response = jsonRpcService.handle(serverKey, ctx.body(), caller);
            ctx.headerSet(SESSION_HEADER, sessionId);
            if (response == null) {
                //仅通知（如 notifications/initialized）：202 空体
                ctx.status(202);
                ctx.setHandled(true);
                return;
            }
            ctx.contentType("application/json;charset=utf-8");
            ctx.output(response);
            ctx.setHandled(true);
        } catch (McpException e) {
            writeError(ctx, httpStatus(e.getCode()), e.getCode(), e.getMessage());
        } catch (Throwable e) {
            log.warn("[MCP] 端点处理异常，serverKey={}", serverKey, e);
            writeError(ctx, 500, McpErrors.INTERNAL_ERROR, "服务端处理请求异常");
        } finally {
            AuthSupport.clear();
        }
    }

    /**
     * 结束会话（无状态实现直接返回 204）
     *
     * @param serverKey 服务键
     * @param ctx       请求上下文
     */
    private void handleDelete(String serverKey, Context ctx) {
        try {
            authService.checkOrigin(ctx);
            authService.authenticate(serverKey, ctx);
            var sseSessionId = ctx.param("sessionId");
            if (sseRegistry.get(sseSessionId) == null) {
                //旧版 SSE 连接在其他节点：转发到归属节点关闭长连接并清理会话
                var info = sessionService.get(serverKey, sseSessionId);
                if (info != null && forwardService.forwardToOwner(info.getNodeId(), ctx)) {
                    return;
                }
            }
            sessionService.remove(serverKey, ctx.header(SESSION_HEADER));
            sessionService.remove(serverKey, sseSessionId);
            sseRegistry.remove(sseSessionId);
            ctx.status(204);
            ctx.setHandled(true);
        } catch (McpException e) {
            writeError(ctx, httpStatus(e.getCode()), e.getCode(), e.getMessage());
        } catch (Throwable e) {
            log.warn("[MCP] 会话结束失败，serverKey={}", serverKey, e);
            writeError(ctx, 500, McpErrors.INTERNAL_ERROR, "服务端处理请求异常");
        } finally {
            AuthSupport.clear();
        }
    }

    /**
     * 输出 JSON-RPC 错误（HTTP 状态按错误码映射）
     *
     * @param ctx     请求上下文
     * @param status  HTTP 状态码
     * @param code    JSON-RPC 错误码
     * @param message 错误消息
     */
    private void writeError(Context ctx, int status, int code, String message) {
        var error = new LinkedHashMap<String, Object>();
        error.put("code", code);
        error.put("message", message == null ? "" : message);
        var body = new LinkedHashMap<String, Object>();
        body.put("jsonrpc", "2.0");
        body.put("id", null);
        body.put("error", error);
        ctx.status(status);
        ctx.contentType("application/json;charset=utf-8");
        ctx.output(JsonUtils.serialize(body));
        ctx.setHandled(true);
    }

    /**
     * 错误码到 HTTP 状态码的映射
     *
     * @param code JSON-RPC 错误码
     * @return HTTP 状态码
     */
    private int httpStatus(int code) {
        return switch (code) {
            case McpErrors.UNAUTHORIZED -> 401;
            case McpErrors.FORBIDDEN -> 403;
            case McpErrors.SERVER_UNAVAILABLE, McpErrors.TOOL_NOT_FOUND -> 404;
            case McpErrors.INVALID_PARAMS, McpErrors.INVALID_REQUEST, McpErrors.PARSE_ERROR -> 400;
            default -> 500;
        };
    }
}
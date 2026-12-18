package com.openloom.core.service.mcp;

import com.openloom.common.utils.StringUtils;
import com.openloom.core.service.cluster.INodeRegistryService;
import lombok.extern.slf4j.XSlf4j;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okio.BufferedSink;
import okio.Okio;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.Context;

import java.io.IOException;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 旧版 MCP（HTTP+SSE）跨节点会话路由。
 * <p>SSE 推送长连接（SseEmitter）只存在于建立连接的进程内；负载均衡把后续 /message、DELETE 请求
 * 轮询到其他节点时，本地注册表必然未命中。此时按会话登记信息找到归属节点，
 * 用 sys_node.advertiseUrl 以 HTTP 原样转发（保留鉴权头与请求体），由归属节点处理并经原 SSE 连接回传。</p>
 * <p>请求携带转发标记，归属节点再次未命中时不再二次转发（防环）；归属节点离线或地址缺失时不转发，
 * 由调用方按「会话不存在」处理，客户端会重新 initialize。</p>
 */
@Component
@XSlf4j
public class McpSseForwardService {
    /**
     * 转发标记头：存在即说明本请求已由其他节点转入，禁止再次转发
     */
    public static final String HEADER_FORWARD = "X-Openloom-Mcp-Forward";
    private static final Set<String> SKIP_REQUEST_HEADERS = Set.of(
            "host", "content-length", "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
            "te", "trailer", "transfer-encoding", "upgrade", "expect",
            "x-openloom-mcp-forward");
    private static final Set<String> SKIP_RESPONSE_HEADERS = Set.of(
            "content-length", "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
            "te", "trailer", "transfer-encoding", "upgrade");

    private static final OkHttpClient HTTP_CLIENT = new OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(300, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .build();

    @Inject
    protected INodeRegistryService nodeRegistry;

    /**
     * 当前节点ID
     *
     * @return 节点ID
     */
    public String currentNodeId() {
        return nodeRegistry.getNodeId();
    }

    /**
     * 把请求转发到会话归属节点并写出响应
     *
     * @param ownerNodeId 归属节点ID（来自 MCP 会话登记）
     * @param ctx         请求上下文
     * @return true=已转发并写出响应；false=未转发（本节点即归属、归属未知或转发失败）
     */
    public boolean forwardToOwner(String ownerNodeId, Context ctx) {
        if (StringUtils.isEmpty(ownerNodeId) || ownerNodeId.equals(currentNodeId())) {
            return false;
        }
        if (StringUtils.isNotEmpty(ctx.header(HEADER_FORWARD))) {
            //请求已由其他节点转入，本地仍无会话说明归属已失效，不再二次转发
            return false;
        }
        var node = nodeRegistry.detail(ownerNodeId);
        if (node == null || StringUtils.isEmpty(node.advertiseUrl())) {
            log.warn("[MCP] 会话归属节点不在线或未登记对外地址，nodeId={}", ownerNodeId);
            return false;
        }
        var targetUrl = node.advertiseUrl() + ctx.uri().getPath()
                + (StringUtils.isEmpty(ctx.queryString()) ? "" : "?" + ctx.queryString());
        try {
            try (var response = HTTP_CLIENT.newCall(buildRequest(ctx, targetUrl)).execute()) {
                ctx.status(response.code());
                for (var name : response.headers().names()) {
                    if (SKIP_RESPONSE_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                        continue;
                    }
                    for (var value : response.headers(name)) {
                        ctx.headerAdd(name, value);
                    }
                }
                var body = response.body();
                if (body != null) {
                    try (var stream = body.byteStream()) {
                        ctx.output(stream);
                    }
                }
                ctx.setHandled(true);
            }
            log.debug("[MCP] 请求已转发到会话归属节点，nodeId={},url={}", ownerNodeId, targetUrl);
            return true;
        } catch (RuntimeException | IOException e) {
            log.warn("[MCP] 转发到会话归属节点失败，nodeId={},url={},原因={}", ownerNodeId, targetUrl, e.getMessage());
            return false;
        }
    }

    /**
     * 按原请求构造转发请求：保留鉴权与业务头、流式转发请求体、附加转发标记
     */
    private Request buildRequest(Context ctx, String targetUrl) throws IOException {
        var method = ctx.method() == null ? "POST" : ctx.method().toUpperCase(Locale.ROOT);
        var builder = new Request.Builder().url(targetUrl).method(method, buildBody(ctx, method));
        for (var name : ctx.headerNames()) {
            if (SKIP_REQUEST_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                continue;
            }
            var values = ctx.headerValues(name);
            if (values == null) {
                continue;
            }
            for (var value : values) {
                builder.addHeader(name, value);
            }
        }
        builder.header(HEADER_FORWARD, currentNodeId());
        return builder.build();
    }

    private RequestBody buildBody(Context ctx, String method) throws IOException {
        if ("GET".equals(method) || "HEAD".equals(method) || "OPTIONS".equals(method)) {
            return null;
        }
        var contentType = ctx.contentType();
        var mediaType = StringUtils.isEmpty(contentType) ? null : MediaType.parse(contentType);
        var inputStream = ctx.bodyAsStream();
        if (inputStream == null) {
            return null;
        }
        return new RequestBody() {
            @Override
            public MediaType contentType() {
                return mediaType;
            }

            @Override
            public boolean isOneShot() {
                return true;
            }

            @Override
            public void writeTo(BufferedSink sink) throws IOException {
                try (inputStream) {
                    sink.writeAll(Okio.source(inputStream));
                }
            }
        };
    }
}

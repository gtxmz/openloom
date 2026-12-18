package com.openloom.core.interceptor;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.utils.IdUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.cluster.AdvertiseUrl;
import com.openloom.core.service.cluster.ILeaderService;
import com.openloom.core.service.impl.monitor.ForwardMetrics;
import com.openloom.core.utils.ClusterUtils;
import com.openloom.core.utils.IpUtils;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.BufferedSink;
import okio.Okio;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.handle.Filter;
import org.noear.solon.core.handle.FilterChain;
import org.slf4j.MDC;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 单入口集群下的 leader 透明转发。
 * <p>负载均衡把 /master/** 轮询到任意节点时，非 leader 节点在服务端内部把请求转发到当前 leader，
 * 而不是回 503，避免用户在故障转移窗口感知到随机失败。转发排在全量日志/鉴权之前（index=-100），
 * 入口节点只做转发，业务审计只发生在真正处理请求的 leader 上。</p>
 * <p>访问者 IP 判定不受影响：转发时保留原有 X-Forwarded-For 链并追加「入口节点看到的客户端IP」，
 * 集群节点地址自动并入 IpUtils 可信代理列表，因此 leader 节点解析出的仍是真实客户端IP；
 * 额外的 X-Openloom-Client-IP 仅作透传与审计辅助，绝不作为判定依据（防止客户端伪造）。</p>
 * <p>leader 切换竞态：普通请求体（JSON/表单等，上限 {@value #REPLAY_BODY_MAX_BYTES} 字节）缓冲为字节数组可重放；
 * 仅可安全重试的失败（目标节点回带非主节点标记且请求体可重放、GET/HEAD、写请求确定连接未建立）才刷新 leader 重试 1 次，
 * 读超时/请求已发出后的失败绝不重试（避免非幂等写重复执行）；multipart 与大流式请求体、流式/SSE/下载类长请求不转发或保持一次性转发。</p>
 */
@Slf4j
@Component(index = -100)
public class LeaderForwardFilter implements Filter {
    /**
     * 跨节点 TraceId 透传头：入口节点生成，leader 端复用，保证一次请求在两端日志可串联
     */
    public static final String HEADER_TRACE_ID = "X-Openloom-Trace-Id";
    private static final String HEADER_HOP = "X-Openloom-Forward-Hop";
    private static final String HEADER_CLIENT_IP = "X-Openloom-Client-IP";
    private static final String HEADER_FORWARD_MISS = "X-Openloom-Forward-Miss";
    private static final String HEADER_XFF = "X-Forwarded-For";
    /**
     * 可缓冲重放的请求体上限：超过即退化为流式一次性转发
     */
    private static final int REPLAY_BODY_MAX_BYTES = 2 * 1024 * 1024;
    /**
     * 转发最大尝试次数（含首次）：仅可安全重试的失败才会触发第 2 次尝试
     */
    private static final int MAX_FORWARD_ATTEMPTS = 2;
    private static final Set<String> SKIP_REQUEST_HEADERS = Set.of(
            "host", "content-length", "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
            "te", "trailer", "transfer-encoding", "upgrade", "expect",
            "x-forwarded-for", "x-openloom-forward-hop", "x-openloom-client-ip",
            "x-openloom-trace-id", "x-openloom-forward-miss");
    private static final Set<String> SKIP_RESPONSE_HEADERS = Set.of(
            "content-length", "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
            "te", "trailer", "transfer-encoding", "upgrade", "x-openloom-forward-miss");

    /**
     * 选主实现在部署插件（standalone/cluster）中注册，晚于 core 的 bean 扫描；
     * 因此请求到达时再解析，避免启动期强制依赖。
     */
    private volatile ILeaderService leaderService;
    /**
     * 普通/上传两类转发客户端按配置懒构建（配置只在首次转发时读取一次）
     */
    private volatile OkHttpClient forwardClient;
    private volatile OkHttpClient uploadClient;

    private ILeaderService leaderService() {
        var service = leaderService;
        if (service == null) {
            service = Solon.context().getBean(ILeaderService.class);
            leaderService = service;
        }
        return service;
    }

    private OkHttpClient client(boolean upload) {
        if (forwardClient == null) {
            synchronized (this) {
                if (forwardClient == null) {
                    long connectMs = Solon.cfg().getLong(ConfigKey.CLUSTER_FORWARD_CONNECT_TIMEOUT_MS, 3000L);
                    long readMs = Solon.cfg().getLong(ConfigKey.CLUSTER_FORWARD_READ_TIMEOUT_MS, 60000L);
                    long uploadMs = Solon.cfg().getLong(ConfigKey.CLUSTER_FORWARD_UPLOAD_TIMEOUT_MS, 120000L);
                    forwardClient = buildClient(connectMs, readMs, readMs);
                    uploadClient = buildClient(connectMs, uploadMs, uploadMs);
                }
            }
        }
        return upload ? uploadClient : forwardClient;
    }

    private static OkHttpClient buildClient(long connectMs, long readMs, long writeMs) {
        return new OkHttpClient.Builder()
                .connectTimeout(connectMs, TimeUnit.MILLISECONDS)
                .readTimeout(readMs, TimeUnit.MILLISECONDS)
                .writeTimeout(writeMs, TimeUnit.MILLISECONDS)
                .retryOnConnectionFailure(false)
                .followRedirects(false)
                .build();
    }

    @Override
    public void doFilter(Context ctx, FilterChain chain) throws Throwable {
        if (!ClusterUtils.isClusterMode()) {
            chain.doFilter(ctx);
            return;
        }
        var prefix = Solon.cfg().get(ConfigKey.CLUSTER_FORWARD_PATH_PREFIX, "/master/");
        var service = leaderService();
        if (!shouldForward(ctx.path(), prefix, service)) {
            chain.doFilter(ctx);
            return;
        }
        if (isLongLivedRequest(ctx)) {
            // 流式/SSE/下载类长请求不纳入 leader 转发：转发链有读超时约束且长连接跨节点难以收敛，
            // 此类接口应挂普通路径（各节点直接处理），不放在 /master/ 前缀下
            log.warn("流式/SSE/下载类请求位于 leader-only 前缀下，不纳入转发，由当前节点直接处理：path={}", ctx.path());
            chain.doFilter(ctx);
            return;
        }
        var leaderUrl = service.leaderAdvertiseUrl();
        if (StringUtils.isEmpty(leaderUrl) || isSelf(leaderUrl)) {
            // 选主尚未收敛（旧 leader 失效、新 leader 未就绪）时短暂拒绝，客户端可立即重试
            writeUnavailable(ctx, "集群正在切换主节点，请稍后重试");
            return;
        }
        var hop = parseHop(ctx.header(HEADER_HOP));
        var maxHops = Solon.cfg().getInt(ConfigKey.CLUSTER_FORWARD_MAX_HOPS, 2);
        if (hop >= maxHops) {
            log.error("集群内转发跳数超限（hop={}，path={}），疑似成环", hop, ctx.path());
            ctx.status(508);
            ctx.output("转发跳数超限");
            return;
        }
        var traceId = resolveTraceId(ctx, hop);
        MDC.put("TRACE_ID", Long.toString(traceId));
        try {
            var body = prepareBody(ctx);
            var method = ctx.method() == null ? "" : ctx.method().toUpperCase(Locale.ROOT);
            // 可重放请求体（无体或已缓冲）才具备重试前提；流式一次性请求体无法重放
            boolean replayable = body.replayable();
            for (int attempt = 1; ; attempt++) {
                var targetUrl = targetUrl(leaderUrl, ctx);
                var startedAt = System.nanoTime();
                String failure = "未知原因";
                boolean forwardMiss = false;
                Throwable failureCause = null;
                Response response;
                try {
                    var request = buildRequest(ctx, targetUrl, hop, traceId, body);
                    response = client(body.upload()).newCall(request).execute();
                } catch (IOException | RuntimeException e) {
                    ForwardMetrics.recordFailure(elapsedMillis(startedAt), hop + 1);
                    failure = e.getMessage();
                    failureCause = e;
                    log.warn("转发到主节点失败：url={}，traceId={}，第{}次，{}", targetUrl, traceId, attempt, e.getMessage());
                    response = null;
                }
                if (response != null) {
                    try {
                        long costMs = elapsedMillis(startedAt);
                        if (response.header(HEADER_FORWARD_MISS) == null) {
                            ForwardMetrics.recordSuccess(costMs, hop + 1);
                            try {
                                writeResponse(ctx, response);
                            } catch (IOException | RuntimeException e) {
                                // 回写客户端失败（客户端断开等）时 leader 已执行完成，绝不重试以免非幂等请求重复执行
                                log.warn("转发响应回写客户端失败：traceId={}，path={}，{}", traceId, ctx.path(), e.getMessage());
                            }
                            return;
                        }
                        ForwardMetrics.recordFailure(costMs, hop + 1);
                        forwardMiss = true;
                        failure = "目标节点声明非主节点（" + response.code() + "）";
                    } finally {
                        response.close();
                    }
                }
                // 重试安全边界：
                // - 目标节点回带非主节点标记：请求未被执行业务（仅拒绝），请求体可重放时可刷新 leader 重试
                // - 网络异常：GET/HEAD 幂等可重试；写请求仅确定连接未建立（请求未发出）才重试，
                //   读超时/请求已发出后的失败可能已在 leader 执行，绝不重试以免非幂等写重复执行
                boolean retryable = replayable && (forwardMiss || canRetryOnError(method, failureCause));
                if (retryable && attempt < MAX_FORWARD_ATTEMPTS) {
                    var refreshed = service.leaderAdvertiseUrl();
                    if (StringUtils.isNotEmpty(refreshed) && !isSelf(refreshed)) {
                        leaderUrl = refreshed;
                        ForwardMetrics.recordRetry();
                        log.warn("转发失败（{}），已刷新主节点重试：traceId={}，path={}", failure, traceId, ctx.path());
                        continue;
                    }
                }
                log.warn("转发到主节点失败（{}），不再重试：traceId={}，path={}", failure, traceId, ctx.path());
                writeUnavailable(ctx, "主节点暂时不可用，请稍后重试");
                return;
            }
        } catch (IOException | RuntimeException e) {
            log.warn("读取待转发请求失败：traceId={}，{}", traceId, e.getMessage());
            writeUnavailable(ctx, "主节点暂时不可用，请稍后重试");
        } finally {
            MDC.remove("TRACE_ID");
        }
    }

    /**
     * 是否需要把请求转发到主节点：仅 /master/ 前缀且当前节点不是主节点（选主服务尚未就绪时由主链路后续判空处理）
     *
     * @param path    请求路径
     * @param prefix  转发前缀
     * @param service 选主服务
     * @return 需要转发返回 true
     */
    static boolean shouldForward(String path, String prefix, ILeaderService service) {
        return path.startsWith(prefix) && service != null && !service.isLeader();
    }

    /**
     * 是否为流式/SSE/下载类长请求：此类响应持续输出或体积不可控，经转发链会受读超时约束并长期占用转发连接，
     * 不纳入 leader 转发（应由接口挂普通路径，各节点直接处理）
     *
     * @param ctx 请求上下文
     * @return 流式/SSE/下载类请求返回 true
     */
    static boolean isLongLivedRequest(Context ctx) {
        var accept = ctx.header("Accept");
        if (StringUtils.isNotEmpty(accept)) {
            var lower = accept.toLowerCase(Locale.ROOT);
            if (lower.contains("text/event-stream") || lower.contains("application/x-ndjson")
                    || lower.contains("application/octet-stream")) {
                return true;
            }
        }
        // 带 Range 的断点续传/分段读取请求通常为文件下载或流式读取
        var range = ctx.header("Range");
        return StringUtils.isNotEmpty(range);
    }

    /**
     * 网络异常是否可安全重试：GET/HEAD 为幂等方法，重试不会产生额外副作用；其余写请求
     * 仅在异常链明确为连接未建立（ConnectException/UnknownHostException/连接超时，请求尚未发出）时重试，
     * 读超时（SocketTimeoutException）或连接中断时请求可能已被 leader 执行，绝不重试
     *
     * @param method 请求方法（大写）
     * @param error  转发异常（无异常时为空）
     * @return 可安全重试返回 true
     */
    static boolean canRetryOnError(String method, Throwable error) {
        if (error == null) {
            return false;
        }
        if ("GET".equals(method) || "HEAD".equals(method)) {
            return true;
        }
        for (var current = error; current != null; current = current.getCause()) {
            if (current instanceof ConnectException || current instanceof UnknownHostException) {
                return true;
            }
            if (current instanceof SocketTimeoutException && current.getMessage() != null
                    && current.getMessage().toLowerCase(Locale.ROOT).contains("connect timed out")) {
                return true;
            }
            if (current.getCause() == current) {
                break;
            }
        }
        return false;
    }

    private static String targetUrl(String leaderUrl, Context ctx) {
        // 前缀判定用去掉 contextPath 的 path，转发目标保留完整 URI 路径（含 contextPath）
        return leaderUrl + ctx.uri().getPath()
                + (StringUtils.isEmpty(ctx.queryString()) ? "" : "?" + ctx.queryString());
    }

    /**
     * 入口节点（hop=0）一律新生成 TraceId，忽略客户端自带值防止伪造；集群内后续跳沿用上游传入值
     */
    private static long resolveTraceId(Context ctx, int hop) {
        if (hop > 0) {
            var incoming = ctx.header(HEADER_TRACE_ID);
            if (StringUtils.isNotEmpty(incoming)) {
                try {
                    return Long.parseLong(incoming.trim());
                } catch (NumberFormatException ignored) {
                    // 上游值非法时退化为新生成
                }
            }
        }
        return IdUtils.getId();
    }

    private static Request buildRequest(Context ctx, String targetUrl, int hop, long traceId, PreparedBody body) {
        var method = ctx.method().toUpperCase(Locale.ROOT);
        // GET/HEAD/OPTIONS 不允许携带请求体（OkHttp 会拒绝）
        boolean bodyless = "GET".equals(method) || "HEAD".equals(method) || "OPTIONS".equals(method);
        var builder = new Request.Builder().url(targetUrl).method(method, bodyless ? null : body.toRequestBody());
        for (var name : ctx.headerNames()) {
            var lower = name.toLowerCase(Locale.ROOT);
            if (SKIP_REQUEST_HEADERS.contains(lower)) {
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
        // 保留客户端原有代理链，再追加入口节点看到的客户端IP；leader 侧按可信代理规则从右向左解析
        var clientIp = IpUtils.getIp(ctx);
        var priorXff = ctx.header(HEADER_XFF);
        builder.header(HEADER_XFF, StringUtils.isEmpty(priorXff) ? clientIp : priorXff + ", " + clientIp);
        builder.header(HEADER_CLIENT_IP, clientIp);
        builder.header(HEADER_HOP, String.valueOf(hop + 1));
        builder.header(HEADER_TRACE_ID, String.valueOf(traceId));
        return builder.build();
    }

    /**
     * 准备待转发请求体：普通请求体在上限内整份缓冲以支持重放重试；
     * multipart/二进制流或超限请求体保持流式转发，避免大文件（插件JAR、附件上传）整份读入内存
     */
    private static PreparedBody prepareBody(Context ctx) throws IOException {
        var method = ctx.method().toUpperCase(Locale.ROOT);
        if ("GET".equals(method) || "HEAD".equals(method) || "OPTIONS".equals(method)) {
            return PreparedBody.NONE;
        }
        var contentType = ctx.contentType();
        var mediaType = StringUtils.isEmpty(contentType) ? null : MediaType.parse(contentType);
        var lowerType = StringUtils.isEmpty(contentType) ? "" : contentType.toLowerCase(Locale.ROOT);
        boolean upload = lowerType.startsWith("multipart/") || lowerType.startsWith("application/octet-stream");
        var input = ctx.bodyAsStream();
        if (input == null) {
            return new PreparedBody(mediaType, new byte[0], null, upload);
        }
        if (upload) {
            return new PreparedBody(mediaType, null, input, true);
        }
        var buffer = new ByteArrayOutputStream();
        var chunk = new byte[8192];
        int read;
        while (buffer.size() <= REPLAY_BODY_MAX_BYTES && (read = input.read(chunk)) != -1) {
            buffer.write(chunk, 0, read);
        }
        if (buffer.size() <= REPLAY_BODY_MAX_BYTES) {
            input.close();
            return new PreparedBody(mediaType, buffer.toByteArray(), null, false);
        }
        // 超过可重放上限：已读前缀与剩余流拼接为流式一次性请求体
        var stream = new SequenceInputStream(new ByteArrayInputStream(buffer.toByteArray()), input);
        return new PreparedBody(mediaType, null, stream, false);
    }

    private static long elapsedMillis(long startedAtNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAtNanos);
    }

    private static void writeResponse(Context ctx, Response response) throws IOException {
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
    }

    private static boolean isSelf(String leaderUrl) {
        var leader = AdvertiseUrl.parse(leaderUrl);
        var self = AdvertiseUrl.parse(Solon.cfg().get(ConfigKey.CLUSTER_ADVERTISE_URL));
        if (leader == null || self == null) {
            return false;
        }
        return leader.host().equalsIgnoreCase(self.host()) && leader.port() == self.port();
    }

    private static int parseHop(String raw) {
        if (StringUtils.isEmpty(raw)) {
            return 0;
        }
        try {
            return Math.max(0, Integer.parseInt(raw.trim()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void writeUnavailable(Context ctx, String message) {
        ctx.status(503);
        ctx.headerSet("Retry-After", "1");
        // 非主节点/未处理标记：上游转发节点据此刷新 leader 重试，不向下一层透传
        ctx.headerSet(HEADER_FORWARD_MISS, "1");
        ctx.output(message);
    }

    /**
     * 待转发请求体：bytes 非 null 为可重放（无体/已缓冲），stream 非 null 为流式一次性
     */
    private record PreparedBody(MediaType mediaType, byte[] bytes, InputStream stream, boolean upload) {
        private static final PreparedBody NONE = new PreparedBody(null, new byte[0], null, false);

        private boolean replayable() {
            return stream == null;
        }

        private RequestBody toRequestBody() {
            if (stream != null) {
                final var source = stream;
                final var type = mediaType;
                return new RequestBody() {
                    @Override
                    public MediaType contentType() {
                        return type;
                    }

                    @Override
                    public boolean isOneShot() {
                        return true;
                    }

                    @Override
                    public void writeTo(BufferedSink sink) throws IOException {
                        try (source) {
                            sink.writeAll(Okio.source(source));
                        }
                    }
                };
            }
            final var content = bytes;
            final var type = mediaType;
            return new RequestBody() {
                @Override
                public MediaType contentType() {
                    return type;
                }

                @Override
                public long contentLength() {
                    return content.length;
                }

                @Override
                public void writeTo(BufferedSink sink) throws IOException {
                    sink.write(content);
                }
            };
        }
    }
}

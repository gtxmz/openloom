package com.openloom.core.utils;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.HttpRequestException;
import com.openloom.core.domain.log.SysReqLogEntity;
import com.openloom.core.kernel.http.HttpResult;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import okhttp3.MediaType;
import okhttp3.Response;
import okhttp3.sse.EventSource;
import okhttp3.sse.EventSourceListener;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.http.HttpSupport;

/**
 * HttpSupport 直连请求测试。
 *
 * <p>直连请求不依赖接口配置与Solon容器：不查库、不写外发日志，
 * 默认按HTTP状态码2xx判定成功。这里用JDK自带的HttpServer起本地服务验证。</p>
 */
class HttpUtilsDirectTest {
    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private final AtomicReference<byte[]> lastBodyBytes = new AtomicReference<>();
    private final AtomicReference<String> lastContentType = new AtomicReference<>();
    private final AtomicReference<String> lastQuery = new AtomicReference<>();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                var path = exchange.getRequestURI().getPath();
                lastQuery.set(exchange.getRequestURI().getRawQuery());
                lastContentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
                var bodyBytes = exchange.getRequestBody().readAllBytes();
                lastBodyBytes.set(bodyBytes);
                lastBody.set(new String(bodyBytes, StandardCharsets.UTF_8));
                switch (path) {
                    case "/fail" -> respond(exchange, 400, "{\"code\":1}");
                    case "/json" -> respond(exchange, 200, "{\"name\":\"openloom\",\"age\":3}");
                    case "/sse" -> respondSse(exchange);
                    case "/result" -> {
                        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
                        exchange.getResponseHeaders().add("X-Trace", "abc");
                        respond(exchange, 200, "{\"msg\":\"中文\"}");
                    }
                    case "/gbk" -> respondBytes(exchange, 200, "中文".getBytes(Charset.forName("GBK")),
                            "text/plain; charset=GBK");
                    case "/redirect" -> {
                        exchange.getResponseHeaders().add("Location", "/ok");
                        exchange.sendResponseHeaders(302, -1);
                    }
                    case "/slow" -> {
                        Thread.sleep(800);
                        respond(exchange, 200, "slow");
                    }
                    default -> respond(exchange, 200, "ok");
                }
            } catch (Exception e) {
                // 忽略，由exchange关闭兜底
            } finally {
                exchange.close();
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        var bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private static void respondBytes(HttpExchange exchange, int status, byte[] bytes, String contentType) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", contentType);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private static String headerValue(HttpResult result, String name) {
        return result.headers().entrySet().stream()
                .filter(e -> e.getKey().equalsIgnoreCase(name))
                .flatMap(e -> e.getValue().stream())
                .findFirst().orElse(null);
    }

    private static void respondSse(HttpExchange exchange) throws IOException, InterruptedException {
        exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
        exchange.sendResponseHeaders(200, 0);
        var out = exchange.getResponseBody();
        out.write("data: {\"x\":1}\n\n".getBytes(StandardCharsets.UTF_8));
        out.flush();
        Thread.sleep(50);
        out.write("data: {\"x\":2}\n\n".getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    @Test
    void getSendsQueryParams() {
        var result = HttpSupport.get(baseUrl + "/get")
                .addQueryParam("a", "1")
                .addQueryParam("b", "中文")
                .execute();
        assertEquals("ok", result);
        assertEquals("a=1&b=%E4%B8%AD%E6%96%87", lastQuery.get());
    }

    @Test
    void postSendsJsonBodyAndTransfersToEntity() {
        var resp = HttpSupport.post(baseUrl + "/json")
                .jsonBody(Map.of("k", "v"))
                .execute(MyResp.class);
        assertEquals("{\"k\":\"v\"}", lastBody.get());
        assertTrue(lastContentType.get().startsWith("application/json"));
        assertEquals("openloom", resp.name);
        assertEquals(3, resp.age);
    }

    @Test
    void postSendsFormBody() {
        var result = HttpSupport.post(baseUrl + "/form")
                .formBody(Map.of("a", "1"))
                .execute();
        assertEquals("ok", result);
        assertEquals("a=1", lastBody.get());
        assertTrue(lastContentType.get().contains("application/x-www-form-urlencoded"));
    }

    @Test
    void executeSuccessByHttpStatus() {
        assertTrue(HttpSupport.get(baseUrl + "/ok").executeSuccess());
        assertFalse(HttpSupport.get(baseUrl + "/fail").executeSuccess());
    }

    @Test
    void executeSuccessUsesCustomAnalyzer() {
        assertTrue(HttpSupport.get(baseUrl + "/ok").executeSuccess(body -> body.contains("ok")));
        assertFalse(HttpSupport.get(baseUrl + "/ok").executeSuccess(body -> body.contains("missing")));
        // 分析器抛异常按失败处理，不向调用方抛出
        assertFalse(HttpSupport.get(baseUrl + "/ok").executeSuccess(body -> {
            throw new IllegalStateException("boom");
        }));
    }

    @Test
    void executeNotNullThrowsWhenResponseFails() {
        assertThrows(HttpRequestException.class, () -> HttpSupport.get(baseUrl + "/fail")
                .executeNotNull(MyResp.class, body -> true));
    }

    @Test
    void rejectsLoggingAbilityOnDirectRequest() {
        assertThrows(ArgumentException.class, () -> HttpSupport.get(baseUrl + "/ok").recordLogs(true));
        assertThrows(ArgumentException.class, () -> HttpSupport.get(baseUrl + "/ok").setLog(new SysReqLogEntity()));
        assertThrows(ArgumentException.class, () -> HttpSupport.get(baseUrl + "/ok").executeAsync());
    }

    @Test
    void rejectsInvalidUrl() {
        assertThrows(ArgumentException.class, () -> HttpSupport.get("not a url"));
        assertThrows(ArgumentException.class, () -> HttpSupport.request(baseUrl, null));
    }

    @Test
    void sseReceivesEventsWithoutLogContext() throws InterruptedException {
        List<String> events = new CopyOnWriteArrayList<>();
        var latch = new CountDownLatch(1);
        var source = HttpSupport.get(baseUrl + "/sse").executeSse(new EventSourceListener() {
            @Override
            public void onEvent(@NonNull EventSource eventSource, @Nullable String id,
                                @Nullable String type, @NonNull String data) {
                events.add(data);
            }

            @Override
            public void onClosed(@NonNull EventSource eventSource) {
                latch.countDown();
            }

            @Override
            public void onFailure(@NonNull EventSource eventSource, @Nullable Throwable t,
                                  @Nullable Response response) {
                latch.countDown();
            }
        });
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS), "SSE连接未在5秒内结束");
            assertEquals(2, events.size());
        } finally {
            source.cancel();
        }
    }

    @Test
    void executeResultReturnsStatusHeadersBytesAndText() {
        var result = HttpSupport.get(baseUrl + "/result").executeResult();
        assertEquals(200, result.statusCode());
        assertTrue(result.successful());
        assertEquals("abc", headerValue(result, "X-Trace"));
        assertEquals("{\"msg\":\"中文\"}", result.bodyText());
        assertArrayEquals("{\"msg\":\"中文\"}".getBytes(StandardCharsets.UTF_8), result.bodyBytes());
    }

    @Test
    void executeResultKeepsNon2xxStatus() {
        var result = HttpSupport.get(baseUrl + "/fail").executeResult();
        assertEquals(400, result.statusCode());
        assertFalse(result.successful());
        assertEquals("{\"code\":1}", result.bodyText());
    }

    @Test
    void executeResultDecodesByResponseCharset() {
        var result = HttpSupport.get(baseUrl + "/gbk").executeResult();
        assertTrue(result.successful());
        assertEquals("中文", result.bodyText());
        assertArrayEquals("中文".getBytes(Charset.forName("GBK")), result.bodyBytes());
    }

    @Test
    void rawBodySendsBytesAndContentType() {
        var data = new byte[]{0, 1, 2, (byte) 0xFF};
        var result = HttpSupport.post(baseUrl + "/raw")
                .rawBody(data, MediaType.parse("application/octet-stream"))
                .executeResult();
        assertTrue(result.successful());
        assertArrayEquals(data, lastBodyBytes.get());
        assertTrue(lastContentType.get().startsWith("application/octet-stream"));
    }

    @Test
    void redirectNotFollowedByDefaultAndCanBeEnabledByCustomizer() {
        // 默认客户端不跟随重定向，返回302原始响应
        var notFollowed = HttpSupport.get(baseUrl + "/redirect").executeResult();
        assertEquals(302, notFollowed.statusCode());
        assertEquals("/ok", headerValue(notFollowed, "Location"));
        // 定制显式开启重定向后跟随302
        var followed = HttpSupport.get(baseUrl + "/redirect")
                .client(b -> b.followRedirects(true).followSslRedirects(true))
                .executeResult();
        assertEquals(200, followed.statusCode());
        assertEquals("ok", followed.bodyText());
    }

    @Test
    void clientCustomizerReadTimeoutThrows() {
        assertThrows(HttpRequestException.class, () -> HttpSupport.get(baseUrl + "/slow")
                .client(b -> b.readTimeout(100, TimeUnit.MILLISECONDS).callTimeout(5, TimeUnit.SECONDS))
                .executeResult());
    }

    @Test
    void networkFailureThrowsHttpRequestException() throws IOException {
        int freePort;
        try (var socket = new ServerSocket(0)) {
            freePort = socket.getLocalPort();
        }
        assertThrows(HttpRequestException.class, () -> HttpSupport.get("http://127.0.0.1:" + freePort + "/")
                .client(b -> b.connectTimeout(1, TimeUnit.SECONDS).callTimeout(2, TimeUnit.SECONDS))
                .executeResult());
    }

    /**
     * 用于验证结果反序列化的响应实体
     */
    public static class MyResp {
        /**
         * 名称
         */
        public String name;
        /**
         * 年龄
         */
        public int age;
    }
}

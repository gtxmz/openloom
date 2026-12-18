package com.openloom.core.service.mcp;

import com.openloom.common.utils.StringUtils;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.web.sse.SseEmitter;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 旧版 MCP（HTTP+SSE）会话登记：GET /sse 建立的连接按会话ID登记，
 * POST /message 按 sessionId 找回连接回传结果。
 * <p>会话记录归属（密钥/用户），message 端点据此校验调用方与连接建立者一致，防止任一合法密钥向他人连接注入响应；
 * 连接数受「单密钥上限 + 全局上限」约束，超时未活动的连接由后台清扫回收（SseEmitter 本身不设超时，需要主动兜底）。
 * 会话映射在进程内，集群部署需 sticky 或 MCP 走单节点</p>
 */
@Component
@XSlf4j
public class McpSseSessionRegistry {
    /**
     * 单密钥最大并发 SSE 连接数
     */
    private static final int MAX_CONNECTIONS_PER_OWNER = 20;
    /**
     * 单实例全局最大并发 SSE 连接数
     */
    private static final int MAX_CONNECTIONS_TOTAL = 500;
    /**
     * 空闲回收阈值（毫秒）：超过该时长没有任何 message 请求的连接视为僵尸连接
     */
    private static final long IDLE_TIMEOUT_MS = 30 * 60 * 1000L;
    /**
     * 空闲清扫周期（秒）
     */
    private static final long SWEEP_INTERVAL_SECONDS = 60L;

    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    /**
     * 清扫互斥标记：避免定时清扫与登记前清扫叠加执行
     */
    private final AtomicBoolean sweeping = new AtomicBoolean(false);

    public McpSseSessionRegistry() {
        SessionSweeper.EXECUTOR.scheduleWithFixedDelay(this::sweepIdleQuietly,
                SWEEP_INTERVAL_SECONDS, SWEEP_INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    /**
     * 空闲清扫线程（单线程守护线程）
     */
    private static final class SessionSweeper {
        private static final ScheduledExecutorService EXECUTOR = Executors.newSingleThreadScheduledExecutor(task -> {
            var thread = new Thread(task, "mcp-sse-session-sweeper");
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * 登记连接并返回会话ID
     *
     * @param serverKey 服务键
     * @param emitter   SSE 发送器
     * @param keyId     建立连接的密钥ID（平台内调用可为null）
     * @param userId    建立连接的用户ID（可为null）
     * @return 会话ID；连接数超限返回null（调用方应按拒绝处理）
     */
    @Nullable
    public String register(String serverKey, SseEmitter emitter, @Nullable Long keyId, @Nullable Long userId) {
        sweepIdle();
        if (!withinLimits(keyId)) {
            log.warn("[MCP] SSE连接数超限被拒绝，serverKey={},keyId={},当前连接数={}", serverKey, keyId, sessions.size());
            return null;
        }
        var sessionId = IdUtils.getUUID();
        sessions.put(sessionId, new Session(serverKey, emitter, keyId, userId));
        emitter.onCompletion(() -> sessions.remove(sessionId));
        emitter.onError(e -> {
            log.warn("[MCP] SSE连接异常，sessionId={}", sessionId, e);
            sessions.remove(sessionId);
        });
        return sessionId;
    }

    /**
     * 按会话ID取连接
     *
     * @param sessionId 会话标识
     * @return 会话，不存在返回null
     */
    @Nullable
    public Session get(String sessionId) {
        return StringUtils.isEmpty(sessionId) ? null : sessions.get(sessionId);
    }

    /**
     * 记录会话最近活动时间（message 端点每次成功鉴权后调用，供空闲回收判定）
     *
     * @param sessionId 会话标识
     */
    public void touch(String sessionId) {
        var session = get(sessionId);
        if (session != null) {
            session.lastActive = System.currentTimeMillis();
        }
    }

    /**
     * 移除会话
     *
     * @param sessionId 会话标识
     */
    public void remove(String sessionId) {
        if (StringUtils.isNotEmpty(sessionId)) {
            sessions.remove(sessionId);
        }
    }

    /**
     * 判定是否仍可接纳新连接（全局上限与单密钥上限）
     *
     * @param keyId 密钥ID
     * @return 可接纳返回true
     */
    private boolean withinLimits(@Nullable Long keyId) {
        if (sessions.size() >= MAX_CONNECTIONS_TOTAL) {
            return false;
        }
        if (keyId == null) {
            return true;
        }
        int owned = 0;
        for (var session : sessions.values()) {
            if (keyId.equals(session.keyId) && ++owned >= MAX_CONNECTIONS_PER_OWNER) {
                return false;
            }
        }
        return true;
    }

    /**
     * 回收空闲连接（周期调用，异常不外泄）
     */
    private void sweepIdleQuietly() {
        try {
            sweepIdle();
        } catch (Throwable e) {
            log.warn("[MCP] SSE空闲连接清扫异常", e);
        }
    }

    /**
     * 回收超过空闲阈值的连接：关闭发送器并移出登记表
     */
    private void sweepIdle() {
        if (!sweeping.compareAndSet(false, true)) {
            return;
        }
        try {
            long now = System.currentTimeMillis();
            for (var entry : sessions.entrySet()) {
                var session = entry.getValue();
                if (now - session.lastActive < IDLE_TIMEOUT_MS) {
                    continue;
                }
                if (sessions.remove(entry.getKey(), session)) {
                    log.info("[MCP] 回收空闲SSE连接，serverKey={},keyId={},空闲时长={}ms",
                            session.serverKey, session.keyId, now - session.lastActive);
                    completeQuietly(session.emitter);
                }
            }
        } finally {
            sweeping.set(false);
        }
    }

    /**
     * 静默关闭发送器（清扫路径，失败仅记日志）
     */
    private static void completeQuietly(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (Throwable e) {
            log.debug("[MCP] 关闭空闲SSE连接失败：{}", e.getMessage());
        }
    }

    /**
     * 会话：所属服务键、发送器与归属身份；最近活动时间由注册表在收到 message 时刷新
     */
    public static final class Session {
        private final String serverKey;
        private final SseEmitter emitter;
        private final Long keyId;
        private final Long userId;
        private final long createdAt;
        private volatile long lastActive;

        private Session(String serverKey, SseEmitter emitter, Long keyId, Long userId) {
            this.serverKey = serverKey;
            this.emitter = emitter;
            this.keyId = keyId;
            this.userId = userId;
            this.createdAt = System.currentTimeMillis();
            this.lastActive = this.createdAt;
        }

        /**
         * 服务键
         *
         * @return 建立连接时的服务键
         */
        public String serverKey() {
            return serverKey;
        }

        /**
         * SSE 发送器
         *
         * @return 发送器
         */
        public SseEmitter emitter() {
            return emitter;
        }

        /**
         * 建立连接的密钥ID
         *
         * @return 密钥ID，可能为null
         */
        @Nullable
        public Long keyId() {
            return keyId;
        }

        /**
         * 建立连接的用户ID
         *
         * @return 用户ID，可能为null
         */
        @Nullable
        public Long userId() {
            return userId;
        }

        /**
         * 连接建立时间
         *
         * @return 建立时间（epoch 毫秒）
         */
        public long createdAt() {
            return createdAt;
        }

        /**
         * 调用方是否为连接建立者（密钥一致且用户一致）
         *
         * @param callerKeyId  调用方密钥ID
         * @param callerUserId 调用方用户ID
         * @return 归属一致返回true
         */
        public boolean ownedBy(@Nullable Long callerKeyId, @Nullable Long callerUserId) {
            if (keyId != null && !keyId.equals(callerKeyId)) {
                return false;
            }
            return userId == null || userId.equals(callerUserId);
        }
    }
}

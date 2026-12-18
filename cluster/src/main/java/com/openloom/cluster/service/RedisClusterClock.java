package com.openloom.cluster.service;

import com.openloom.core.utils.ClusterUtils;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Destroy;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;

import java.util.List;

/**
 * 集群统一时钟：以 Redis 服务端时间校准本地时间偏移，消除节点间时钟偏差对心跳存活判定与任务 misfire 判定的一致性问题。
 * <p>Redis 不可用时回退本地时钟并告警，避免时间源故障拖垮调度与节点治理。</p>
 */
@Slf4j
@Component
public class RedisClusterClock {
    /**
     * 仅用于 Redis Cluster 路由的键，脚本本身不访问该键
     */
    private static final String ROUTE_KEY = "open-loom:cluster:clock";
    /**
     * 取 Redis 服务端毫秒时间：TIME 返回 {秒, 微秒}
     */
    private static final String TIME_SCRIPT = """
            local t = redis.call('TIME')
            return tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
            """;
    private static final long SYNC_INTERVAL_MS = 5000L;
    private static final long STALE_AFTER_MS = 30000L;
    private static final long WARN_INTERVAL_MS = 30000L;

    @Inject
    private RedissonClient redissonClient;

    /**
     * 本地时间到 Redis 时间的偏移量（毫秒）
     */
    private volatile long offsetMs;
    /**
     * 最近一次同步成功的本地纳秒时刻；未成功过时为 0 且 synced=false
     */
    private volatile long lastSyncNano;
    private volatile boolean synced;
    private volatile long lastWarnNano;
    private volatile boolean running;
    private Thread worker;

    @Init
    public void start() {
        ClusterUtils.installClock(this::currentTimeMillis);
        running = true;
        worker = Thread.ofVirtual().name("openloom-cluster-clock").start(this::loop);
    }

    @Destroy
    public void stop() {
        running = false;
        var current = worker;
        if (current != null) {
            current.interrupt();
        }
        ClusterUtils.installClock(null);
    }

    /**
     * 当前统一时钟（毫秒）：同步结果未超时则返回本地时间加偏移，否则回退本地时间
     *
     * @return 毫秒时间戳
     */
    public long currentTimeMillis() {
        long local = System.currentTimeMillis();
        if (!synced || System.nanoTime() - lastSyncNano > STALE_AFTER_MS * 1_000_000L) {
            return local;
        }
        return local + offsetMs;
    }

    private void loop() {
        sync();
        while (running) {
            try {
                Thread.sleep(SYNC_INTERVAL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            if (!running) {
                return;
            }
            sync();
        }
    }

    /**
     * 读取 Redis 服务端时间并更新偏移；以请求前后本地时间中点估算网络往返
     */
    void sync() {
        long before = System.currentTimeMillis();
        try {
            Long serverMs = redissonClient.getScript(StringCodec.INSTANCE).eval(RScript.Mode.READ_ONLY, TIME_SCRIPT,
                    RScript.ReturnType.LONG, List.<Object>of(ROUTE_KEY));
            if (serverMs == null) {
                throw new IllegalStateException("Redis TIME 返回空");
            }
            long after = System.currentTimeMillis();
            offsetMs = serverMs - (before + (after - before) / 2);
            lastSyncNano = System.nanoTime();
            synced = true;
        } catch (RuntimeException e) {
            var nowNano = System.nanoTime();
            if (lastWarnNano == 0 || nowNano - lastWarnNano > WARN_INTERVAL_MS * 1_000_000L) {
                lastWarnNano = nowNano;
                log.warn("读取 Redis 时钟失败，心跳与存活判定暂时回退本地时钟：{}", e.getMessage());
            }
        }
    }
}

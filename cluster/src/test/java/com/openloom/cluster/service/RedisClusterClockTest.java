package com.openloom.cluster.service;

import com.openloom.cluster.ClusterTestSupport;
import org.junit.jupiter.api.Test;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;

import java.util.concurrent.atomic.AtomicReference;

import static com.openloom.cluster.ClusterTestSupport.defaultValue;
import static com.openloom.cluster.ClusterTestSupport.proxy;
import static com.openloom.cluster.ClusterTestSupport.setField;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 集群统一时钟行为级验证：Redis 时间偏移校准、同步失败回退本地时钟、同步结果过期回退本地时钟。
 */
class RedisClusterClockTest {

    private static RedisClusterClock clock(AtomicReference<RuntimeException> failure) {
        var client = proxy(RedissonClient.class, (p, m, a) -> switch (m.getName()) {
            case "getScript" -> proxy(RScript.class, (sp, sm, sa) -> {
                if (!"eval".equals(sm.getName())) {
                    return defaultValue(sm);
                }
                var err = failure.get();
                if (err != null) {
                    throw err;
                }
                var script = String.valueOf(sa[1]);
                //仅模拟取时钟脚本，其余脚本不参与本测试
                return script.contains("TIME") ? System.currentTimeMillis() + 45_000L : 0L;
            });
            default -> defaultValue(m);
        });
        var clock = ClusterTestSupport.allocate(RedisClusterClock.class);
        setField(clock, "redissonClient", client);
        return clock;
    }

    @Test
    void syncedClockUsesRedisOffset() {
        var clock = clock(new AtomicReference<>());
        clock.sync();
        var now = clock.currentTimeMillis();
        var local = System.currentTimeMillis();
        assertTrue(now >= local + 44_000L && now <= local + 47_000L, "应返回本地时间加 Redis 偏移");
    }

    @Test
    void failedSyncFallsBackToLocalClock() {
        var failure = new AtomicReference<RuntimeException>(new IllegalStateException("redis down"));
        var clock = clock(failure);
        clock.sync();
        var local = System.currentTimeMillis();
        var now = clock.currentTimeMillis();
        assertTrue(Math.abs(now - local) < 2_000L, "同步失败应回退本地时钟");
    }

    @Test
    void staleSyncFallsBackToLocalClock() {
        var clock = clock(new AtomicReference<>());
        setField(clock, "synced", true);
        setField(clock, "offsetMs", 60_000L);
        setField(clock, "lastSyncNano", System.nanoTime() - 31_000_000_000L);
        var local = System.currentTimeMillis();
        var now = clock.currentTimeMillis();
        assertTrue(Math.abs(now - local) < 2_000L, "同步结果过期应回退本地时钟");
    }

    @Test
    void freshSyncUsesOffset() {
        var clock = clock(new AtomicReference<>());
        setField(clock, "synced", true);
        setField(clock, "offsetMs", 60_000L);
        setField(clock, "lastSyncNano", System.nanoTime());
        var local = System.currentTimeMillis();
        var now = clock.currentTimeMillis();
        assertTrue(now >= local + 59_000L && now <= local + 62_000L, "同步有效期内应使用偏移校准后的时间");
    }
}

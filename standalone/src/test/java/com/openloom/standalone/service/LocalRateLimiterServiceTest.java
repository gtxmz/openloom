package com.openloom.standalone.service;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 本地令牌桶限流实现的语义测试。
 *
 * <p>令牌桶是登录限流的最后一道闸门，容量边界与并发原子性必须在不依赖Redis的情况下钉死：
 * 满桶恰好放行capacity个请求；并发争抢下不多放一个令牌；补充速率按时间流逝恢复；
 * 容量或速率小于等于0视为该维度不限流。</p>
 */
class LocalRateLimiterServiceTest {
    private final LocalRateLimiterService limiter = new LocalRateLimiterService();

    @Test
    void freshBucketAllowsExactlyCapacityThenRejects() {
        // 补充速率取极小值，排除测试期间补令牌的干扰
        var key = "sys_auth:rl:test:ip:1.2.3.4";
        for (int i = 0; i < 5; i++) {
            assertTrue(limiter.tryAcquire(key, 5, 0.0001), "第" + (i + 1) + "个请求应放行");
        }
        assertFalse(limiter.tryAcquire(key, 5, 0.0001), "桶已排空，第6个请求应被限流");
    }

    @Test
    void concurrentAcquireNeverExceedsCapacity() throws InterruptedException {
        var key = "sys_auth:rl:test:ip:concurrent";
        int threads = 50;
        int capacity = 10;
        var allowed = new AtomicInteger();
        var startGate = new CountDownLatch(1);
        var doneGate = new CountDownLatch(threads);
        var pool = Executors.newFixedThreadPool(threads);
        try {
            for (int i = 0; i < threads; i++) {
                pool.execute(() -> {
                    try {
                        startGate.await();
                        if (limiter.tryAcquire(key, capacity, 0.0001)) {
                            allowed.incrementAndGet();
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        doneGate.countDown();
                    }
                });
            }
            startGate.countDown();
            assertTrue(doneGate.await(10, TimeUnit.SECONDS), "并发争抢未在限时内完成");
        } finally {
            pool.shutdownNow();
        }
        assertEquals(capacity, allowed.get(), "50线程抢10令牌应恰好放行10个");
    }

    @Test
    void tokensRefillOverTime() throws InterruptedException {
        var key = "sys_auth:rl:test:ip:refill";
        assertTrue(limiter.tryAcquire(key, 1, 100));
        assertFalse(limiter.tryAcquire(key, 1, 100), "容量1的桶排空后应立即拒绝");
        // 每秒补100个，50ms足以补满容量1的桶
        TimeUnit.MILLISECONDS.sleep(60);
        assertTrue(limiter.tryAcquire(key, 1, 100), "按速率补充令牌后应重新放行");
    }

    @Test
    void nonPositiveParamsMeanUnlimited() {
        var key = "sys_auth:rl:test:ip:unlimited";
        for (int i = 0; i < 100; i++) {
            assertTrue(limiter.tryAcquire(key, 0, 1), "容量0表示不限流");
            assertTrue(limiter.tryAcquire(key, 5, 0), "速率0表示不限流");
        }
    }

    @Test
    void bucketsAreIsolatedByKey() {
        assertTrue(limiter.tryAcquire("sys_auth:rl:test:ip:a", 1, 0.0001));
        assertFalse(limiter.tryAcquire("sys_auth:rl:test:ip:a", 1, 0.0001));
        assertTrue(limiter.tryAcquire("sys_auth:rl:test:ip:b", 1, 0.0001), "不同key的桶互不影响");
    }
}

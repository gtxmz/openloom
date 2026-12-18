package com.openloom.standalone.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.openloom.core.service.security.IRateLimiterService;

import java.time.Duration;

/**
 * 基于本地内存的令牌桶限流实现（单机限流，未配置cache.redis时使用）
 * <p>
 * 桶状态存放在独立的Caffeine缓存中，利用asMap().compute对单key的原子性保证补充令牌与扣减的并发安全；
 * 闲置桶按过期策略自动回收，回收后重建为满桶（闲置期本就在补充令牌，语义一致）。
 */
public class LocalRateLimiterService implements IRateLimiterService {
    /**
     * 令牌桶状态：当前令牌数与上次补充时间
     */
    protected static class Bucket {
        protected double tokens;
        protected long lastRefillMs;
    }

    protected final Cache<String, Bucket> buckets = Caffeine.newBuilder()
            .maximumSize(100_000)
            .expireAfterAccess(Duration.ofHours(1))
            .build();

    /**
     * 尝试从指定令牌桶中取出1个令牌（单key原子操作）
     *
     * @param bucketKey       桶key
     * @param capacity        桶容量，小于等于0表示不限流
     * @param refillPerSecond 每秒补充的令牌数，小于等于0表示不限流
     * @return true表示放行，false表示被限流
     */
    @Override
    public boolean tryAcquire(String bucketKey, int capacity, double refillPerSecond) {
        if (capacity <= 0 || refillPerSecond <= 0) {
            return true;
        }
        var allowed = new boolean[1];
        buckets.asMap().compute(bucketKey, (key, bucket) -> {
            var now = System.currentTimeMillis();
            if (bucket == null) {
                bucket = new Bucket();
                bucket.tokens = capacity;
            }
            var delta = Math.max(0, now - bucket.lastRefillMs) / 1000.0;
            bucket.tokens = Math.min(capacity, bucket.tokens + delta * refillPerSecond);
            bucket.lastRefillMs = now;
            allowed[0] = bucket.tokens >= 1;
            if (allowed[0]) {
                bucket.tokens -= 1;
            }
            return bucket;
        });
        return allowed[0];
    }
}

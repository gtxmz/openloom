package com.openloom.core.service.security;


/**
 * 令牌桶限流器接口（桶原语，不含场景/配置逻辑，场景编排见RateLimitService）
 * <p>
 * 实现类随装配模块下沉：单机本地缓存模式为单机限流，配置cache.redis或集群模式下为全局限流。
 */
public interface IRateLimiterService {
    /**
     * 令牌桶Lua脚本（Redis/Redisson实现共用，保证多节点下的原子性）：
     * KEYS[1]=桶key（hash结构，字段tokens/ts）；ARGV[1]=容量，ARGV[2]=每秒补充速率，ARGV[3]=当前毫秒时间戳；
     * 返回1表示取到令牌，0表示被限流。桶的过期时间设为补满所需时长，闲置桶自动回收。
     */
    String RATE_LIMIT_LUA = """
            local key = KEYS[1]
            local capacity = tonumber(ARGV[1])
            local rate = tonumber(ARGV[2])
            local now = tonumber(ARGV[3])
            local data = redis.call('HMGET', key, 'tokens', 'ts')
            local tokens = tonumber(data[1])
            local ts = tonumber(data[2])
            if tokens == nil then
                tokens = capacity
                ts = now
            end
            local delta = math.max(0, now - ts) / 1000.0
            tokens = math.min(capacity, tokens + delta * rate)
            local allowed = 0
            if tokens >= 1 then
                tokens = tokens - 1
                allowed = 1
            end
            redis.call('HSET', key, 'tokens', tokens, 'ts', now)
            redis.call('PEXPIRE', key, math.ceil(capacity / rate * 1000) + 1000)
            return allowed
            """;

    /**
     * 尝试从指定令牌桶中取出1个令牌
     *
     * @param bucketKey      桶key（调用方已完成租户前缀等归一化，实现类直接按原key操作）
     * @param capacity       桶容量（峰值可通过的请求数），小于等于0表示不限流
     * @param refillPerSecond 每秒补充的令牌数，小于等于0表示不限流
     * @return true表示放行，false表示被限流
     */
    boolean tryAcquire(String bucketKey, int capacity, double refillPerSecond);
}

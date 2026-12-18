package com.openloom.cluster.service;

import com.openloom.core.service.security.IRateLimiterService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;

import java.util.List;

/**
 * 集群模式下基于Redisson执行Lua脚本的令牌桶限流实现（全局限流）
 * <p>
 * 与单机Redis实现共用IRateLimiterService.RATE_LIMIT_LUA脚本，保证多节点并发下的原子性；
 * Redis异常时放行（fail-open），避免缓存故障阻断登录等关键链路。
 */
@XSlf4j
@Component
public class RedissonRateLimiterService implements IRateLimiterService {
    @Inject
    private RedissonClient client;

    /**
     * 尝试从指定令牌桶中取出1个令牌（Lua脚本原子执行）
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
        try {
            Long result = client.getScript(StringCodec.INSTANCE).eval(RScript.Mode.READ_WRITE, RATE_LIMIT_LUA,
                    RScript.ReturnType.LONG, List.of(bucketKey),
                    String.valueOf(capacity), String.valueOf(refillPerSecond), String.valueOf(System.currentTimeMillis()));
            return result != null && result == 1L;
        } catch (Throwable e) {
            log.error("==> 执行限流Lua脚本出错，本次放行", e);
            return true;
        }
    }
}

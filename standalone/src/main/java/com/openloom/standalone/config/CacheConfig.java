package com.openloom.standalone.config;

import com.openloom.common.utils.StringUtils;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.security.IRateLimiterService;
import com.openloom.standalone.service.LocalMemoryCacheService;
import com.openloom.standalone.service.LocalRateLimiterService;
import com.openloom.standalone.service.RedisRateLimiterService;
import com.openloom.standalone.service.RedisService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.redisx.RedisClient;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Bean;
import org.noear.solon.annotation.Configuration;

@XSlf4j
@Configuration
public class CacheConfig {
    /**
     * 缓存与限流器共用的Redis客户端（未配置cache.redis时为null，表示走本地内存实现）
     */
    private RedisClient sharedClient;
    private boolean clientResolved;

    @Bean
    public ICacheService redisClient() {
        var client = resolveClient();
        if (client == null) {
            log.info("未配置cache.redis，将使用本地内存缓存");
            return new LocalMemoryCacheService();
        } else {
            log.info("使用redis作为缓存");
            return new RedisService(client);
        }
    }

    @Bean
    public IRateLimiterService rateLimiterService() {
        var client = resolveClient();
        if (client == null) {
            return new LocalRateLimiterService();
        } else {
            return new RedisRateLimiterService(client);
        }
    }

    /**
     * 惰性创建并复用Redis客户端（配置了cache.redis.server才创建），保证缓存与限流器共用同一连接池
     *
     * @return Redis客户端，未配置cache.redis时返回null
     */
    private synchronized RedisClient resolveClient() {
        if (!clientResolved) {
            var prop = Solon.cfg().getProp("cache.redis");
            sharedClient = (prop == null || StringUtils.isEmpty(prop.getProperty("server"))) ? null : new RedisClient(prop);
            clientResolved = true;
        }
        return sharedClient;
    }
}

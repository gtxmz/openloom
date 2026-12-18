package com.openloom.core.service.impl.cache;

import cloud.tianai.captcha.cache.CacheStore;
import cloud.tianai.captcha.common.AnyMap;
import com.openloom.common.constant.Constants;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.service.cache.ICacheService;
import org.jspecify.annotations.NonNull;

import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 将 tianai-captcha 的 {@link CacheStore} 桥接到项目的 {@link ICacheService} 缓存抽象，
 * 使验证码的答案/状态在本地(Caffeine)与Redis两种实现下都能正确存取；
 * Redis模式下验证码状态可跨节点共享（A节点生成、B节点校验）。
 * <p>
 * 所有key统一加 {@link Constants#CAPTCHA_TAC_PRE_SYMBOLS} 前缀（sys_开头，避免被拼接租户id，
 * 因为验证码校验发生在登录前、无租户上下文）。
 */
public class OpenloomCacheStore implements CacheStore {
    private final ICacheService cacheService;

    /**
     * @param cacheService 项目缓存服务
     */
    public OpenloomCacheStore(@NonNull ICacheService cacheService) {
        this.cacheService = cacheService;
    }

    private String wrap(String key) {
        return Constants.CAPTCHA_TAC_PRE_SYMBOLS + key;
    }

    /**
     * 读取验证码缓存数据
     *
     * @param key 键
     * @return 缓存的数据，不存在时返回null
     */
    @Override
    public AnyMap getCache(String key) {
        var json = cacheService.getString(wrap(key));
        return toAnyMap(json);
    }

    /**
     * 读取并删除验证码缓存数据（一次性消费）
     *
     * @param key 键
     * @return 缓存的数据，不存在时返回null
     */
    @Override
    public AnyMap getAndRemoveCache(String key) {
        var json = cacheService.getAndRemove(wrap(key));
        return toAnyMap(json);
    }

    /**
     * 写入验证码缓存数据
     *
     * @param key     键
     * @param data    数据
     * @param timeout 过期时间值
     * @param unit    过期时间单位
     * @return 是否写入成功
     */
    @Override
    public boolean setCache(String key, AnyMap data, Long timeout, TimeUnit unit) {
        var json = JsonUtils.serialize(data);
        if (timeout != null && timeout > 0 && unit != null) {
            cacheService.store(wrap(key), json, timeout, unit);
        } else {
            cacheService.store(wrap(key), json);
        }
        return true;
    }

    /**
     * 计数自增（走 ICacheService 的原子 increment：Redis 服务端 INCR，本地按 key 分段锁），
     * 避免「读-加-写」在集群并发下丢计数
     *
     * @param key     键
     * @param by      自增步长
     * @param timeout 过期时间值
     * @param unit    过期时间单位
     * @return 自增后的值
     */
    @Override
    public Long incr(String key, long by, Long timeout, TimeUnit unit) {
        var wrapped = wrap(key);
        int seconds = timeout == null || timeout <= 0 || unit == null
                ? 0 : (int) Math.max(1, unit.toSeconds(timeout));
        return (long) cacheService.increment(wrapped, (int) by, seconds);
    }

    /**
     * 读取长整型计数值
     *
     * @param key 键
     * @return 计数值，不存在时返回null
     */
    @Override
    public Long getLong(String key) {
        var cur = cacheService.getString(wrap(key));
        return StringUtils.isEmpty(cur) ? null : Long.parseLong(cur);
    }

    /**
     * 释放资源（1.5.5 起 CacheStore 继承 AutoCloseable 要求实现）。
     * <p>
     * 验证码缓存的写入与过期由项目 {@link ICacheService} 统一管理，本桥接类无自有资源需释放，空实现即可。
     */
    @Override
    public void close() {
    }

    @SuppressWarnings("unchecked")
    private AnyMap toAnyMap(String json) {
        if (StringUtils.isEmpty(json)) {
            return null;
        }
        var map = JsonUtils.deserialize(json, Map.class);
        return map == null ? null : new AnyMap((Map<String, Object>) map);
    }
}

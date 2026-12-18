package com.openloom.core.cache;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.exception.LockException;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.impl.lock.LocalLockSupport;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;
import org.noear.solon.core.util.SupplierEx;

import java.lang.reflect.Type;
import java.util.concurrent.TimeUnit;

/**
 * 缓存注解执行器，被 {@code @Cache}、{@code @CacheRemove}、{@code @CachePut} 的拦截器调用。
 * <p>
 * 执行器不依赖拦截上下文，缓存键与标签由调用方求值后传入，便于在无容器环境下单测。
 * <p>
 * 异常兜底约定：缓存读失败降级为未命中并直接执行业务方法；缓存回填、标签登记与失效/更新失败只记错误日志，
 * 不得让已提交的业务调用报错（失效失败只影响新鲜度，避免用户因报错重试造成重复写入）；
 * 回填锁等待超时或被中断同样降级为直接执行业务方法，不上抛异常（慢方法不得让同键并发请求直接500）。
 */
@XSlf4j
public final class OpenloomCacheExecutor {
    /**
     * 注解未指定缓存时间时使用的默认秒数
     */
    public static final int DEFAULT_SECONDS = 3600;

    /**
     * 回填锁等待超时的默认秒数
     */
    private static final long DEFAULT_LOCK_WAIT_SECONDS = 30L;

    private OpenloomCacheExecutor() {
    }

    /**
     * 读取缓存，未命中时执行方法并回填缓存与标签
     *
     * @param cacheService 缓存服务
     * @param key          已求值的业务缓存键
     * @param type         方法返回值的泛型类型
     * @param seconds      缓存秒数，小于或等于 0 时使用默认秒数
     * @param tags         已求值的缓存标签，多个以逗号分隔，可为空
     * @param supplier     真实业务执行者
     * @return 缓存值或方法返回值
     * @throws Throwable 业务执行异常（锁等待超时/中断不会上抛，按降级直算处理）
     */
    public static Object cache(ICacheService cacheService, String key, Type type, int seconds, String tags,
                               SupplierEx<Object> supplier) throws Throwable {
        int ttl = normalizeSeconds(seconds);

        Object result;
        try {
            result = cacheService.get(key, type);
        } catch (Throwable e) {
            log.error("==> 缓存读取失败,降级执行业务方法,key={}", key, e);
            return supplier.get();
        }
        if (result != null) {
            return result;
        }

        //回填锁只避免同键重复执行：单机模式为JVM锁，集群模式由分布式锁自动接管跨节点互斥；
        //传入未拼租户前缀的原始业务key，由锁实现统一拼租户前缀，避免缓存最终键再被拼一次导致双前缀
        //拿不到锁（等待超时/中断/锁实现异常）一律降级直算，不上抛异常
        long lockStart = System.currentTimeMillis();
        Object[] filled = new Object[1];
        Throwable[] failure = new Throwable[1];
        try {
            LocalLockSupport.tryLock(key, cacheLockWaitSeconds(), TimeUnit.SECONDS, () -> {
                //业务异常先暂存，待锁释放后再原样上抛，避免锁工具包装异常类型
                try {
                    filled[0] = loadAndFill(cacheService, key, type, ttl, tags, supplier);
                } catch (Throwable e) {
                    failure[0] = e;
                }
            });
        } catch (LockException e) {
            log.warn("==> 缓存回填锁未获取,降级直接执行业务方法,key={},耗时{}ms",
                    key, System.currentTimeMillis() - lockStart);
            return supplier.get();
        } catch (Throwable e) {
            log.error("==> 缓存回填锁获取异常,降级直接执行业务方法,key={}", key, e);
            return supplier.get();
        }
        if (failure[0] != null) {
            throw failure[0];
        }
        return filled[0];
    }

    /**
     * 持锁后的双检与回填：二次读缓存（可能已被先拿到锁的线程回填），仍未命中才执行业务方法
     *
     * @param cacheService 缓存服务
     * @param key          已求值的业务缓存键
     * @param type         方法返回值的泛型类型
     * @param ttl          缓存秒数
     * @param tags         已求值的缓存标签，多个以逗号分隔，可为空
     * @param supplier     真实业务执行者
     * @return 缓存值或方法返回值
     * @throws Throwable 业务执行异常
     */
    private static Object loadAndFill(ICacheService cacheService, String key, Type type, int ttl, String tags,
                                      SupplierEx<Object> supplier) throws Throwable {
        String typeName = type == null ? null : type.getTypeName();
        Object result;
        try {
            result = cacheService.get(key, type);
        } catch (Throwable e) {
            log.error("==> 缓存读取失败,降级执行业务方法,key={}", key, e);
            return supplier.get();
        }
        if (result != null) {
            return result;
        }
        result = supplier.get();
        if (result != null) {
            storeQuietly(cacheService, key, result, ttl);
            if (StringUtils.isNotEmpty(tags)) {
                try {
                    for (String tag : tags.split(",")) {
                        OpenloomCacheTags.add(cacheService, tag.trim(), key, ttl, typeName);
                    }
                } catch (Throwable e) {
                    log.error("==> 缓存标签登记失败,已忽略,key={},tags={}", key, tags, e);
                }
            }
        }
        return result;
    }

    /**
     * 读取回填锁等待超时秒数（未配置或配置非正数时取默认30秒）
     *
     * @return 等待超时秒数
     */
    private static long cacheLockWaitSeconds() {
        try {
            int value = Solon.cfg().getInt(ConfigKey.CACHE_LOCK_WAIT_SECONDS, (int) DEFAULT_LOCK_WAIT_SECONDS);
            return value > 0 ? value : DEFAULT_LOCK_WAIT_SECONDS;
        } catch (Throwable _) {
            //非容器环境（如纯单测）读不到配置时使用默认值
            return DEFAULT_LOCK_WAIT_SECONDS;
        }
    }

    /**
     * 方法执行成功后按缓存键与缓存标签清理缓存，方法抛异常时由调用方保证不进入本方法。
     * 失效失败只记错误日志，不上抛。
     *
     * @param cacheService 缓存服务
     * @param keys         已求值的缓存键，多个以逗号分隔，可为空
     * @param tags         已求值的缓存标签，多个以逗号分隔，可为空
     */
    public static void remove(ICacheService cacheService, String keys, String tags) {
        try {
            if (StringUtils.isNotEmpty(keys)) {
                for (String key : keys.split(",")) {
                    if (StringUtils.isNotEmpty(key)) {
                        cacheService.remove(key);
                    }
                }
            }
            if (StringUtils.isNotEmpty(tags)) {
                for (String tag : tags.split(",")) {
                    OpenloomCacheTags.remove(cacheService, tag.trim());
                }
            }
        } catch (Throwable e) {
            log.error("==> 缓存失效执行失败,已忽略,keys={},tags={}", keys, tags, e);
        }
    }

    /**
     * 用返回值更新缓存，按标签只更新已存在的同类型缓存。
     * 值为 null 时按键路径不写入（消除 Redis 静默不写与本地写空串的实现分裂）、按标签路径删除已登记键；
     * 更新失败只记错误日志，不上抛。
     *
     * @param cacheService 缓存服务
     * @param key          已求值的业务缓存键，可为空
     * @param type         方法返回值的泛型类型，用于按标签更新时与登记类型严格比对，可为空
     * @param seconds      缓存秒数，小于或等于 0 时使用默认秒数
     * @param tags         已求值的缓存标签，多个以逗号分隔，可为空
     * @param value        方法返回值
     */
    public static void put(ICacheService cacheService, String key, Type type, int seconds, String tags, Object value) {
        try {
            int ttl = normalizeSeconds(seconds);
            if (value != null && StringUtils.isNotEmpty(key)) {
                cacheService.store(key, value, ttl);
            }
            if (StringUtils.isNotEmpty(tags)) {
                for (String tag : tags.split(",")) {
                    OpenloomCacheTags.update(cacheService, tag.trim(), value, ttl, type);
                }
            }
        } catch (Throwable e) {
            log.error("==> 缓存更新执行失败,已忽略,key={},tags={}", key, tags, e);
        }
    }

    /**
     * 回填缓存，失败时只记错误日志
     *
     * @param cacheService 缓存服务
     * @param key          已求值的业务缓存键
     * @param result       方法返回值（非 null）
     * @param ttl          缓存秒数
     */
    private static void storeQuietly(ICacheService cacheService, String key, Object result, int ttl) {
        try {
            cacheService.store(key, result, ttl);
        } catch (Throwable e) {
            log.error("==> 缓存回填失败,已忽略,key={}", key, e);
        }
    }

    /**
     * 归一化缓存秒数
     *
     * @param seconds 注解声明的秒数
     * @return 大于 0 的缓存秒数
     */
    private static int normalizeSeconds(int seconds) {
        return seconds > 0 ? seconds : DEFAULT_SECONDS;
    }
}

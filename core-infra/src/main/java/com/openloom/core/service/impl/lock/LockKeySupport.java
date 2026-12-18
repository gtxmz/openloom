package com.openloom.core.service.impl.lock;

import com.openloom.core.service.impl.auth.AuthSupport;

/**
 * 锁键规整工具：统一租户前缀与锁命名空间规则，供 @Lock（分布式锁）与 @DbLock（数据库行锁）共用
 */
public final class LockKeySupport {
    /**
     * 数据库行锁命名空间前缀：与 @Lock 使用的 sys_lock:/lock: 命名空间隔离，避免两类锁键混用
     */
    public static final String DB_LOCK_PREFIX = "db_lock:";

    private LockKeySupport() {
    }

    /**
     * 租户隔离后的锁键：sys_ 前缀键保持全局；其余键拼租户前缀，无租户上下文（事件线程/定时任务等）兜底 sys；
     * 所有锁键统一落入 sys_lock:/lock: 命名空间，避免与缓存键等数据键同名（Redisson 锁为 hash 类型，与字符串缓存键同键会触发 WRONGTYPE）
     *
     * @param key 原始锁键
     * @return 租户隔离并带命名空间的锁键
     */
    public static String tenantScopedKey(String key) {
        if (key.startsWith("sys_")) {
            return lockNamespaceKey(key);
        }
        //无租户上下文（事件线程、缓存回填、定时任务等）时补sys:前缀，与本地锁前缀规则一致，避免拼出null:命名空间
        String tenantPrefix = AuthSupport.getCompId() == null ? "sys" : String.valueOf(AuthSupport.getCompId());
        return tenantPrefix + ":" + lockNamespaceKey(key);
    }

    /**
     * 数据库行锁最终锁键：在租户规则前追加 db_lock: 命名空间
     *
     * @param key 原始锁键
     * @return 最终写入锁表的锁键
     */
    public static String dbLockKey(String key) {
        if (key.startsWith("sys_")) {
            return lockNamespaceKey(DB_LOCK_PREFIX + key);
        }
        return tenantScopedKey(DB_LOCK_PREFIX + key);
    }

    /**
     * 未带锁命名空间的键（如缓存回填传入的缓存键）统一补 sys_lock: 前缀
     */
    private static String lockNamespaceKey(String key) {
        return key.startsWith("sys_lock:") || key.startsWith("lock:") ? key : "sys_lock:" + key;
    }
}

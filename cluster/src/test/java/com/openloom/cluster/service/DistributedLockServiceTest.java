package com.openloom.cluster.service;

import com.openloom.core.service.impl.auth.AuthSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 分布式锁租户隔离键判定钉子（M7）：sys_ 前缀键保持全局；其余键拼租户前缀；
 * 无租户上下文（事件线程、定时任务等）兜底 sys: 而不是拼出 null:。
 */
class DistributedLockServiceTest {

    @AfterEach
    void clearTenantContext() {
        AuthSupport.clear();
    }

    @Test
    void sysPrefixedKeyStaysGlobal() {
        assertEquals("sys_lock:biz_data:edit:9", DistributedLockService.tenantScopedKey("sys_lock:biz_data:edit:9"));
        setCompanyId(100L);
        assertEquals("sys_lock:biz_data:edit:9", DistributedLockService.tenantScopedKey("sys_lock:biz_data:edit:9"));
    }

    @Test
    void tenantKeyGetsTenantPrefix() throws Exception {
        setCompanyId(100L);
        assertEquals("100:lock:api_config:edit", DistributedLockService.tenantScopedKey("lock:api_config:edit"));
    }

    @Test
    void nullTenantFallsBackToSysPrefixInsteadOfNull() {
        var key = DistributedLockService.tenantScopedKey("lock:api_config:edit");
        assertEquals("sys:lock:api_config:edit", key);
    }

    @Test
    void cacheKeyLockIsNamespaceIsolatedFromCacheKey() {
        assertEquals("sys_lock:sys_cache:company:default",
                DistributedLockService.tenantScopedKey("sys_cache:company:default"));
        setCompanyId(100L);
        assertEquals("sys_lock:sys_cache:company:default",
                DistributedLockService.tenantScopedKey("sys_cache:company:default"));
        assertEquals("100:sys_lock:my_lock", DistributedLockService.tenantScopedKey("my_lock"));
    }

    @SuppressWarnings("unchecked")
    private static void setCompanyId(Long compId) {
        try {
            Field field = AuthSupport.class.getDeclaredField("companyId");
            field.setAccessible(true);
            var local = (ThreadLocal<Long>) field.get(null);
            local.set(compId);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("设置租户上下文失败", e);
        }
    }
}

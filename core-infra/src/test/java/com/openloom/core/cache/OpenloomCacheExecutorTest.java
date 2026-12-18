package com.openloom.core.cache;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 缓存执行器测试：异常兜底、标签登记格式、null 值语义。
 */
class OpenloomCacheExecutorTest {
    private final FakeCacheService cacheService = new FakeCacheService();

    private static final String TAG = "CACHE:TEST:EXEC";

    @Test
    void hitDoesNotInvokeSupplier() throws Throwable {
        cacheService.store("sys_cache:test:hit", "cached", 3600);
        AtomicInteger calls = new AtomicInteger();
        Object result = OpenloomCacheExecutor.cache(cacheService, "sys_cache:test:hit", String.class, 3600, "",
                () -> {
                    calls.incrementAndGet();
                    return "fresh";
                });
        assertEquals("cached", result);
        assertEquals(0, calls.get(), "命中缓存时不应执行业务方法");
    }

    @Test
    void readFailureFallsBackWithoutBackfill() throws Throwable {
        cacheService.failGet = true;
        Object result = OpenloomCacheExecutor.cache(cacheService, "sys_cache:test:read_fail", String.class, 3600, "",
                () -> "value");
        assertEquals("value", result, "读失败应降级执行业务方法");
        assertEquals(0, cacheService.storeCount.get(), "读失败降级不应回填缓存");
    }

    @Test
    void storeFailureDoesNotBreakResult() throws Throwable {
        cacheService.failStore = true;
        Object result = OpenloomCacheExecutor.cache(cacheService, "sys_cache:test:store_fail", String.class, 3600, TAG,
                () -> "value");
        assertEquals("value", result, "回填或标签登记失败不应影响方法返回值");
    }

    @Test
    void cachedValueIsRegisteredWithType() throws Throwable {
        OpenloomCacheExecutor.cache(cacheService, "sys_cache:test:tagged", String.class, 3600, TAG, () -> "v");

        assertTrue(cacheService.setMembers("@" + TAG)
                        .contains("sys_cache:test:tagged::java.lang.String"),
                "标签守护应登记类型名");

        OpenloomCacheTags.remove(cacheService, TAG);
        assertNull(cacheService.getString("sys_cache:test:tagged"), "缓存写入后应按标签登记并可被清理");
    }

    @Test
    void putNullSkipsKeyWriteAndDeletesTaggedKey() throws Throwable {
        OpenloomCacheExecutor.cache(cacheService, "sys_cache:test:put_tagged", String.class, 3600, TAG, () -> "v");

        OpenloomCacheExecutor.put(cacheService, "sys_cache:test:put_new", String.class, 3600, "", null);
        assertNull(cacheService.getString("sys_cache:test:put_new"), "null 值不应按键写入");

        OpenloomCacheExecutor.put(cacheService, "sys_cache:test:put_other", String.class, 3600, TAG, null);
        assertNull(cacheService.getString("sys_cache:test:put_tagged"), "null 值应按标签删除已登记键");
    }

    @Test
    void removeAndPutSwallowExceptions() {
        cacheService.failRemove = true;
        cacheService.failStore = true;
        assertDoesNotThrow(() -> OpenloomCacheExecutor.remove(cacheService, "sys_cache:test:any", TAG));
        assertDoesNotThrow(() -> OpenloomCacheExecutor.put(cacheService, "sys_cache:test:any", String.class, 3600, TAG,
                "v"));
    }
}

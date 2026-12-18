package com.openloom.standalone.cache;

import com.openloom.core.cache.OpenloomCacheExecutor;
import com.openloom.core.cache.OpenloomCacheTags;
import com.openloom.standalone.service.LocalMemoryCacheService;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 缓存执行器测试，覆盖命中、空值、默认秒数、按键与按标签失效。
 */
class OpenloomCacheExecutorTest {
    private final LocalMemoryCacheService cacheService = new LocalMemoryCacheService();
    private static final String TAG = "SYS_CACHE:TEST:TAG";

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
    void nullResultIsNotCached() throws Throwable {
        AtomicInteger calls = new AtomicInteger();
        for (int i = 0; i < 2; i++) {
            OpenloomCacheExecutor.cache(cacheService, "sys_cache:test:null", String.class, 3600, "",
                    () -> {
                        calls.incrementAndGet();
                        return null;
                    });
        }
        assertEquals(2, calls.get(), "空结果不应缓存");
        assertNull(cacheService.getString("sys_cache:test:null"));
    }

    @Test
    void zeroSecondsUsesDefaultAndCaches() throws Throwable {
        Object result = OpenloomCacheExecutor.cache(cacheService, "sys_cache:test:default", String.class, 0, "",
                () -> "v");
        assertEquals("v", result);
        assertNotNull(cacheService.getString("sys_cache:test:default"), "seconds=0 应按默认时间缓存");
    }

    @Test
    void removeByKeysAndTagsClearsBoth() throws Throwable {
        cacheService.store("sys_cache:test:key", "v1", 3600);
        cacheService.store("sys_cache:test:tagged", "v2", 3600);
        OpenloomCacheTags.add(cacheService, TAG, "sys_cache:test:tagged", 3600, "java.lang.String");

        OpenloomCacheExecutor.remove(cacheService, "sys_cache:test:key", TAG);

        assertNull(cacheService.getString("sys_cache:test:key"), "按key应被删除");
        assertNull(cacheService.getString("sys_cache:test:tagged"), "按tag应被删除");
    }

    @Test
    void cachedValueIsRegisteredUnderTag() throws Throwable {
        OpenloomCacheExecutor.cache(cacheService, "sys_cache:test:tagged2", String.class, 1, TAG, () -> "v1");

        OpenloomCacheTags.remove(cacheService, TAG);

        assertNull(cacheService.getString("sys_cache:test:tagged2"), "缓存写入后应按标签登记并可被清理");
    }
}

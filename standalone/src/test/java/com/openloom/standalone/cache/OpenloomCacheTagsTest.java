package com.openloom.standalone.cache;

import com.openloom.core.cache.OpenloomCacheTags;
import com.openloom.standalone.service.LocalMemoryCacheService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 缓存标签登记表测试，使用本地内存缓存实现，不依赖 Redis 与容器上下文。
 *
 * <p>标签与值键均采用豁免公司前缀的形态（@SYS_ / sys_），避免依赖 AuthSupport。</p>
 */
class OpenloomCacheTagsTest {
    private final LocalMemoryCacheService cacheService = new LocalMemoryCacheService();
    private static final String TAG = "SYS_CACHE:TEST:TAG";

    @Test
    void addThenRemoveClearsValuesAndSet() {
        cacheService.store("sys_cache:test:v1", "a", 3600);
        cacheService.store("sys_cache:test:v2", "b", 3600);
        OpenloomCacheTags.add(cacheService, TAG, "sys_cache:test:v1", 3600, "java.lang.String");
        OpenloomCacheTags.add(cacheService, TAG, "sys_cache:test:v2", 3600, "java.lang.String");

        OpenloomCacheTags.remove(cacheService, TAG);

        assertNull(cacheService.getString("sys_cache:test:v1"), "标签下值键应被删除");
        assertNull(cacheService.getString("sys_cache:test:v2"), "标签下值键应被删除");
        assertTrue(cacheService.setMembers(setKey()).isEmpty(), "集合应被删除");
    }

    @Test
    void duplicateAddDoesNotGrowSet() {
        String key = "sys_cache:test:dup";
        cacheService.store(key, "v", 3600);
        OpenloomCacheTags.add(cacheService, TAG, key, 3600, "java.lang.String");
        OpenloomCacheTags.add(cacheService, TAG, key, 3600, "java.lang.String");

        List<String> members = cacheService.setMembers(setKey());
        assertEquals(1, members.size(), "同键重复登记不应增长");
        assertEquals("sys_cache:test:dup::java.lang.String", members.getFirst(), "成员格式应为 业务键::类型名");
    }

    @Test
    void setSurvivesValueExpiryAndRemoveStillWorks() throws InterruptedException {
        cacheService.store("sys_cache:test:short", "v", 1);
        OpenloomCacheTags.add(cacheService, TAG, "sys_cache:test:short", 1, "java.lang.String");

        TimeUnit.MILLISECONDS.sleep(1200);
        assertNull(cacheService.getString("sys_cache:test:short"), "值键应按TTL过期");
        assertFalse(cacheService.setMembers(setKey()).isEmpty(), "集合TTL应长于值键，仍然存在");

        OpenloomCacheTags.remove(cacheService, TAG);
        assertTrue(cacheService.setMembers(setKey()).isEmpty(), "集合应被删除");
    }

    @Test
    void removeWithoutSetDoesNotThrow() {
        OpenloomCacheTags.remove(cacheService, "SYS_CACHE:TEST:NO_SET");
        assertTrue(cacheService.setMembers("@SYS_CACHE:TEST:NO_SET").isEmpty());
    }

    @Test
    void concurrentAddDoesNotLoseKeys() throws InterruptedException {
        int count = 20;
        ExecutorService executor = Executors.newFixedThreadPool(count);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(count);
        for (int i = 0; i < count; i++) {
            String key = "sys_cache:test:concurrent:" + i;
            cacheService.store(key, "v" + i, 3600);
            executor.submit(() -> {
                try {
                    start.await();
                    OpenloomCacheTags.add(cacheService, TAG, key, 3600, "java.lang.String");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        assertTrue(done.await(10, TimeUnit.SECONDS), "并发登记应在超时前完成");
        executor.shutdownNow();

        assertEquals(count, cacheService.setMembers(setKey()).size(), "并发登记不应丢失业务键");

        OpenloomCacheTags.remove(cacheService, TAG);
        for (int i = 0; i < count; i++) {
            assertNull(cacheService.getString("sys_cache:test:concurrent:" + i), "并发登记的值键应全部失效");
        }
    }

    @Test
    void tagMemberIsReadableAfterAdd() {
        cacheService.store("sys_cache:test:readable", "v", 3600);
        OpenloomCacheTags.add(cacheService, TAG, "sys_cache:test:readable", 3600, "java.lang.String");
        assertTrue(cacheService.setMembers(setKey()).contains("sys_cache:test:readable::java.lang.String"));
    }

    private String setKey() {
        return "@" + TAG;
    }
}

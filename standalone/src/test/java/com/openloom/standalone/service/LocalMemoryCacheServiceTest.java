package com.openloom.standalone.service;

import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 本地内存缓存实现的语义测试。
 *
 * <p>正数 TTL 按秒过期；负数 TTL 表示永久保留。</p>
 *
 * <p>不依赖Redis与容器上下文：采用豁免公司前缀的 sys_ 形态键。</p>
 */
class LocalMemoryCacheServiceTest {
    private final LocalMemoryCacheService cacheService = new LocalMemoryCacheService();

    @Test
    void normalKeyExpiresByTtl() throws InterruptedException {
        cacheService.store("sys_cache:test:expire:1", "v1", 1);
        assertEquals("v1", cacheService.getString("sys_cache:test:expire:1"), "写入后应立即可读");
        TimeUnit.MILLISECONDS.sleep(1200);
        assertNull(cacheService.getString("sys_cache:test:expire:1"), "普通键应按TTL过期");
    }

    @Test
    void negativeTtlKeyNeverExpires() throws InterruptedException {
        var key = "sys_cache:test:permanent:1";
        cacheService.store(key, "v1", -1);
        TimeUnit.MILLISECONDS.sleep(1200);
        assertNotNull(cacheService.getString(key), "负数TTL应永久保留");
    }

    @Test
    void permanentStoreStillReadable() throws InterruptedException {
        var key = "sys_cache:test:permanent:2";
        cacheService.store(key, "v1");
        TimeUnit.MILLISECONDS.sleep(300);
        assertNotNull(cacheService.getString(key), "永久重载存储的键应可读");
    }

    @Test
    void removeByWildcardDeletesMatchedKeys() {
        cacheService.store("sys_cache:test:wild:a", "1", 3600);
        cacheService.store("sys_cache:test:wild:b", "2", 3600);
        cacheService.store("sys_cache:test:keep:c", "3", 3600);

        cacheService.removeKeys("sys_cache:test:wild:*");

        assertNull(cacheService.getString("sys_cache:test:wild:a"), "通配符删除应移除匹配键");
        assertNull(cacheService.getString("sys_cache:test:wild:b"), "通配符删除应移除匹配键");
        assertNotNull(cacheService.getString("sys_cache:test:keep:c"), "通配符删除不应影响未匹配键");
    }
}

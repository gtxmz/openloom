package com.openloom.core.service.cache;

import com.openloom.core.domain.cache.CacheValue;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Type;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 缓存接口批量读取默认实现测试：顺序与入参一致、缺失键返回 null。
 */
class ICacheServiceTest {

    /**
     * 仅实现 getString 的最小缓存桩
     */
    private static final class MapCacheService implements ICacheService {
        private final Map<String, String> values = new HashMap<>();

        @Override
        public void store(String key, Object obj, int seconds) {
            values.put(key, String.valueOf(obj));
        }

        @Override
        public void remove(String key) {
            values.remove(key);
        }

        @Override
        public <T> T get(String key, Type type) {
            return null;
        }

        @Override
        public void delay(String key, int expiration) {
        }

        @Override
        public void store(String key, Object obj, long time, TimeUnit unit) {
            store(key, obj, 0);
        }

        @Override
        public void store(String key, Object obj) {
            store(key, obj, 0);
        }

        @Override
        public void update(String key, Object obj) {
            store(key, obj, 0);
        }

        @Override
        public void removeKeys(Collection<String> keys) {
            keys.forEach(values::remove);
        }

        @Override
        public void removeKeys(String pattern) {
        }

        @Override
        public boolean exists(String key) {
            return values.containsKey(key);
        }

        @Override
        public String getString(String key) {
            return values.get(key);
        }

        @Override
        public List<CacheValue<String>> getList(String pattern) {
            return List.of();
        }

        @Override
        public <T> List<CacheValue<T>> getList(String pattern, Class<T> clz) {
            return List.of();
        }
    }

    @Test
    void getStringsKeepsOrderAndNullForMissingKeys() {
        var cache = new MapCacheService();
        cache.store("a", "1");
        cache.store("c", "3");
        var values = cache.getStrings(List.of("a", "b", "c"));
        assertEquals(Arrays.asList("1", null, "3"), values);
    }

    @Test
    void getStringsEmptyKeysReturnsEmptyList() {
        var cache = new MapCacheService();
        assertTrue(cache.getStrings(List.of()).isEmpty());
    }
}

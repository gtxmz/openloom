package com.openloom.core.cache;

import com.openloom.core.domain.cache.CacheValue;
import com.openloom.core.service.cache.ICacheService;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 单测用内存缓存服务：键按原文保存（不补租户前缀，避免依赖 AuthSupport），值为原始对象，不模拟 TTL。
 * <p>
 * 支持注入读取、写入、删除失败，用于验证执行器的异常兜底。
 */
class FakeCacheService implements ICacheService {
    /**
     * 原始键值存储
     */
    private final Map<String, Object> data = new ConcurrentHashMap<>();

    /**
     * 写入调用次数
     */
    final AtomicInteger storeCount = new AtomicInteger();

    /**
     * 读取是否抛出异常
     */
    boolean failGet;

    /**
     * 写入是否抛出异常
     */
    boolean failStore;

    /**
     * 删除是否抛出异常
     */
    boolean failRemove;

    @Override
    public void store(String key, Object obj, int seconds) {
        if (failStore) {
            throw new IllegalStateException("store fail");
        }
        storeCount.incrementAndGet();
        data.put(key, obj);
    }

    @Override
    public void remove(String key) {
        if (failRemove) {
            throw new IllegalStateException("remove fail");
        }
        data.remove(key);
    }

    @Override
    public boolean setIfAbsent(String key, String value, int seconds) {
        if (failStore) {
            throw new IllegalStateException("setIfAbsent fail");
        }
        return data.putIfAbsent(key, value) == null;
    }

    @SuppressWarnings("unchecked")
    @Override
    public <T> T get(String key, Type type) {
        if (failGet) {
            throw new IllegalStateException("get fail");
        }
        return (T) data.get(key);
    }

    @Override
    public void delay(String key, int expiration) {
    }

    @Override
    public void store(String key, Object obj, long time, TimeUnit unit) {
        store(key, obj, (int) unit.toSeconds(time));
    }

    @Override
    public void store(String key, Object obj) {
        store(key, obj, -1);
    }

    @Override
    public void update(String key, Object obj) {
        if (data.containsKey(key)) {
            data.put(key, obj);
        }
    }

    @Override
    public void removeKeys(Collection<String> keys) {
        keys.forEach(this::remove);
    }

    @Override
    public void removeKeys(String pattern) {
        if (failRemove) {
            throw new IllegalStateException("removeKeys fail");
        }
        String prefix = pattern.endsWith("*") ? pattern.substring(0, pattern.length() - 1) : pattern;
        data.keySet().removeIf(key -> key.startsWith(prefix));
    }

    @Override
    public boolean exists(String key) {
        return data.containsKey(key);
    }

    @Override
    public String getString(String key) {
        Object value = data.get(key);
        return value == null ? null : obj2CacheString(value);
    }

    /**
     * 集合键存储（与字符串缓存分开，避免被 getList 的类型转换影响）
     */
    private final Map<String, Set<String>> setData = new ConcurrentHashMap<>();

    @Override
    public void setAdd(String key, Collection<String> members, int seconds) {
        if (failStore) {
            throw new IllegalStateException("setAdd fail");
        }
        if (key == null || members == null || members.isEmpty()) {
            return;
        }
        setData.computeIfAbsent(key, k -> ConcurrentHashMap.newKeySet()).addAll(members);
    }

    @Override
    public List<String> setMembers(String key) {
        Set<String> members = setData.get(key);
        return members == null ? new ArrayList<>() : new ArrayList<>(members);
    }

    @Override
    public void setRemove(String key, Collection<String> members) {
        if (key == null || members == null || members.isEmpty()) {
            return;
        }
        Set<String> current = setData.get(key);
        if (current == null) {
            return;
        }
        current.removeAll(members);
        if (current.isEmpty()) {
            setData.remove(key, current);
        }
    }

    @Override
    public void setDelete(String key) {
        if (key != null) {
            setData.remove(key);
        }
    }

    /**
     * 单测不补租户前缀：默认实现依赖 AuthSupport 静态初始化（需容器环境），且各用例键已全局唯一
     *
     * @param key 要操作的键
     * @return 原键
     */
    @Override
    public String getFinalKey(String key) {
        return key;
    }

    @Override
    public List<CacheValue<String>> getList(String pattern) {
        List<CacheValue<String>> result = new ArrayList<>();
        for (CacheValue<Object> item : getList(pattern, Object.class)) {
            CacheValue<String> value = new CacheValue<>();
            value.key = item.key;
            value.value = obj2CacheString(item.value);
            result.add(value);
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    @Override
    public <T> List<CacheValue<T>> getList(String pattern, Class<T> clz) {
        String prefix = pattern.endsWith("*") ? pattern.substring(0, pattern.length() - 1) : pattern;
        List<CacheValue<T>> result = new ArrayList<>();
        data.forEach((key, value) -> {
            if (key.startsWith(prefix)) {
                CacheValue<T> item = new CacheValue<>();
                item.key = key;
                item.value = (T) value;
                result.add(item);
            }
        });
        return result;
    }
}

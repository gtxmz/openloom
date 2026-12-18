package com.openloom.core.service.cache;

import com.openloom.common.utils.JsonUtils;
import com.openloom.core.domain.cache.CacheValue;
import com.openloom.core.service.impl.auth.AuthSupport;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * 缓存服务接口，支持集群模式
 */
public interface ICacheService {
    /**
     * 保存缓存数据
     *
     * @param key     缓存键
     * @param obj     数据对象
     * @param seconds 缓存时间（秒），小于等于 0 表示永不过期
     */
    void store(String key, Object obj, int seconds);

    /**
     * 根据键值删除缓存数据（不考虑通配符）
     *
     * @param key 键值
     */
    void remove(String key);

    /**
     * 通过键值获取缓存数据并转成目标类型
     *
     * @param key  键值
     * @param type 目标类型
     * @param <T>  目标对象类型
     * @return 缓存中的对象，不存在时返回 null
     */
    <T> T get(String key, Type type);

    /**
     * 通过键值获取缓存数据并转成目标类
     *
     * @param key  键值
     * @param type 目标类
     * @param <T>  目标对象类型
     * @return 缓存中的对象，不存在时返回 null
     */
    default <T> T get(String key, Class<T> type) {
        return get(key, (Type) type);
    }

    /**
     * 获取缓存数据，不存在时执行供应者并写入缓存
     *
     * @param key      键值
     * @param type     目标类型
     * @param seconds  缓存时间（秒）
     * @param supplier 缓存不存在时的数据供应者
     * @param <T>      目标对象类型
     * @return 缓存中的对象或供应者返回值
     */
    default <T> T getOrStore(String key, Type type, int seconds, Supplier<T> supplier) {
        T obj = get(key, type);
        if (obj == null) {
            obj = supplier.get();
            store(key, obj, seconds);
        }
        return obj;
    }
    /**
     * 修改某个键值的数据过期时间
     *
     * @param key        键值
     * @param expiration 过期时间（秒）
     */
    void delay(String key, int expiration);

    /**
     * 储存数据到缓存
     *
     * @param key  键值
     * @param obj  数据对象
     * @param time 超时时间，小于等于 0 表示永不过期
     * @param unit 超时时间的单位
     */
    void store(String key, Object obj, long time, TimeUnit unit);

    /**
     * 储存数据到缓存（永不过期）
     *
     * @param key 键值
     * @param obj 数据对象
     */
    void store(String key, Object obj);

    /**
     * 更新缓存数据（如果数据存在则更新，不存在则忽略）
     *
     * @param key 键值
     * @param obj 数据对象
     */
    void update(String key, Object obj);


    /**
     * 根据键值列表删除数据（不考虑通配符）
     *
     * @param keys 键值列表
     */
    void removeKeys(Collection<String> keys);

    /**
     * 通过含通配符的表达式来删除键值
     *
     * @param pattern 含通配符的键值
     */
    void removeKeys(String pattern);

    /**
     * 判断键值是否存在（不考虑通配符）
     *
     * @param key 键值
     * @return 键值是否存在
     */
    boolean exists(String key);

    /**
     * 通过键值获取缓存数据（String类型）
     * 如果为null则说明该key不存在或者读取缓存数据失败
     * 即便缓存中的值是null也会返回空字符串
     *
     * @param key 键值
     * @return 缓存中的对象
     */
    String getString(String key);

    /**
     * 批量获取缓存数据（String类型），语义与 {@link #getString(String)} 一致
     * 默认逐键读取，具体实现类可覆盖为单次批量命令
     *
     * @param keys 键值列表
     * @return 与入参顺序一一对应的值列表，键不存在时为 null
     */
    default List<String> getStrings(Collection<String> keys) {
        var result = new ArrayList<String>(keys.size());
        for (String key : keys) {
            result.add(getString(key));
        }
        return result;
    }

    /**
     * 原子地获取指定key的缓存值（String类型）并删除该key，即取值即删
     * 用于一次性消费的场景（如登录随机串），并发调用只允许一方拿到值，其余返回null
     * <p>实现必须保证原子性（Redis GETDEL/GET+DEL 单命令、本地缓存原子 remove），
     * 默认抛异常强制实现类显式提供，避免回退到"先取值后删除"导致凭证被重复消费</p>
     *
     * @param key 键值
     * @return 缓存中的值，为null则说明该key不存在
     */
    default String getAndRemove(String key) {
        throw new UnsupportedOperationException(getClass().getName() + " 未提供原子的 getAndRemove 实现");
    }

    /**
     * 键不存在时原子地写入字符串值并设置过期时间，已存在时不覆盖
     * <p>用于分布式去重、防重复提交、一次性公告（如告警去重、接口防重）：
     * 并发调用只允许一方写入成功，其余返回false。实现必须保证原子性（Redis SET NX / 本地原子 putIfAbsent），
     * 默认抛异常强制实现类显式提供，避免回退到"先判断存在再写入"导致并发重复。</p>
     *
     * @param key     缓存键
     * @param value   字符串值
     * @param seconds 过期时间（秒），小于等于0表示永不过期
     * @return 写入成功（键原本不存在）返回true，键已存在返回false
     */
    default boolean setIfAbsent(String key, String value, int seconds) {
        throw new UnsupportedOperationException(getClass().getName() + " 未提供原子的 setIfAbsent 实现");
    }

    /**
     * 原子地将指定键的整数值增加 delta 并返回增加后的值（键不存在视为0），同时刷新过期时间。
     * <p>用于并发场景下的失败计数与阈值判断，避免「读-加-写」非原子导致计数丢失、阈值失效。
     * 默认实现仅做进程内按key分段互斥（单机部署足够）；集群实现必须覆盖为服务端原子命令。</p>
     *
     * @param key     缓存键
     * @param delta   增量
     * @param seconds 过期时间（秒），小于等于0表示永不过期
     * @return 增加后的值
     */
    default int increment(String key, int delta, int seconds) {
        if (key == null) {
            return 0;
        }
        Object lock = INCREMENT_LOCKS[Math.floorMod(key.hashCode(), INCREMENT_LOCKS.length)];
        synchronized (lock) {
            int base = 0;
            var val = getString(key);
            if (val != null && !val.isEmpty()) {
                try {
                    base = Integer.parseInt(val);
                } catch (NumberFormatException ignored) {
                    //非数字脏值按0起算
                }
            }
            int next = base + delta;
            store(key, String.valueOf(next), seconds);
            return next;
        }
    }

    /**
     * 默认 increment 的进程内分段锁（64段）
     */
    Object[] INCREMENT_LOCKS = java.util.stream.IntStream.range(0, 64)
            .mapToObj(_ -> new Object()).toArray();

    /**
     * 向集合键原子地添加成员，并按需延长集合过期时间（已保留更长时间时不缩短）。
     * <p>用于缓存标签登记：多节点并发登记不丢成员，无需分布式锁与整表读改写。
     * 集合语义必须由实现类显式提供（Redis SET / 本地集合），默认抛异常避免回退到非原子实现。</p>
     *
     * @param key     集合键
     * @param members 成员集合
     * @param seconds 集合保留秒数，小于等于 0 表示永不过期；已有更长保留时间时保持不变
     */
    default void setAdd(String key, Collection<String> members, int seconds) {
        throw new UnsupportedOperationException(getClass().getName() + " 未提供原子的 setAdd 实现");
    }

    /**
     * 读取集合全部成员
     *
     * @param key 集合键
     * @return 成员列表，集合不存在时返回空列表
     */
    default List<String> setMembers(String key) {
        throw new UnsupportedOperationException(getClass().getName() + " 未提供 setMembers 实现");
    }

    /**
     * 从集合中原子地移除成员，集合为空时同时删除集合键
     *
     * @param key     集合键
     * @param members 待移除成员
     */
    default void setRemove(String key, Collection<String> members) {
        throw new UnsupportedOperationException(getClass().getName() + " 未提供原子的 setRemove 实现");
    }

    /**
     * 删除整个集合键
     *
     * @param key 集合键
     */
    default void setDelete(String key) {
        throw new UnsupportedOperationException(getClass().getName() + " 未提供 setDelete 实现");
    }

    /**
     * 通过含通配符的表达式来获取所有匹配到的数据
     * <p>返回的 {@link CacheValue#key} 为业务缓存键（与入参 pattern 同一命名空间，不含租户前缀），
     * 可直接回传给 {@link #removeKeys(Collection)} 或 {@link #remove(String)}。</p>
     *
     * @param pattern 含通配符的键值
     * @return 键值及对应数据的数组
     */
    List<CacheValue<String>> getList(String pattern);

    /**
     * 通过含通配符的表达式来获取所有匹配到的数据，其中的值已转成目标对象类型
     * <p>返回的 {@link CacheValue#key} 语义与 {@link #getList(String)} 一致，为业务缓存键。</p>
     *
     * @param pattern 含通配符的键值
     * @param clz     目标对象的class
     * @param <T>     目标对象类型
     * @return 键值及对应数据的数组
     */
    <T> List<CacheValue<T>> getList(String pattern, Class<T> clz);

    /**
     * 获取最终操作的key
     * 为避免多公司/租户环境下的缓存的键值一致的问题，非sys_开头以及部分sys开头的的键值会自动加上公司/租户id
     *
     * @param key 要操作的key
     * @return 最终的key
     */
    default String getFinalKey(String key) {
        if (key == null) {
            return null;
        }
        String finalKey;
        // 如果key不以sys_开头则给key的开头添加公司id，用于数据隔离
        if (!key.startsWith("sys_") && !key.startsWith("@SYS_")) {
            finalKey = AuthSupport.getCompId() + ":" + key;
        } else {
            finalKey = key;
        }
        return finalKey;
    }

    default String obj2CacheString(Object obj) {
        String val;
        if (obj instanceof String) {
            val = (String) obj;
        } else {
            val = obj == null ? "" : JsonUtils.serialize(obj);
        }
        return val;
    }
}

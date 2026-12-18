package com.openloom.cluster.service;

import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.cache.CacheValue;
import com.openloom.core.service.cache.ICacheService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.redisson.api.RBucket;
import org.redisson.api.RKeys;
import org.redisson.api.RScript;
import org.redisson.api.RSet;
import org.redisson.api.RedissonClient;
import org.redisson.api.options.KeysScanParams;
import org.redisson.client.codec.StringCodec;

import java.lang.reflect.Type;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 单机版使用的redis客户端是solon封装过的jedis，集群版由于需要使用redisson的分布式锁与分布式事件总线
 * 故此处读写redis也是直接使用RedissonClient，但是出于兼容性考虑，没有使用其自带的序列化/反序列化的相关功能，读取与写入全部使用字符串
 */
@XSlf4j
@Component
public class RedisService implements ICacheService {
    /**
     * 集合过期时间只延长不缩短的原子脚本：TTL 为 -1（无过期）或短于目标值时设置目标 TTL
     */
    private static final String SET_EXPIRE_SCRIPT = """
            local ttl = redis.call('TTL', KEYS[1])
            if ttl == -1 or ttl < tonumber(ARGV[1]) then
                return redis.call('EXPIRE', KEYS[1], ARGV[1])
            end
            return 0
            """;
    /**
     * 原子更新脚本：键不存在（已过期）时不写入避免复活；存在时覆盖值并毫秒级保留剩余TTL，无过期保持无过期
     */
    private static final String UPDATE_SCRIPT = """
            local pttl = redis.call('PTTL', KEYS[1])
            if pttl == -2 then
                return 0
            end
            if pttl == -1 then
                redis.call('SET', KEYS[1], ARGV[1])
            else
                redis.call('SET', KEYS[1], ARGV[1], 'PX', pttl)
            end
            return 1
            """;
    /**
     * 原子自增脚本：ARGV[1] 为增量，ARGV[2] 为过期秒数，小于等于0表示不设置
     */
    private static final String INCREMENT_SCRIPT = """
            local val = redis.call('INCRBY', KEYS[1], ARGV[1])
            if tonumber(ARGV[2]) > 0 then
                redis.call('EXPIRE', KEYS[1], ARGV[2])
            end
            return val
            """;
    /**
     * 原子写入脚本（SET NX）：ARGV[2] 为毫秒TTL，小于等于0表示永不过期
     */
    private static final String SET_IF_ABSENT_SCRIPT = """
            local set
            if tonumber(ARGV[2]) > 0 then
                set = redis.call('SET', KEYS[1], ARGV[1], 'NX', 'PX', ARGV[2])
            else
                set = redis.call('SET', KEYS[1], ARGV[1], 'NX')
            end
            if set then
                return 1
            end
            return 0
            """;

    @Inject
    private RedissonClient client;

    @Override
    public void delay(String key, int expiration) {
        if (StringUtils.isEmpty(key)) {
            return;
        }
        try {
            RKeys rKeys = client.getKeys();
            if (expiration > 0) {
                Duration duration = Duration.ofSeconds(expiration);
                rKeys.expire(duration, getFinalKey(key));
            } else {
                rKeys.clearExpire(getFinalKey(key));
            }
        } catch (Throwable e) {
            log.error("==> 修改过期时间出错", e);
            throw e;
        }
    }

    @Override
    public void store(String key, Object obj, long time, TimeUnit unit) {
        if (obj == null) {
            return;
        }
        String val = "";
        try {
            val = obj2CacheString(obj);
            var bucket = client.getBucket(getFinalKey(key), StringCodec.INSTANCE);
            //time<=0不设过期，表示永久保留
            if (time <= 0) {
                bucket.clearExpire();
                bucket.set(val);
            } else {
                bucket.set(val, Duration.ofMillis(unit.toMillis(time)));
            }
        } catch (Throwable e) {
            log.error("==> 向Redis储存数据出错,key:{},val:{}", key, val, e);
            throw e;
        }
    }

    @Override
    public void store(String key, Object obj) {
        store(key, obj, -1, TimeUnit.SECONDS);
    }

    @Override
    public void update(String key, Object obj) {
        if (obj == null) {
            return;
        }
        try {
            //服务端单脚本完成“存在性判断+保留剩余TTL+覆盖”，避免先查TTL再写入的竞态及写入复活已过期键
            client.getScript(StringCodec.INSTANCE).eval(RScript.Mode.READ_WRITE, UPDATE_SCRIPT, RScript.ReturnType.LONG,
                    List.of((Object) getFinalKey(key)), obj2CacheString(obj));
        } catch (Throwable e) {
            log.error("==> 向Redis更新数据出错", e);
            throw e;
        }
    }

    @Override
    public boolean setIfAbsent(String key, String value, int seconds) {
        if (StringUtils.isEmpty(key)) {
            return false;
        }
        try {
            long ms = seconds > 0 ? seconds * 1000L : 0L;
            Long result = client.getScript(StringCodec.INSTANCE).eval(RScript.Mode.READ_WRITE, SET_IF_ABSENT_SCRIPT,
                    RScript.ReturnType.LONG, List.of((Object) getFinalKey(key)), value == null ? "" : value,
                    String.valueOf(ms));
            return result != null && result == 1L;
        } catch (Throwable e) {
            log.error("==> 原子写入key出错,key:{}", key, e);
            throw e;
        }
    }

    @Override
    public int increment(String key, int delta, int seconds) {
        if (StringUtils.isEmpty(key)) {
            return 0;
        }
        try {
            //必须在服务端原子 INCRBY：多节点并发计数不丢失；脚本指定 StringCodec，与 store/getString 使用同一个键
            Long val = client.getScript(StringCodec.INSTANCE).eval(RScript.Mode.READ_WRITE, INCREMENT_SCRIPT,
                    RScript.ReturnType.LONG, List.of((Object) getFinalKey(key)), String.valueOf(delta),
                    String.valueOf(Math.max(seconds, 0)));
            return val == null ? 0 : val.intValue();
        } catch (Throwable e) {
            log.error("==> 原子自增出错,key:{}", key, e);
            throw e;
        }
    }

    /**
     * 向Redis SET原子添加成员，集合保留时间只延长不缩短
     *
     * @param key     集合键
     * @param members 成员集合
     * @param seconds 保留秒数，小于等于0表示永不过期
     */
    @Override
    public void setAdd(String key, Collection<String> members, int seconds) {
        if (StringUtils.isEmpty(key) || ListUtils.isEmpty(members)) {
            return;
        }
        try {
            String finalKey = getFinalKey(key);
            RSet<String> set = client.getSet(finalKey, StringCodec.INSTANCE);
            set.addAll(members);
            extendSetExpire(finalKey, seconds);
        } catch (Throwable e) {
            log.error("==> 向Redis集合添加成员出错,key:{}", key, e);
            throw e;
        }
    }

    @Override
    public List<String> setMembers(String key) {
        if (StringUtils.isEmpty(key)) {
            return new ArrayList<>();
        }
        try {
            RSet<String> set = client.getSet(getFinalKey(key), StringCodec.INSTANCE);
            return new ArrayList<>(set.readAll());
        } catch (Throwable e) {
            log.error("==> 读取Redis集合成员出错,key:{}", key, e);
            throw e;
        }
    }

    @Override
    public void setRemove(String key, Collection<String> members) {
        if (StringUtils.isEmpty(key) || ListUtils.isEmpty(members)) {
            return;
        }
        try {
            client.getSet(getFinalKey(key), StringCodec.INSTANCE).remove(members.toArray(String[]::new));
        } catch (Throwable e) {
            log.error("==> 从Redis集合移除成员出错,key:{}", key, e);
            throw e;
        }
    }

    @Override
    public void setDelete(String key) {
        if (StringUtils.isEmpty(key)) {
            return;
        }
        try {
            client.getSet(getFinalKey(key), StringCodec.INSTANCE).delete();
        } catch (Throwable e) {
            log.error("==> 删除Redis集合出错,key:{}", key, e);
            throw e;
        }
    }

    /**
     * 用Lua在服务端原子地只延长集合过期时间：无过期时间或现有TTL更短时才设置，避免并发登记时短TTL覆盖长TTL
     *
     * @param finalKey 最终键（已含租户前缀）
     * @param seconds  保留秒数
     */
    private void extendSetExpire(String finalKey, int seconds) {
        if (seconds <= 0) {
            return;
        }
        client.getScript(StringCodec.INSTANCE).eval(RScript.Mode.READ_WRITE, SET_EXPIRE_SCRIPT,
                RScript.ReturnType.LONG, List.of((Object) finalKey), String.valueOf(seconds));
    }

    @Override
    public void removeKeys(Collection<String> keys) {
        if (ListUtils.isEmpty(keys)) {
            return;
        }
        try {
            RKeys rKeys = client.getKeys();
            List<String> batch = new ArrayList<>(100);
            for (String key : keys) {
                batch.add(getFinalKey(key));
                if (batch.size() >= 100) {
                    rKeys.delete(batch.toArray(new String[0]));
                    batch.clear();
                }
            }
            if (!batch.isEmpty()) {
                rKeys.delete(batch.toArray(new String[0]));
            }
        } catch (Throwable e) {
            log.error("==> 批量删除Key出错", e);
            throw e;
        }
    }

    @Override
    public void removeKeys(String pattern) {
        try {
            RKeys rKeys = client.getKeys();
            Iterable<String> keys = rKeys.getKeys(new KeysScanParams().pattern(getFinalKey(pattern)).chunkSize(100));
            List<String> batch = new ArrayList<>(100);
            for (String key : keys) {
                batch.add(key);
                if (batch.size() >= 100) {
                    rKeys.delete(batch.toArray(new String[0]));
                    batch.clear();
                }
            }
            if (!batch.isEmpty()) {
                rKeys.delete(batch.toArray(new String[0]));
            }
        } catch (Throwable e) {
            log.error("==> 根据通配符批量删除key出错", e);
            throw e;
        }
    }

    @Override
    public boolean exists(String key) {
        if (StringUtils.isEmpty(key)) {
            return false;
        }
        try {
            RKeys rKeys = client.getKeys();
            return rKeys.countExists(getFinalKey(key)) > 0;
        } catch (Throwable e) {
            log.error("==> 判断key是否存在出错", e);
            throw e;
        }
    }

    @Override
    public String getString(String key) {
        try {
            //Redisson 4.x 对不存在的key返回null，单次GET即可区分不存在与空字符串
            RBucket<String> bucket = client.getBucket(getFinalKey(key), StringCodec.INSTANCE);
            return bucket.get();
        } catch (Throwable e) {
            log.error("==> 获取key对应的字符串出错,key:{}", key, e);
            throw e;
        }
    }

    @Override
    public String getAndRemove(String key) {
        if (StringUtils.isEmpty(key)) {
            return null;
        }
        try {
            //Redisson 的 getAndDelete 在服务端单命令完成取值+删除，保证一次性凭证并发消费仅一方成功
            RBucket<String> bucket = client.getBucket(getFinalKey(key), StringCodec.INSTANCE);
            return bucket.getAndDelete();
        } catch (Throwable e) {
            log.error("==> 获取并删除key出错,key:{}", key, e);
            throw e;
        }
    }

    @Override
    public List<CacheValue<String>> getList(String pattern) {
        try {
            String tenantPrefix = tenantPrefix(pattern);
            RKeys rKeys = client.getKeys();
            Iterable<String> matchedKeys = rKeys.getKeys(new KeysScanParams().pattern(getFinalKey(pattern)).chunkSize(100));
            List<CacheValue<String>> list = new ArrayList<>();
            for (String key : matchedKeys) {
                CacheValue<String> val = new CacheValue<>();
                RBucket<String> bucket = client.getBucket(key, StringCodec.INSTANCE);
                val.key = toBizKey(key, tenantPrefix);
                val.value = bucket.get();
                val.ttl = bucket.remainTimeToLive();
                list.add(val);
            }
            return list;
        } catch (Throwable e) {
            log.error("==> 根据通配符查询匹配数据出错", e);
            throw e;
        }
    }

    @Override
    public <T> List<CacheValue<T>> getList(String pattern, Class<T> clz) {
        try {
            String tenantPrefix = tenantPrefix(pattern);
            RKeys rKeys = client.getKeys();
            Iterable<String> matchedKeys = rKeys.getKeys(new KeysScanParams().pattern(getFinalKey(pattern)).chunkSize(100));
            List<CacheValue<T>> list = new ArrayList<>();
            for (String key : matchedKeys) {
                CacheValue<T> val = new CacheValue<>();
                RBucket<String> bucket = client.getBucket(key, StringCodec.INSTANCE);
                val.key = toBizKey(key, tenantPrefix);
                val.value = JsonUtils.deserialize(bucket.get(), clz);
                val.ttl = bucket.remainTimeToLive();
                list.add(val);
            }
            return list;
        } catch (Throwable e) {
            log.error("==> 根据通配符查询匹配数据出错（指定类型）", e);
            throw e;
        }
    }

    /**
     * 计算租户前缀：getFinalKey 只在非 sys_ 键前拼接“compId:”，据此从最终模式反推前缀
     */
    private String tenantPrefix(String pattern) {
        String finalPattern = getFinalKey(pattern);
        int prefixLen = finalPattern.length() - pattern.length();
        return prefixLen > 0 ? finalPattern.substring(0, prefixLen) : "";
    }

    /**
     * 去掉最终键上的租户前缀，还原为业务缓存键（与入参 pattern 同一命名空间）
     */
    private static String toBizKey(String fullKey, String tenantPrefix) {
        return tenantPrefix.isEmpty() || !fullKey.startsWith(tenantPrefix)
                ? fullKey : fullKey.substring(tenantPrefix.length());
    }

    @Override
    public void store(String key, Object obj, int seconds) {
        store(key, obj, seconds, TimeUnit.SECONDS);
    }

    @Override
    public void remove(String key) {
        log.debug("==> 删除key:{}", key);
        try {
            client.getKeys().delete(getFinalKey(key));
        } catch (Throwable e) {
            log.error("==> 删除key出错", e);
            throw e;
        }
    }

    @Override
    public <T> T get(String key, Type type) {
        try {
            String val = getString(key);
            if (val == null) {
                return null;
            }
            return JsonUtils.deserialize(val, type);
        } catch (Throwable e) {
            log.error("==> 读取redis并转实体出错,key:{},type:{}", getFinalKey(key), type.getTypeName(), e);
            throw e;
        }
    }

    @Override
    public <T> T get(String key, Class<T> clz) {
        try {
            String val = getString(key);
            if (val == null) {
                return null;
            }
            return JsonUtils.deserialize(val, clz);
        } catch (Throwable e) {
            log.error("==> 查询指定类型数据出错,key:{},type:{}", getFinalKey(key), clz.getName(), e);
            throw e;
        }
    }
}

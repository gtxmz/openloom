package com.openloom.standalone.service;

import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.cache.CacheValue;
import com.openloom.core.service.cache.ICacheService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.redisx.RedisClient;
import org.noear.solon.core.bean.LifecycleBean;
import redis.clients.jedis.Response;
import redis.clients.jedis.UnifiedJedis;
import redis.clients.jedis.params.ScanParams;
import redis.clients.jedis.params.SetParams;
import redis.clients.jedis.resps.ScanResult;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.TimeUnit;

@XSlf4j
public class RedisService implements ICacheService, LifecycleBean {
    /**
     * SCAN 每轮建议返回的键数，兼顾单次命令耗时与轮次
     */
    private static final int SCAN_COUNT = 500;
    /**
     * 单批删除的键数，避免单条 DEL/UNLINK 命令过大
     */
    private static final int DELETE_BATCH = 500;
    /**
     * 通配删除单次最多处理的键数，超限告警并停止，避免长时间阻塞 Redis
     */
    private static final int MAX_DELETE_KEYS = 10000;
    /**
     * 通配查询单次最多返回的键数
     */
    private static final int MAX_GET_KEYS = 10000;
    /**
     * SCAN 游标循环的最大轮次，防止异常情况下无限循环
     */
    private static final int MAX_SCAN_LOOPS = 100000;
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

    private final RedisClient client;

    public RedisService(RedisClient client) {
        this.client = client;
    }

    /**
     * 修改某个键值的数据过期时间
     *
     * @param key        键值
     * @param expiration 过期时间（秒）
     */
    @Override
    public void delay(String key, int expiration) {
        if (StringUtils.isEmpty(key)) {
            return;
        }
        try {
            //新增缓存数据时的延期时间通过expire函数设定，已有数据要修改过期时间必须使用delay函数
            client.open((ru) -> ru.key(getFinalKey(key)).delay(expiration));
        } catch (Throwable e) {
            log.error("==> 修改过期时间出错", e);
            throw e;
        }
    }

    /**
     * 储存数据到缓存，将对象转JSON后储存，若转换后的数据为{}则直接toString后储存
     *
     * @param key     键值
     * @param obj     数据对象
     * @param seconds 有效期（秒）
     */
    @Override
    public void store(String key, Object obj, int seconds) {
        store(key, obj, seconds, TimeUnit.SECONDS);
    }

    @Override
    public void store(String key, Object obj, long time, TimeUnit unit) {
        if (obj == null) {
            return;
        }
        try {
            //time小于等于0时统一按-1处理，经redisx落persist表示永久保留（与cluster实现语义一致）
            long effective = time <= 0 ? -1 : time;
            client.open((ru) -> ru.key(getFinalKey(key)).expire(effective, unit).set(obj2CacheString(obj)));
        } catch (Throwable e) {
            log.error("==> 向Redis储存数据出错", e);
            throw e;
        }
    }

    /**
     * 储存数据到缓存（永不过期）
     *
     * @param key 键值
     * @param obj 数据对象
     */
    @Override
    public void store(String key, Object obj) {
        store(key, obj, -1);
    }

    /**
     * 更新缓存数据（如果数据存在则更新，不存在则忽略）
     *
     * @param key 键值
     * @param obj 数据对象
     */
    @Override
    public void update(String key, Object obj) {
        if (obj == null) {
            return;
        }
        try {
            client.open((ru) -> {
                var redisKey = ru.key(getFinalKey(key));
                var ttl = redisKey.ttl();
                //ttl为-2说明key在exists检查后已过期（不再存在），跳过本次更新，避免复活脏数据
                if (ttl == -2) {
                    return;
                }
                if (ttl == -1) {
                    //ttl为-1表示永久有效，保持永久，不设置过期时间
                    redisKey.set(obj2CacheString(obj));
                } else {
                    redisKey.expire(ttl, TimeUnit.SECONDS).set(obj2CacheString(obj));
                }
            });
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
            var params = SetParams.setParams().nx();
            if (seconds > 0) {
                params.px(seconds * 1000L);
            }
            String result = client.openAndGet((ru) -> ru.jedis().set(getFinalKey(key), value == null ? "" : value, params));
            return "OK".equals(result);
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
            //INCRBY 在 Redis 侧原子执行，多实例并发计数不丢失
            return client.openAndGet((ru) -> {
                var jedis = ru.jedis();
                String finalKey = getFinalKey(key);
                long val = jedis.incrBy(finalKey, delta);
                if (seconds > 0) {
                    jedis.expire(finalKey, seconds);
                }
                return (int) val;
            });
        } catch (Throwable e) {
            log.error("==> 原子自增出错,key:{}", key, e);
            throw e;
        }
    }

    /**
     * 获取缓存值并删除（原子操作，基于Redis的GETDEL命令）
     *
     * @param key 键值
     * @return 缓存中的值，key不存在时返回null
     */
    @Override
    public String getAndRemove(String key) {
        try {
            return client.openAndGet((ru) -> ru.jedis().getDel(getFinalKey(key)));
        } catch (Throwable e) {
            log.error("==> 获取并删除key出错", e);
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
            client.open((ru) -> {
                var jedis = ru.jedis();
                jedis.sadd(finalKey, members.toArray(String[]::new));
                extendSetExpire(jedis, finalKey, seconds);
            });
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
            return client.openAndGet((ru) -> new ArrayList<>(ru.jedis().smembers(getFinalKey(key))));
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
            client.open((ru) -> ru.jedis().srem(getFinalKey(key), members.toArray(String[]::new)));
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
            client.open((ru) -> ru.jedis().del(getFinalKey(key)));
        } catch (Throwable e) {
            log.error("==> 删除Redis集合出错,key:{}", key, e);
            throw e;
        }
    }

    /**
     * 用Lua在服务端原子地只延长集合过期时间：无过期时间或现有TTL更短时才设置，避免并发登记时短TTL覆盖长TTL
     *
     * @param jedis    已打开的连接
     * @param finalKey 最终键（已含租户前缀）
     * @param seconds  保留秒数
     */
    private void extendSetExpire(UnifiedJedis jedis, String finalKey, int seconds) {
        if (seconds <= 0) {
            return;
        }
        jedis.eval(SET_EXPIRE_SCRIPT, List.of(finalKey), List.of(String.valueOf(seconds)));
    }

    /**
     * 应用停止时关闭Redis连接池
     */
    @Override
    public void stop() throws Throwable {
        try {
            client.close();
        } catch (Exception e) {
            log.error("==> 关闭Redis连接池出错", e);
        }
    }

    @Override
    public <T> T get(String key, Type type) {
        try {
            return JsonUtils.deserialize(getString(key), type);
        } catch (Throwable e) {
            log.error("==> 读取redis并转实体出错", e);
            throw e;
        }
    }

    /**
     * 根据键值删除数据（不考虑通配符）
     *
     * @param key 键值
     */
    @Override
    public void remove(String key) {
        try {
            client.open((ru) -> ru.key(getFinalKey(key)).delete());
        } catch (Throwable e) {
            log.error("==> 删除key出错", e);
            throw e;
        }
    }

    /**
     * 根据键值列表删除数据（不考虑通配符）
     *
     * @param keys 键值列表
     */
    @Override
    public void removeKeys(Collection<String> keys) {
        if (ListUtils.isEmpty(keys)) {
            return;
        }
        var newKeys = keys.stream().map(this::getFinalKey).toList();
        try {
            client.open((ru) -> ru.deleteKeys(newKeys));
        } catch (Throwable e) {
            log.error("==> 批量删除Key出错", e);
            throw e;
        }
    }

    /**
     * 通过含通配符的表达式来删除键值
     * 用 SCAN 游标循环取键后分批 UNLINK（不支持时退回 DEL），不使用会阻塞 Redis 单线程的 KEYS 命令
     *
     * @param pattern 含通配符的键值
     */
    @Override
    public void removeKeys(String pattern) {
        try {
            String finalPattern = getFinalKey(pattern);
            long deleted = client.openAndGet((ru) -> deleteByScan(ru.jedis(), finalPattern));
            if (deleted > 0) {
                log.debug("==> 按通配符[{}]删除键[{}]个", finalPattern, deleted);
            }
        } catch (Throwable e) {
            log.error("==> 根据通配符批量删除key出错", e);
            throw e;
        }
    }

    /**
     * 判断键值是否存在（不考虑通配符）
     *
     * @param key 键值
     * @return 键值是否存在
     */
    @Override
    public boolean exists(String key) {
        if (StringUtils.isEmpty(key)) {
            return false;
        }
        try {
            return client.openAndGet((ru) -> ru.key(getFinalKey(key)).exists());
        } catch (Throwable e) {
            log.error("==> 判断key是否存在出错", e);
            throw e;
        }
    }

    /**
     * 通过键值获取缓存数据（String类型）
     * 单次 GET 完成读取，不存在与空字符串由返回值区分：为null说明key不存在或读取redis数据失败，空字符串原样返回
     *
     * @param key 键值
     * @return 缓存中的对象
     */
    @Override
    public String getString(String key) {
        try {
            return client.openAndGet((ru) -> ru.key(getFinalKey(key)).get());
        } catch (Throwable e) {
            log.error("==> 获取key对应的字符串出错", e);
            throw e;
        }
    }

    /**
     * 批量获取缓存数据（String类型），单次 MGET 往返，键不存在时对应值为 null
     *
     * @param keys 键值列表
     * @return 与入参顺序一一对应的值列表
     */
    @Override
    public List<String> getStrings(Collection<String> keys) {
        if (keys == null || keys.isEmpty()) {
            return new ArrayList<>();
        }
        try {
            String[] finalKeys = keys.stream().map(this::getFinalKey).toArray(String[]::new);
            List<String> values = client.openAndGet((ru) -> ru.jedis().mget(finalKeys));
            return values == null ? new ArrayList<>() : new ArrayList<>(values);
        } catch (Throwable e) {
            log.error("==> 批量获取key对应的字符串出错", e);
            throw e;
        }
    }

    /**
     * 通过键值获取转换成目标对象的缓存数据
     *
     * @param key 键值
     * @param clz 目标对象的class
     * @param <T> 目标对象类型
     * @return 目标对象类型的缓存数据
     */
    @Override
    public <T> T get(String key, Class<T> clz) {
        try {
            return JsonUtils.deserialize(getString(key), clz);
        } catch (Throwable e) {
            log.error("==> 查询指定类型数据出错,key:{},type:{}", getFinalKey(key), clz.getName(), e);
            throw e;
        }
    }

    /**
     * 通过含通配符的表达式来获取所有匹配到的数据
     * 键用 SCAN 游标循环获取，值用一次 MGET、TTL 用一次 pipeline 批量读取，避免逐键往返
     *
     * @param pattern 含通配符的键值
     * @return 键值及对应数据的数组
     */
    @Override
    public List<CacheValue<String>> getList(String pattern) {
        try {
            String finalPattern = getFinalKey(pattern);
            String prefix = tenantPrefix(pattern, finalPattern);
            List<CacheValue<String>> rows = client.openAndGet((ru) -> loadByScan(ru.jedis(), finalPattern));
            for (var row : rows) {
                row.key = toBizKey(row.key, prefix);
            }
            return rows;
        } catch (Throwable e) {
            log.error("==> 根据通配符查询匹配数据出错", e);
            throw e;
        }
    }

    /**
     * 通过含通配符的表达式来获取所有匹配到的数据，其中的值已转成目标对象类型
     *
     * @param pattern 含通配符的键值
     * @param clz     目标对象的class
     * @param <T>     目标对象类型
     * @return 键值及对应数据的数组
     */
    @Override
    public <T> List<CacheValue<T>> getList(String pattern, Class<T> clz) {
        try {
            String finalPattern = getFinalKey(pattern);
            String prefix = tenantPrefix(pattern, finalPattern);
            List<CacheValue<String>> rows = client.openAndGet((ru) -> loadByScan(ru.jedis(), finalPattern));
            var result = new ArrayList<CacheValue<T>>(rows.size());
            for (CacheValue<String> row : rows) {
                var value = new CacheValue<T>();
                value.key = toBizKey(row.key, prefix);
                value.value = JsonUtils.deserialize(row.value, clz);
                value.ttl = row.ttl;
                result.add(value);
            }
            return result;
        } catch (Throwable e) {
            log.error("==> 根据通配符查询匹配数据出错（指定类型）", e);
            throw e;
        }
    }

    /**
     * 计算租户前缀：getFinalKey 只在非 sys_ 键前拼接“compId:”，据此从最终模式反推前缀
     */
    private static String tenantPrefix(String pattern, String finalPattern) {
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

    /**
     * 按通配符扫描键并批量取值与 TTL
     *
     * @param jedis   已打开的连接
     * @param pattern 最终键模式（已含租户前缀）
     * @return 匹配到的键值列表
     */
    private List<CacheValue<String>> loadByScan(UnifiedJedis jedis, String pattern) {

        List<String> keys = scanKeys(jedis, pattern, MAX_GET_KEYS, "通配符查询");
        if (keys.isEmpty()) {
            return new ArrayList<>();
        }
        String[] keyArray = keys.toArray(String[]::new);
        List<String> values = jedis.mget(keyArray);
        //TTL 用一次 pipeline 往返批量读取，避免逐键 RTT
        List<Response<Long>> ttlList = new ArrayList<>(keyArray.length);
        try (var pipeline = jedis.pipelined()) {
            for (String key : keyArray) {
                ttlList.add(pipeline.ttl(key));
            }
            pipeline.sync();
        }
        var result = new ArrayList<CacheValue<String>>(keyArray.length);
        for (int i = 0; i < keyArray.length; i++) {
            var value = new CacheValue<String>();
            value.key = keyArray[i];
            value.value = values == null || i >= values.size() ? null : values.get(i);
            value.ttl = ttlList.get(i).get();
            result.add(value);
        }
        return result;
    }

    /**
     * 按通配符删除键：SCAN 游标循环收集，去重后分批 UNLINK（不支持 UNLINK 时退回 DEL）
     *
     * @param jedis   已打开的连接
     * @param pattern 最终键模式（已含租户前缀）
     * @return 实际删除的键数
     */
    private long deleteByScan(UnifiedJedis jedis, String pattern) {

        List<String> keys = scanKeys(jedis, pattern, MAX_DELETE_KEYS, "通配删除");
        long deleted = 0;
        for (int start = 0; start < keys.size(); start += DELETE_BATCH) {
            int end = Math.min(start + DELETE_BATCH, keys.size());
            String[] batch = keys.subList(start, end).toArray(String[]::new);
            deleted += unlinkOrDel(jedis, batch);
        }
        return deleted;
    }

    /**
     * 用 SCAN 游标循环取匹配的键，按集合去重（SCAN 可能重复返回同一个键），
     * 达到上限或异常时停止，游标回到起始值即结束
     *
     * @param jedis   已打开的连接
     * @param pattern 键模式
     * @param limit   最多收集的键数
     * @param scene   场景名，仅用于日志
     * @return 去重后的键列表
     */
    private List<String> scanKeys(UnifiedJedis jedis, String pattern, int limit, String scene) {

        var params = new ScanParams().match(pattern).count(SCAN_COUNT);
        var keys = new LinkedHashSet<String>();
        String cursor = ScanParams.SCAN_POINTER_START;
        int loops = 0;
        do {
            ScanResult<String> result = jedis.scan(cursor, params);
            if (result == null) {
                break;
            }
            cursor = result.getCursor();
            for (String key : result.getResult()) {
                keys.add(key);
                if (keys.size() >= limit) {
                    log.warn("==> {}匹配键数达到上限[{}]，本次只处理这些键，模式:{}", scene, limit, pattern);
                    return new ArrayList<>(keys);
                }
            }
            loops++;
            if (loops >= MAX_SCAN_LOOPS) {
                log.warn("==> {}SCAN 轮次达到上限[{}]，提前结束，模式:{}", scene, MAX_SCAN_LOOPS, pattern);
                break;
            }
        } while (!ScanParams.SCAN_POINTER_START.equals(cursor));
        return new ArrayList<>(keys);
    }

    /**
     * 批量删除键：优先 UNLINK 把内存回收交给后台线程，服务端不支持时退回 DEL
     *
     * @param jedis 已打开的连接
     * @param keys  一批键
     * @return 删除的键数
     */
    private long unlinkOrDel(UnifiedJedis jedis, String[] keys) {

        try {
            return jedis.unlink(keys);
        } catch (Throwable e) {
            log.debug("==> UNLINK 不可用，退回 DEL 删除，原因:{}", e.getMessage());
            return jedis.del(keys);
        }
    }
}

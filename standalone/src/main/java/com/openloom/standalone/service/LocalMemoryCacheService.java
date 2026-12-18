package com.openloom.standalone.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.github.benmanes.caffeine.cache.RemovalCause;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.core.domain.cache.CacheValue;
import com.openloom.core.service.cache.ICacheService;
import lombok.Data;
import lombok.Getter;
import lombok.extern.slf4j.XSlf4j;

import java.lang.reflect.Type;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@XSlf4j
public class LocalMemoryCacheService implements ICacheService {
    protected final long DEFAULT_EXPIRE_SECONDS = 60 * 60;
    @Getter
    protected final Cache<String, String> cache;
    /**
     * 按首段前缀分桶的键索引：通配查询只遍历相同首段的桶，不再对全库键做线性正则扫描
     */
    protected final Map<String, Set<String>> keyBuckets = new ConcurrentHashMap<>();
    /**
     * 通配正则缓存：同一通配模式重复查询时不再重新编译
     */
    private final Map<String, Pattern> patternCache = new ConcurrentHashMap<>();
    /**
     * 正则缓存条目上限，超过后整体清空（通配模式种类有限，正常远低于该值）
     */
    private static final int PATTERN_CACHE_MAX = 512;
    // 缓存key的过期时间，用于实现对不同的Key设置不同的过期时间
    protected final Map<String, CacheTime> keyExpireMap = new ConcurrentHashMap<>();
    // 集合键的数据与过期时间，独立于字符串缓存，避免与 JSON 序列化语义冲突
    protected final Map<String, Set<String>> setData = new ConcurrentHashMap<>();
    protected final Map<String, CacheTime> setExpireMap = new ConcurrentHashMap<>();

    @Data
    protected static class CacheTime {
        private Long expireSeconds;
        private LocalDateTime time;

        public CacheTime(Long expireSeconds) {
            this.expireSeconds = expireSeconds;
            this.time = LocalDateTime.now();
        }
    }

    public LocalMemoryCacheService() {
        Expiry<String, String> customExpiry = new Expiry<>() {
            // 1. key创建后：返回该key的过期时间（纳秒）
            @Override
            public long expireAfterCreate(String key, String value, long currentTimeNanos) {
                // 优先取自定义过期时间，无则用全局默认
                var cacheTime = keyExpireMap.getOrDefault(key, new CacheTime(DEFAULT_EXPIRE_SECONDS));
                cacheTime.setTime(LocalDateTime.now());
                if (cacheTime.expireSeconds < 0) {
                    return Long.MAX_VALUE;
                }
                return TimeUnit.SECONDS.toNanos(cacheTime.expireSeconds);
            }

            @Override
            public long expireAfterUpdate(String key, String value, long currentTimeNanos, long currentDurationNanos) {
                var cacheTime = keyExpireMap.get(key);
                if (cacheTime != null && cacheTime.expireSeconds != null) {
                    if (cacheTime.expireSeconds < 0) {
                        return Long.MAX_VALUE;
                    }
                    return TimeUnit.SECONDS.toNanos(cacheTime.expireSeconds);
                }
                return currentDurationNanos;
            }

            @Override
            public long expireAfterRead(String key, String value, long currentTimeNanos, long currentDurationNanos) {
                return currentDurationNanos;
            }
        };
        cache = Caffeine.newBuilder()
                .maximumSize(100000)
                .expireAfter(customExpiry)
                .removalListener((key, _, cause) -> {
                    log.debug("==> 删除key:{},cause:{}", key, cause);
                    if (cause.equals(RemovalCause.SIZE)) {
                        log.error("==> 缓存已满，删除key:{}", key);
                    }
                    if (!cause.equals(RemovalCause.REPLACED)) {
                        unindexKey(key);
                        keyExpireMap.remove(key);
                    }
                })
                .build();
    }

    @Override
    public void store(String key, Object obj, int seconds) {
        store(key, obj, seconds, TimeUnit.SECONDS);
    }

    @Override
    public void remove(String key) {
        var finalKey = getFinalKey(key);
        cache.invalidate(finalKey);
        unindexKey(finalKey);
        keyExpireMap.remove(finalKey);
    }

    @Override
    public <T> T get(String key, Type type) {
        try {
            return JsonUtils.deserialize(getString(key), type);
        } catch (Throwable e) {
            log.error("==> 读取缓存并转实体出错", e);
            throw e;
        }
    }

    @Override
    public <T> T get(String key, Class<T> type) {
        try {
            return JsonUtils.deserialize(getString(key), type);
        } catch (Throwable e) {
            log.error("==> 查询指定类型数据出错,key:{},type:{}", getFinalKey(key), type.getName(), e);
            throw e;
        }
    }

    @Override
    public void delay(String key, int expiration) {
        AssertUtils.notEmpty(key, "key不能为空");
        var finalKey = getFinalKey(key);
        if (isIndexed(finalKey)) {
            // 1. 更新keyExpireMap的过期时间
            keyExpireMap.put(finalKey, new CacheTime((long) expiration));
            // 2. 触发缓存更新（让Expiry的expireAfterUpdate生效）
            var value = cache.getIfPresent(finalKey);
            if (value != null) {
                cache.put(finalKey, value); // 重新put触发更新，重置过期时间
                indexKey(finalKey);
            }
        }
    }

    @Override
    public void store(String key, Object obj, long time, TimeUnit unit) {
        AssertUtils.notNull(key, "键值不能为空");
        var finalKey = getFinalKey(key);
        indexKey(finalKey);
        //小于等于0的TTL表示永久保留（与cluster实现语义一致）
        boolean neverExpire = time <= 0;
        //先写入自定义TTL再写入缓存，确保cache.put触发expireAfterCreate时即可读到自定义过期时间
        keyExpireMap.put(finalKey, new CacheTime(neverExpire ? -1 : unit.toSeconds(time)));
        cache.put(finalKey, obj2CacheString(obj));
    }

    @Override
    public void store(String key, Object obj) {
        store(key, obj, -1);
    }

    @Override
    public void update(String key, Object obj) {
        AssertUtils.notNull(key, "键值不能为空");
        var finalKey = getFinalKey(key);
        if (isIndexed(finalKey)) {
            //写入前把过期时间改成剩余时长，避免put触发的expireAfterUpdate把TTL重置为满值
            var cacheTime = keyExpireMap.get(finalKey);
            if (cacheTime != null && cacheTime.getExpireSeconds() != null && cacheTime.getExpireSeconds() > 0) {
                long elapsed = TimeUnit.MILLISECONDS.toSeconds(System.currentTimeMillis()
                        - cacheTime.getTime().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
                long remain = Math.max(1, cacheTime.getExpireSeconds() - elapsed);
                keyExpireMap.put(finalKey, new CacheTime(remain));
            }
            cache.put(finalKey, obj2CacheString(obj));
        }
    }

    @Override
    public void removeKeys(Collection<String> keys) {
        if (ListUtils.isNotEmpty(keys)) {
            for (String key : keys) {
                removeFinalKey(getFinalKey(key));
            }
        }
    }

    @Override
    public void removeKeys(String pattern) {
        //keys(pattern) 返回的已是补全前缀的最终键，不能再经 getFinalKey 二次加前缀
        for (String finalKey : keys(pattern)) {
            removeFinalKey(finalKey);
        }
    }

    /**
     * 按最终键删除缓存值与过期记录
     */
    private void removeFinalKey(String finalKey) {
        cache.invalidate(finalKey);
        unindexKey(finalKey);
        keyExpireMap.remove(finalKey);
    }

    /**
     * 键所属的桶：取第一个冒号前的首段（无冒号则取整键）。
     * 通配模式的首段不含通配符时只可能匹配同桶键，据此把扫描范围收敛到同前缀。
     *
     * @param finalKey 最终键（已含租户前缀）
     * @return 桶名
     */
    private static String bucketOf(String finalKey) {
        int index = finalKey.indexOf(':');
        return index > 0 ? finalKey.substring(0, index) : finalKey;
    }

    /**
     * 把键登记到所属前缀桶
     *
     * @param finalKey 最终键
     */
    private void indexKey(String finalKey) {
        keyBuckets.computeIfAbsent(bucketOf(finalKey), _ -> ConcurrentHashMap.newKeySet()).add(finalKey);
    }

    /**
     * 从所属前缀桶移除键，并回收空桶
     *
     * @param finalKey 最终键
     */
    private void unindexKey(String finalKey) {
        var bucketKey = bucketOf(finalKey);
        var bucket = keyBuckets.get(bucketKey);
        if (bucket != null) {
            bucket.remove(finalKey);
            if (bucket.isEmpty()) {
                keyBuckets.remove(bucketKey, bucket);
            }
        }
    }

    /**
     * 键是否已登记（索引只反映写入/删除，Caffeine 惰性过期期间可能残留）
     *
     * @param finalKey 最终键
     * @return true=已登记
     */
    private boolean isIndexed(String finalKey) {
        var bucket = keyBuckets.get(bucketOf(finalKey));
        return bucket != null && bucket.contains(finalKey);
    }

    @Override
    public boolean exists(String key) {
        //以 Caffeine 的惰性过期判定为准：keySet 只反映写入/删除，键过期后仍可能残留
        return cache.getIfPresent(getFinalKey(key)) != null;
    }

    @Override
    public String getString(String key) {
        return cache.getIfPresent(getFinalKey(key));
    }

    @Override
    public String getAndRemove(String key) {
        //Caffeine asMap().remove 为原子操作，避免"取值"与"删除"之间被并发重复读取
        return cache.asMap().remove(getFinalKey(key));
    }

    @Override
    public boolean setIfAbsent(String key, String value, int seconds) {
        AssertUtils.notNull(key, "键值不能为空");
        var finalKey = getFinalKey(key);
        var val = value == null ? "" : value;
        boolean inserted;
        var oldExpire = keyExpireMap.get(finalKey);
        //先写入自定义TTL再写入缓存，确保 putIfAbsent 触发 expireAfterCreate 时即可读到自定义过期时间
        keyExpireMap.put(finalKey, new CacheTime(seconds <= 0 ? -1L : (long) seconds));
        inserted = cache.asMap().putIfAbsent(finalKey, val) == null;
        if (inserted) {
            indexKey(finalKey);
            return true;
        }
        //未写入时还原原有TTL记录，避免覆盖已存在键的过期时间
        if (oldExpire != null) {
            keyExpireMap.put(finalKey, oldExpire);
        } else {
            keyExpireMap.remove(finalKey);
        }
        return false;
    }

    @Override
    public void setAdd(String key, Collection<String> members, int seconds) {
        if (key == null || members == null || members.isEmpty()) {
            return;
        }
        var finalKey = getFinalKey(key);
        purgeExpiredSet(finalKey);
        setData.compute(finalKey, (k, old) -> {
            var target = old == null ? ConcurrentHashMap.<String>newKeySet() : old;
            target.addAll(members);
            var current = setExpireMap.get(k);
            Long currentSeconds = current == null ? null : current.getExpireSeconds();
            if (seconds > 0) {
                //已有永久或更长的保留时间时不缩短
                if (currentSeconds == null || (currentSeconds > 0 && currentSeconds < seconds)) {
                    setExpireMap.put(k, new CacheTime((long) seconds));
                }
            } else if (currentSeconds == null) {
                setExpireMap.put(k, new CacheTime(-1L));
            }
            return target;
        });
    }

    @Override
    public List<String> setMembers(String key) {
        if (key == null) {
            return new ArrayList<>();
        }
        var finalKey = getFinalKey(key);
        purgeExpiredSet(finalKey);
        var members = setData.get(finalKey);
        return members == null ? new ArrayList<>() : new ArrayList<>(members);
    }

    @Override
    public void setRemove(String key, Collection<String> members) {
        if (key == null || members == null || members.isEmpty()) {
            return;
        }
        var finalKey = getFinalKey(key);
        purgeExpiredSet(finalKey);
        var current = setData.get(finalKey);
        if (current == null) {
            return;
        }
        current.removeAll(members);
        if (current.isEmpty() && setData.remove(finalKey, current)) {
            setExpireMap.remove(finalKey);
        }
    }

    @Override
    public void setDelete(String key) {
        if (key == null) {
            return;
        }
        var finalKey = getFinalKey(key);
        setData.remove(finalKey);
        setExpireMap.remove(finalKey);
    }

    /**
     * 清理已过期的集合键（本地实现没有 Caffeine 的过期回调，读取前先按时间戳惰性判定）
     *
     * @param finalKey 最终键（已含租户前缀）
     */
    private void purgeExpiredSet(String finalKey) {
        var expire = setExpireMap.get(finalKey);
        if (expire == null || expire.getExpireSeconds() == null || expire.getExpireSeconds() <= 0) {
            return;
        }
        long elapsed = TimeUnit.MILLISECONDS.toSeconds(System.currentTimeMillis()
                - expire.getTime().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
        if (elapsed >= expire.getExpireSeconds()) {
            setData.remove(finalKey);
            setExpireMap.remove(finalKey);
        }
    }

    @Override
    public List<CacheValue<String>> getList(String pattern) {
        try {
            var result = new ArrayList<CacheValue<String>>();
            var prefix = tenantPrefix(pattern);
            var keys = keys(pattern);
            for (String key : keys) {
                var value = new CacheValue<String>();
                value.key = toBizKey(key, prefix);
                value.value = cache.getIfPresent(key);
                var cacheTime = keyExpireMap.get(key);
                if (cacheTime == null) {
                    value.ttl = -2L; // key已过期或不存在
                } else if (cacheTime.expireSeconds <= 0) {
                    value.ttl = cacheTime.expireSeconds;
                } else {
                    value.ttl = cacheTime.expireSeconds - TimeUnit.MILLISECONDS.toSeconds(System.currentTimeMillis() - cacheTime.time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
                }
                result.add(value);
            }
            return result;
        } catch (Throwable e) {
            log.error("==> 根据通配符查询匹配数据出错", e);
            throw e;
        }
    }

    @Override
    public <T> List<CacheValue<T>> getList(String pattern, Class<T> clz) {
        try {
            var result = new ArrayList<CacheValue<T>>();
            var prefix = tenantPrefix(pattern);
            var keys = keys(pattern);
            for (String key : keys) {
                var value = new CacheValue<T>();
                value.key = toBizKey(key, prefix);
                value.value = JsonUtils.deserialize(cache.getIfPresent(key), clz);
                var cacheTime = keyExpireMap.get(key);
                if (cacheTime == null) {
                    value.ttl = -2L;
                } else if (cacheTime.expireSeconds <= 0) {
                    value.ttl = cacheTime.expireSeconds;
                } else {
                    value.ttl = cacheTime.expireSeconds - TimeUnit.MILLISECONDS.toSeconds(System.currentTimeMillis() - cacheTime.time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
                }
                result.add(value);
            }
            return result;
        } catch (Throwable e) {
            log.error("==> 根据通配符查询匹配数据出错", e);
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

    // 通配符查询
    public Set<String> keys(String wildcardPattern) {
        if (keyBuckets.isEmpty()) {
            return Collections.emptySet();
        }
        String finalPattern = getFinalKey(wildcardPattern);
        var bucketKey = bucketOf(finalPattern);
        Collection<Set<String>> candidates;
        if (bucketKey.indexOf('*') >= 0 || bucketKey.indexOf('?') >= 0) {
            //首段带通配符时无法定位桶，退化为全量扫描（保持语义正确）
            candidates = keyBuckets.values();
        } else {
            var bucket = keyBuckets.get(bucketKey);
            if (bucket == null) {
                return Collections.emptySet();
            }
            candidates = List.of(bucket);
        }
        Pattern pattern = compilePattern(finalPattern);
        var result = new HashSet<String>();
        for (var bucket : candidates) {
            for (String key : bucket) {
                if (pattern.matcher(key).matches()) {
                    result.add(key);
                }
            }
        }
        return result;
    }

    /**
     * 取通配模式对应的正则，按模式缓存编译结果
     *
     * @param finalPattern 已含租户前缀的通配模式
     * @return 正则
     */
    private Pattern compilePattern(String finalPattern) {
        var cached = patternCache.get(finalPattern);
        if (cached != null) {
            return cached;
        }
        var pattern = Pattern.compile(convertWildcardToRegex(finalPattern));
        if (patternCache.size() >= PATTERN_CACHE_MAX) {
            patternCache.clear();
        }
        patternCache.put(finalPattern, pattern);
        return pattern;
    }

    // 辅助：通配符(*,?)转正则表达式
    protected String convertWildcardToRegex(String wildcard) {
        if (wildcard == null || wildcard.isEmpty()) {
            return "";
        }
        StringBuilder regex = new StringBuilder("^"); // 正则开头，匹配字符串起始
        for (char c : wildcard.toCharArray()) {
            switch (c) {
                // 1. 用户通配符替换：* → .*，? → .
                case '*':
                    regex.append(".*");
                    break;
                case '?':
                    regex.append(".");
                    break;
                // 2. 正则特殊字符转义（避免被正则引擎解析为特殊含义）
                case '\\':
                case '/':
                case '.':
                case '^':
                case '$':
                case '+':
                case '{':
                case '}':
                case '[':
                case ']':
                case '(':
                case ')':
                case '|':
                    regex.append("\\"); // 加反斜杠转义
                    regex.append(c);
                    break;
                // 3. 普通字符（字母、数字、冒号等）直接拼接
                default:
                    regex.append(c);
                    break;
            }
        }
        regex.append("$"); // 正则结尾，匹配字符串结束
        return regex.toString();
    }
}

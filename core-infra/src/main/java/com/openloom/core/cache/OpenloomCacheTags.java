package com.openloom.core.cache;

import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.service.cache.ICacheService;
import lombok.extern.slf4j.XSlf4j;

import java.lang.reflect.Type;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 缓存标签登记表：一个标签对应一个集合（Redis SET，本地部署为内存集合），
 * 成员格式为 {@code 业务缓存键::写入时返回值类型名}。
 * 类型名用于 {@link #update} 按标签更新时做泛型级严格比对，避免把缓存键改成另一种返回类型导致读取方反序列化失败。
 * <p>
 * 集合语义由 {@link ICacheService#setAdd}/{@link ICacheService#setMembers}/{@link ICacheService#setRemove}/
 * {@link ICacheService#setDelete} 提供，多节点并发登记不会再丢成员，因此不需要节点登记表、整表读改写、进程内互斥或分布式锁。
 * <p>
 * 失效与登记的并发由“世代号”兜底：{@link #remove} 先写入新的失效版本号，再读集合成员删除值键、删除集合；
 * {@link #add} 在登记前后各读一次版本号，发现版本变化说明登记期间标签被失效，立即撤回本次登记；
 * {@link #update} 同理，发现版本变化时删除本次写入的键，避免把已失效的缓存复活。
 * 版本号只保留一天，过期后退化为“从未失效过”，不影响正常登记。
 */
@XSlf4j
public final class OpenloomCacheTags {
    /**
     * 集合成员内业务键与类型名的分隔符（Java 类型名不含该字符序列，分隔安全）
     */
    private static final String TYPE_SEPARATOR = "::";

    /**
     * 标签失效版本号键后缀
     */
    private static final String EPOCH_SUFFIX = ":EPOCH";

    /**
     * 失效版本号保留时长（秒）：只需覆盖并发登记窗口，过期后按“从未失效过”处理
     */
    private static final int EPOCH_TTL_SECONDS = 86400;

    /**
     * 集合 TTL 相对值键 TTL 的倍数，保证集合晚于所有登记的值键过期
     */
    private static final int SET_TTL_FACTOR = 3;

    /**
     * 标签白名单：禁通配符、空格、逗号、模板占位符等字符
     */
    private static final Pattern TAG_PATTERN = Pattern.compile("^[A-Za-z0-9_.:\\-]+$");

    private OpenloomCacheTags() {
    }

    /**
     * 登记缓存键到指定标签，并延长集合 TTL
     *
     * @param cacheService 缓存服务
     * @param tag          缓存标签
     * @param key          业务缓存键原文
     * @param seconds      值键缓存秒数，小于或等于 0 时按默认秒数处理
     * @param typeName     值键写入时方法返回值的泛型类型名，可为空（为空时按标签更新将跳过该键）
     */
    public static void add(ICacheService cacheService, String tag, String key, int seconds, String typeName) {
        if (StringUtils.isEmpty(tag) || StringUtils.isEmpty(key) || !validTag(tag)) {
            return;
        }
        int maxSeconds = seconds > 0 ? seconds : OpenloomCacheExecutor.DEFAULT_SECONDS;
        String entry = key + TYPE_SEPARATOR + (typeName == null ? "" : typeName);
        String setKey = tagKey(tag);
        String epochBefore = currentEpoch(cacheService, tag);
        cacheService.setAdd(setKey, List.of(entry), setTtlSeconds(maxSeconds));
        String epochAfter = currentEpoch(cacheService, tag);
        if (!Objects.equals(epochBefore, epochAfter)) {
            //登记期间标签已被失效：本次登记的值属于失效窗口内的写入，撤回登记并删除值键
            log.debug("==> 缓存标签[{}]登记期间发生失效，撤回键[{}]的登记", tag, key);
            cacheService.remove(key);
            cacheService.setRemove(setKey, List.of(entry));
        }
    }

    /**
     * 按标签删除全部登记的值键，并删除集合
     *
     * @param cacheService 缓存服务
     * @param tag          缓存标签
     */
    public static void remove(ICacheService cacheService, String tag) {
        if (StringUtils.isEmpty(tag) || !validTag(tag)) {
            return;
        }
        String setKey = tagKey(tag);
        //先写失效版本号，使并发登记在登记后比对到版本变化并撤回，避免删表与登记互相覆盖
        cacheService.store(epochKey(tag), UUID.randomUUID().toString(), EPOCH_TTL_SECONDS);
        List<String> members = cacheService.setMembers(setKey);
        if (ListUtils.isEmpty(members)) {
            log.debug("==> 缓存标签[{}]没有登记成员，跳过失效", tag);
            cacheService.setDelete(setKey);
            return;
        }
        Set<String> keys = new LinkedHashSet<>();
        for (String item : members) {
            String bizKey = entryKey(item);
            if (bizKey != null) {
                keys.add(bizKey);
            }
        }
        if (!keys.isEmpty()) {
            cacheService.removeKeys(keys);
        }
        cacheService.setDelete(setKey);
    }

    /**
     * 按标签更新已存在的缓存值，不新增缓存
     * <p>
     * 逐键比对登记时的返回值类型名与本次更新类型，类型不一致时告警并跳过该键；
     * 值为 null 时删除已登记的缓存键；各键 TTL 统一覆盖为本次声明的秒数。
     * 更新期间标签被失效时删除本次写入的键，避免把已删除的缓存复活。
     *
     * @param cacheService 缓存服务
     * @param tag          缓存标签
     * @param value        新的缓存值，为 null 时删除已登记的缓存键
     * @param seconds      缓存秒数，小于或等于 0 时按默认秒数处理
     * @param type         本次更新的返回值泛型类型，用于与登记类型名严格比对
     */
    public static void update(ICacheService cacheService, String tag, Object value, int seconds, Type type) {
        if (StringUtils.isEmpty(tag) || !validTag(tag)) {
            return;
        }
        int ttl = seconds > 0 ? seconds : OpenloomCacheExecutor.DEFAULT_SECONDS;
        String epochBefore = currentEpoch(cacheService, tag);
        List<String> members = cacheService.setMembers(tagKey(tag));
        if (ListUtils.isEmpty(members)) {
            log.debug("==> 缓存标签[{}]没有登记成员，跳过更新", tag);
            return;
        }
        String updateTypeName = type == null ? null : type.getTypeName();
        Set<String> written = new LinkedHashSet<>();

        for (String item : members) {
            String bizKey = entryKey(item);
            if (bizKey == null) {
                continue;
            }
            if (value == null) {
                cacheService.remove(bizKey);
                continue;
            }
            String registered = entryTypeName(item);
            if (updateTypeName != null && updateTypeName.equals(registered)) {
                cacheService.store(bizKey, value, ttl);
                written.add(bizKey);
            } else {
                log.warn("==> 缓存标签[{}]下键[{}]登记类型[{}]与更新类型[{}]不一致，跳过更新",
                        tag, bizKey, registered, updateTypeName);
            }
        }

        if (!written.isEmpty() && !Objects.equals(epochBefore, currentEpoch(cacheService, tag))) {
            //更新期间标签已被失效：撤回本次写入，避免已失效的键被复活
            log.debug("==> 缓存标签[{}]更新期间发生失效，撤回{}个键的写入", tag, written.size());
            cacheService.removeKeys(written);
        }
    }

    /**
     * 读取标签当前的失效版本号，未失效过（或已过保留期）时为 null
     *
     * @param cacheService 缓存服务
     * @param tag          缓存标签
     * @return 版本号
     */
    private static String currentEpoch(ICacheService cacheService, String tag) {
        try {
            String epoch = cacheService.getString(epochKey(tag));
            return StringUtils.isEmpty(epoch) ? null : epoch;
        } catch (Throwable e) {
            log.warn("==> 读取缓存标签[{}]失效版本号失败，按无失效处理", tag, e);
            return null;
        }
    }

    /**
     * 标签失效版本号键
     *
     * @param tag 缓存标签
     * @return 版本号键
     */
    private static String epochKey(String tag) {
        return tagKey(tag) + EPOCH_SUFFIX;
    }

    /**
     * 校验标签是否在白名单内，不合法时告警
     *
     * @param tag 缓存标签
     * @return 是否合法
     */
    private static boolean validTag(String tag) {
        if (!TAG_PATTERN.matcher(tag).matches()) {
            log.warn("==> 缓存标签[{}]包含非法字符，已跳过该标签操作", tag);
            return false;
        }
        return true;
    }

    /**
     * 生成标签集合键（保持标签原文大小写）
     *
     * @param tag 缓存标签
     * @return 集合键
     */
    private static String tagKey(String tag) {
        return "@" + tag;
    }

    /**
     * 集合 TTL：值键 TTL 的 3 倍，保证集合晚于所有登记的值键过期
     *
     * @param maxSeconds 值键最长缓存秒数
     * @return 集合保留秒数
     */
    private static int setTtlSeconds(int maxSeconds) {
        long ttl = (long) maxSeconds * SET_TTL_FACTOR;
        return (int) Math.min(Math.max(ttl, 1L), Integer.MAX_VALUE);
    }

    /**
     * 取集合成员中的业务键，无类型分隔符的脏成员返回 null
     *
     * @param item 集合成员
     * @return 业务缓存键原文，成员无分隔符时为 null
     */
    private static String entryKey(String item) {
        int index = item.indexOf(TYPE_SEPARATOR);
        return index < 0 ? null : item.substring(0, index);
    }

    /**
     * 取集合成员中的类型名
     *
     * @param item 集合成员
     * @return 类型名，成员无分隔符时为空串
     */
    private static String entryTypeName(String item) {
        int index = item.indexOf(TYPE_SEPARATOR);
        return index < 0 ? "" : item.substring(index + TYPE_SEPARATOR.length());
    }
}

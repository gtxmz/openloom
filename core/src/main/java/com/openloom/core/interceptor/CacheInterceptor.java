package com.openloom.core.interceptor;

import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CachePut;
import com.openloom.common.annotation.CacheRemove;
import com.openloom.common.utils.BeanUtils;
import com.openloom.common.utils.HashUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.cache.OpenloomCacheExecutor;
import com.openloom.core.service.cache.ICacheService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.core.aspect.Invocation;
import org.noear.solon.core.aspect.MethodInterceptor;
import org.noear.solon.core.util.SnelUtil;

import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.util.Arrays;
import java.util.Map;

/**
 * {@link Cache} 注解的拦截实现：先读缓存，未命中执行方法并按注解回填值与标签。
 */
@XSlf4j
public class CacheInterceptor implements MethodInterceptor {
    /**
     * null 参数的序列化哨兵串，与字符串 "null" 的哈希区分
     */
    private static final String NULL_VALUE_MARK = "\u0000NULL\u0000";

    private volatile ICacheService cacheService;
    private volatile boolean warned;

    public CacheInterceptor() {
        BeanUtils.getBeanAsync(ICacheService.class, service -> cacheService = service);
    }

    @Override
    public Object doIntercept(Invocation inv) throws Throwable {
        if (!inv.context().app().enableCaching()) {
            return inv.invoke();
        }
        Cache anno = inv.getMethodAnnotation(Cache.class);
        if (anno == null) {
            return inv.invoke();
        }
        CacheAnnotationChecker.warnIfMixed(inv, "Cache", CachePut.class, CacheRemove.class);
        ICacheService service = cacheService;
        if (service == null) {
            warnServiceNotReady();
            return inv.invoke();
        }

        String key = StringUtils.isEmpty(anno.key()) ? buildKey(inv) : SnelUtil.evalTmpl(anno.key(), inv);
        String tags = StringUtils.isNotEmpty(anno.tags()) ? SnelUtil.evalTmpl(anno.tags(), inv) : "";
        Type type = inv.method().getGenericReturnType();
        if (type == null) {
            type = inv.method().getReturnType();
        }
        return OpenloomCacheExecutor.cache(service, key, type, anno.seconds(), tags, inv::invoke);
    }

    /**
     * 注解未指定 key 时按类名、方法名、参数类型与入参生成缓存键。
     * 每个参数取 {@code 参数名:md5(序列化值)|} 拼接，md5 定长输出消除原始字符串直接拼接的定界歧义。
     *
     * @param inv 拦截上下文
     * @return 缓存键
     */
    private String buildKey(Invocation inv) {
        return buildKey(inv.method().getMethod(), inv.argsAsMap());
    }

    /**
     * 按类名、方法名、参数类型与入参生成缓存键。
     * 每个参数取 {@code 参数名:md5(序列化值)|} 拼接，md5 定长输出消除原始字符串直接拼接的定界歧义。
     *
     * @param method 方法
     * @param args   参数名到参数值的映射（保持声明顺序）
     * @return 缓存键
     */
    static String buildKey(Method method, Map<String, Object> args) {
        StringBuilder builder = new StringBuilder();
        builder.append(method.getDeclaringClass().getName()).append(":")
                .append(method.getName()).append(":")
                .append(Arrays.toString(method.getParameterTypes())).append(":");
        args.forEach((name, value) ->
                builder.append(name).append(":").append(HashUtils.md5(serializeValue(value))).append("|"));
        return HashUtils.md5(builder.toString());
    }

    /**
     * 序列化参数值用于生成缓存键：null 用独立哨兵串，数组用内容展开（避免身份哈希导致永不命中），其余用 toString
     *
     * @param value 参数值
     * @return 序列化文本
     */
    private static String serializeValue(Object value) {
        if (value == null) {
            return NULL_VALUE_MARK;
        }
        if (value instanceof Object[] objects) {
            return Arrays.deepToString(objects);
        }
        if (value.getClass().isArray()) {
            int length = Array.getLength(value);
            Object[] boxed = new Object[length];
            for (int i = 0; i < length; i++) {
                boxed[i] = Array.get(value, i);
            }
            return Arrays.deepToString(boxed);
        }
        return String.valueOf(value);
    }

    /**
     * 缓存服务尚未就绪时告警一次，随后放行
     */
    private void warnServiceNotReady() {
        if (!warned) {
            warned = true;
            log.warn("==> 缓存服务尚未就绪，@Cache 暂不生效");
        }
    }
}

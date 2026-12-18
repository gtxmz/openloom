package com.openloom.core.interceptor;

import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.core.aspect.Invocation;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 缓存注解互挂检测：同一方法同时挂多个缓存注解时按方法签名告警一次。
 * <p>
 * 拦截器注册顺序为 Remove(110)、Put(110)、Cache(111)，Solon 按 index 升序排列后先进后出执行，
 * 混挂时回填序与执行序相反（Cache 回填先于 Put 更新、Put 回填先于 Remove 清理），新值可能被后续清理删除，属禁止用法。
 */
@XSlf4j
final class CacheAnnotationChecker {
    /**
     * 已告警的方法签名集合，保证每个方法只告警一次
     */
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

    private CacheAnnotationChecker() {
    }

    /**
     * 检测方法是否同时挂有其他缓存注解，混挂时告警一次
     *
     * @param inv      拦截上下文
     * @param selfName 当前注解名，用于告警文案
     * @param other1   另一缓存注解
     * @param other2   另一缓存注解
     */
    static void warnIfMixed(Invocation inv, String selfName, Class<? extends Annotation> other1,
                            Class<? extends Annotation> other2) {
        if (inv.getMethodAnnotation(other1) == null && inv.getMethodAnnotation(other2) == null) {
            return;
        }
        Method method = inv.method().getMethod();
        String signature = method.getDeclaringClass().getName() + "#" + method.getName()
                + Arrays.toString(method.getParameterTypes());
        if (WARNED.add(signature)) {
            log.warn("==> 方法[{}]同时挂有多个缓存注解(含{})，回填序与执行序相反可能导致新值被删除，请拆分到不同方法",
                    signature, selfName);
        }
    }
}

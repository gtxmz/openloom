package com.openloom.core.support;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * 无容器单测实例装配工具：绕过目标类构造器直接分配实例。
 *
 * <p>{@code BaseService} 子类的构造器经容器数据源初始化，单测环境无容器必然失败，
 * 该工具以反射调用 JDK 内部的 {@code sun.misc.Unsafe#allocateInstance} 绕过构造器。</p>
 *
 * <p>此处刻意不在源码级 import 内部 API：直接引用会使每个使用点都产生
 * "内部专用 API 可能被移除"的编译警告，且该警告在 Lombok 注解处理器参与时无法通过编译参数抑制。</p>
 */
public final class UnsafeAllocator {

    /**
     * Unsafe 单例（反射持有，避免源码级引用内部 API）
     */
    private static final Object UNSAFE;

    /**
     * {@code Unsafe#allocateInstance(Class)} 方法句柄
     */
    private static final Method ALLOCATE_INSTANCE;

    static {
        try {
            Class<?> unsafeType = Class.forName("sun.misc.Unsafe");
            Field theUnsafe = unsafeType.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            UNSAFE = theUnsafe.get(null);
            ALLOCATE_INSTANCE = unsafeType.getMethod("allocateInstance", Class.class);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("无法初始化实例分配器", e);
        }
    }

    /**
     * 禁止实例化：纯静态工具类
     */
    private UnsafeAllocator() {
    }

    /**
     * 绕过构造器分配实例。
     *
     * @param type 目标类型
     * @param <T>  目标类型参数
     * @return 未经构造器初始化、字段均为默认值的实例
     * @throws IllegalStateException 反射调用失败时抛出
     */
    public static <T> T allocate(Class<T> type) {
        try {
            return type.cast(ALLOCATE_INSTANCE.invoke(UNSAFE, type));
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new IllegalStateException("无法绕过构造器分配实例：" + type.getName(), e);
        }
    }
}

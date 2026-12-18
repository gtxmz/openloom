package com.openloom.common.utils;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.BusinessException;
import org.jetbrains.annotations.Contract;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * 断言工具类，用于校验参数是否合法
 */
public class AssertUtils {
    /**
     * 断言给定的对象为null
     *
     * @param obj 对象
     * @param msg 断言不成立时抛出的错误信息
     */
    @Contract("!null,_ -> fail")
    public static void isNull(@Nullable Object obj, @NonNull String msg) {
        if (obj != null) {
            throw new ArgumentException(msg);
        }
    }

    /**
     * 断言给定的对象为null
     *
     * @param obj 对象
     * @param e   断言不成立时需要抛出的异常
     */
    @Contract("!null,_ -> fail")
    public static void isNull(@Nullable Object obj, @NonNull BusinessException e) {
        if (obj != null) {
            throw e;
        }
    }

    /**
     * 断言给定的对象不为null
     *
     * @param obj 对象
     * @param msg 断言不成立时抛出的错误信息
     */
    @Contract("null,_ -> fail")
    public static void notNull(@Nullable Object obj, @NonNull String msg) {
        if (obj == null) {
            throw new ArgumentException(msg);
        }
    }

    /**
     * 断言给定的对象不为null
     *
     * @param obj 对象
     * @param e   断言不成立时需要抛出的异常
     */
    @Contract("null,_ -> fail")
    public static void notNull(@Nullable Object obj, @NonNull BusinessException e) {
        if (obj == null) {
            throw e;
        }
    }

    /**
     * 断言给定的字符串为空
     *
     * @param str 字符串
     * @param msg 断言不成立时抛出的错误信息
     */
    public static void isEmpty(@Nullable CharSequence str, @NonNull String msg) {
        if (StringUtils.isNotEmpty(str)) {
            throw new ArgumentException(msg);
        }
    }

    /**
     * 断言给定的字符串为空
     *
     * @param str 字符串
     * @param e   断言不成立时抛出的异常
     */
    public static void isEmpty(@Nullable CharSequence str, @NonNull BusinessException e) {
        if (StringUtils.isNotEmpty(str)) {
            throw e;
        }
    }

    /**
     * 断言给定的数组为空
     *
     * @param objs 数组
     * @param msg  断言不成立时抛出的错误信息
     */
    public static void isEmpty(@Nullable Object[] objs, @NonNull String msg) {
        if (ListUtils.isNotEmpty(objs)) {
            throw new ArgumentException(msg);
        }
    }

    /**
     * 断言给定的数组为空
     *
     * @param objs 数组
     * @param e    断言不成立时抛出的异常
     */
    public static void isEmpty(@Nullable Object[] objs, @NonNull BusinessException e) {
        if (ListUtils.isNotEmpty(objs)) {
            throw e;
        }
    }

    /**
     * 断言给定的可迭代对象为空
     *
     * @param iterable 可迭代对象
     * @param msg      断言不成立时抛出的错误信息
     */
    public static void isEmpty(@Nullable Iterable<?> iterable, @NonNull String msg) {
        if (ListUtils.isNotEmpty(iterable)) {
            throw new ArgumentException(msg);
        }
    }

    /**
     * 断言给定的可迭代对象为空
     *
     * @param iterable 可迭代对象
     * @param e        断言不成立时抛出的异常
     */
    public static void isEmpty(@Nullable Iterable<?> iterable, @NonNull BusinessException e) {
        if (ListUtils.isNotEmpty(iterable)) {
            throw e;
        }
    }

    /**
     * 断言给定的字符串不为空
     *
     * @param str 字符串
     * @param msg 断言不成立时抛出的错误信息
     */
    @Contract("null,_ -> fail")
    public static void notEmpty(@Nullable CharSequence str, @NonNull String msg) {
        if (StringUtils.isEmpty(str)) {
            throw new ArgumentException(msg);
        }
    }

    /**
     * 断言给定的数组不为空
     *
     * @param objs 数组
     * @param msg  断言不成立时抛出的错误信息
     */
    @Contract("null,_ -> fail")
    public static void notEmpty(@Nullable Object[] objs, @NonNull String msg) {
        if (objs == null || objs.length == 0) {
            throw new ArgumentException(msg);
        }
    }

    /**
     * 断言给定的数组不为空
     *
     * @param objs 数组
     * @param e    断言不成立时抛出的异常
     */
    @Contract("null,_ -> fail")
    public static void notEmpty(@Nullable Object[] objs, @NonNull BusinessException e) {
        if (objs == null || objs.length == 0) {
            throw e;
        }
    }

    /**
     * 断言给定的可迭代对象不为空
     *
     * @param iterable 可迭代对象
     * @param msg      断言不成立时抛出的错误信息
     */
    @Contract("null,_ -> fail")
    public static void notEmpty(@Nullable Iterable<?> iterable, @NonNull String msg) {
        if (iterable == null || !iterable.iterator().hasNext()) {
            throw new ArgumentException(msg);
        }
    }

    /**
     * 断言给定的可迭代对象不为空
     *
     * @param iterable 可迭代对象
     * @param e        断言不成立时抛出的异常
     */
    @Contract("null,_ -> fail")
    public static void notEmpty(@Nullable Iterable<?> iterable, @NonNull BusinessException e) {
        if (iterable == null || !iterable.iterator().hasNext()) {
            throw e;
        }
    }

    /**
     * 断言给定的条件成立
     *
     * @param condition 条件
     * @param msg       断言不成立时抛出的错误信息
     */
    @Contract("false,_ -> fail")
    public static void isTrue(boolean condition, @NonNull String msg) {
        isTrue(condition, new ArgumentException(msg));
    }

    /**
     * 断言给定的条件成立
     *
     * @param condition 条件
     * @param e         条件不成立时需要抛出的异常
     */
    @Contract("false,_ -> fail")
    public static void isTrue(boolean condition, @NonNull BusinessException e) {
        if (!condition) {
            throw e;
        }
    }

    /**
     * 断言给定的条件不成立
     *
     * @param condition 条件
     * @param msg       断言不成立时抛出的错误信息
     */
    @Contract("true,_ -> fail")
    public static void isFalse(boolean condition, @NonNull String msg) {
        isFalse(condition, new ArgumentException(msg));
    }

    /**
     * 断言给定的条件成立
     *
     * @param condition 条件
     * @param e         条件不成立时需要抛出的异常
     */
    @Contract("true,_ -> fail")
    public static void isFalse(boolean condition, @NonNull BusinessException e) {
        if (condition) {
            throw e;
        }
    }
}

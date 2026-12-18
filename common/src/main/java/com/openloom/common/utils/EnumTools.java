package com.openloom.common.utils;

import com.openloom.common.domain.CodeEnum;
import org.jetbrains.annotations.Contract;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class EnumTools {

    /**
     * 枚举常量数组缓存：getEnumConstants 每次调用都会克隆数组，缓存后按声明顺序直接遍历
     */
    private static final Map<Class<?>, Object> ENUM_CONSTANTS = new ConcurrentHashMap<>();

    /**
     * 取枚举常量数组（按类缓存，声明顺序与 Class#getEnumConstants 一致）
     *
     * @param enumClass 枚举类
     * @param <T>       枚举类型
     * @return 枚举常量数组
     */
    @SuppressWarnings("unchecked")
    private static <T extends Enum<T>> T[] enumConstants(Class<T> enumClass) {
        return (T[]) ENUM_CONSTANTS.computeIfAbsent(enumClass, Class::getEnumConstants);
    }

    /**
     * 忽略大小写的枚举值获取
     *
     * @param enumClass 枚举类
     * @param name      枚举值
     * @param <T>       枚举类型
     * @return 枚举值
     */
    @Contract(value = "_,null->null", pure = true)
    public static <T extends Enum<T>> T valueOfIgnoreCase(@NonNull Class<T> enumClass, @Nullable String name) {
        if (name == null || name.trim().isEmpty()) {
            return null;
        }
        name = name.trim();
        // 遍历枚举常量
        for (T constant : enumConstants(enumClass)) {
            if (constant.name().equalsIgnoreCase(name)) {
                return constant;
            }
        }
        return null;
    }

    /**
     * 枚举转数字（适配所有实现CodeEnum的枚举）
     *
     * @param enumObj 枚举实例（可为null）
     * @param <T>     数字类型
     * @return 枚举对应的数字编码，枚举为null则返回null
     */
    @Contract(value = "null->null", pure = true)
    public static <T extends Number> T enumToCode(CodeEnum<T> enumObj) {
        return Optional.ofNullable(enumObj)
                .map(CodeEnum::getCode)
                .orElse(null);
    }

    /**
     * 数字转枚举（适配所有实现CodeEnum的枚举）
     *
     * @param code      数字编码（可为null）
     * @param enumClass 目标枚举类
     * @param <T>       数字类型
     * @param <E>       枚举类型
     * @return 匹配的枚举实例；无匹配/参数非法则返回null（也可根据需求抛异常）
     */
    @Contract(value = "_,null->null;null,_->null", pure = true)
    public static <T extends Number, E extends Enum<E> & CodeEnum<T>> E codeToEnum(T code, Class<E> enumClass) {
        if (code == null || enumClass == null) {
            return null;
        }
        for (E enumConstant : enumConstants(enumClass)) {
            T enumCode = enumConstant.getCode();
            if (enumCode == null) {
                continue;
            }
            if (enumCode.equals(code)) {
                return enumConstant;
            }
        }
        return null;
    }
}

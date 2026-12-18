package com.openloom.common.utils;

import com.openloom.common.constant.CharsetKit;
import lombok.extern.slf4j.XSlf4j;
import org.jetbrains.annotations.Contract;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 类型转换器
 */
@XSlf4j
public class Convert {
    /**
     * 转换为字符串
     * 如果给定的值为null，或者转换失败，返回默认值
     * 转换失败不会报错
     *
     * @param value        被转换的值
     * @param defaultValue 转换错误时的默认值
     * @return 结果
     */
    @Nullable
    public static String toStr(Object value, String defaultValue) {
        if (null == value) {
            return defaultValue;
        }
        if (value instanceof String) {
            return (String) value;
        }
        return value.toString();
    }

    /**
     * 转换为字符串
     * 如果给定的值为null，或者转换失败，返回默认值null
     * 转换失败不会报错
     *
     * @param value 被转换的值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null -> null", pure = true)
    public static String toStr(@Nullable Object value) {
        return toStr(value, null);
    }

    @Nullable
    @Contract(value = "null,_,_ -> null", pure = true)
    public static List<?> toList(@Nullable Object value, @NonNull Class<?> clzz, @Nullable String regex) {
        if (value == null) {
            return null;
        }
        String strVal = toStr(value);
        if (StringUtils.isEmpty(strVal)) {
            return null;
        }
        if (StringUtils.isEmpty(regex)) {
            regex = ",";
        }
        try {
            var jsonObj = JsonUtils.deserialize(strVal);
            if (jsonObj instanceof ArrayList) {
                return (ArrayList<?>) jsonObj;
            } else {
                String[] strs = strVal.split(regex);
                var result = new ArrayList<>();
                for (String str : strs) {
                    //切分后的各段先去除首尾空白再解析
                    str = str.trim();
                    Object obj;
                    if (clzz.equals(Long.class)) {
                        obj = Long.parseLong(str);
                    } else if (clzz.equals(Integer.class)) {
                        obj = Integer.parseInt(str);
                    } else if (clzz.equals(String.class)) {
                        obj = str;
                    } else if (clzz.equals(BigDecimal.class)) {
                        obj = new BigDecimal(str);
                    } else {
                        log.error("不支持的转换的类型：{}", clzz.getName());
                        return null;
                    }
                    result.add(obj);
                }
                return result;
            }
        } catch (Throwable e) {
            log.warn("toList转换失败: {}", strVal, e);
        }
        return null;
    }

    /**
     * 转换为字符
     * 如果给定的值为null，或者转换失败，返回默认值
     * 转换失败不会报错
     *
     * @param value        被转换的值
     * @param defaultValue 转换错误时的默认值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null,null -> null", pure = true)
    public static Character toChar(@Nullable Object value, @Nullable Character defaultValue) {
        if (null == value) {
            return defaultValue;
        }
        if (value instanceof Character) {
            return (Character) value;
        }

        final var valueStr = toStr(value, null);
        return StringUtils.isEmpty(valueStr) ? defaultValue : Character.valueOf(valueStr.charAt(0));
    }

    /**
     * 转换为字符
     * 如果给定的值为null，或者转换失败，返回默认值null
     * 转换失败不会报错
     *
     * @param value 被转换的值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null -> null", pure = true)
    public static Character toChar(@Nullable Object value) {
        return toChar(value, null);
    }

    /**
     * 转换为byte
     * 如果给定的值为null，或者转换失败，返回默认值
     * 转换失败不会报错
     *
     * @param value        被转换的值
     * @param defaultValue 转换错误时的默认值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null,null -> null", pure = true)
    public static Byte toByte(@Nullable Object value, @Nullable Byte defaultValue) {
        switch (value) {
            case null -> {
                return defaultValue;
            }
            case Byte b -> {
                return b;
            }
            case Number number -> {
                return number.byteValue();
            }
            default -> {
            }
        }
        final var valueStr = toStr(value, null);
        if (StringUtils.isEmpty(valueStr)) {
            return defaultValue;
        }
        try {
            return Byte.parseByte(valueStr);
        } catch (Throwable e) {
            return defaultValue;
        }
    }

    /**
     * 转换为byte
     * 如果给定的值为null，或者转换失败，返回默认值null
     * 转换失败不会报错
     *
     * @param value 被转换的值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null -> null", pure = true)
    public static Byte toByte(@Nullable Object value) {
        return toByte(value, null);
    }

    /**
     * 转换为Short
     * 如果给定的值为null，或者转换失败，返回默认值
     * 转换失败不会报错
     *
     * @param value        被转换的值
     * @param defaultValue 转换错误时的默认值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null,null -> null", pure = true)
    public static Short toShort(@Nullable Object value, @Nullable Short defaultValue) {
        switch (value) {
            case null -> {
                return defaultValue;
            }
            case Short i -> {
                return i;
            }
            case Number number -> {
                return number.shortValue();
            }
            default -> {
            }
        }
        final var valueStr = toStr(value, null);
        if (StringUtils.isEmpty(valueStr)) {
            return defaultValue;
        }
        try {
            return Short.parseShort(valueStr.trim());
        } catch (Throwable e) {
            return defaultValue;
        }
    }

    /**
     * 转换为Short
     * 如果给定的值为null，或者转换失败，返回默认值null
     * 转换失败不会报错
     *
     * @param value 被转换的值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null -> null", pure = true)
    public static Short toShort(@Nullable Object value) {
        return toShort(value, null);
    }

    /**
     * 转换为Number
     * 如果给定的值为空，或者转换失败，返回默认值
     * 转换失败不会报错
     *
     * @param value        被转换的值
     * @param defaultValue 转换错误时的默认值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null,null -> null", pure = true)
    public static Number toNumber(@Nullable Object value, @Nullable Number defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Number) {
            return (Number) value;
        }
        final var valueStr = toStr(value, null);
        if (StringUtils.isEmpty(valueStr)) {
            return defaultValue;
        }
        try {
            return NumberFormat.getInstance().parse(valueStr);
        } catch (Throwable e) {
            return defaultValue;
        }
    }

    /**
     * 转换为Number
     * 如果给定的值为空，或者转换失败，返回默认值null
     * 转换失败不会报错
     *
     * @param value 被转换的值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null -> null", pure = true)
    public static Number toNumber(@Nullable Object value) {
        return toNumber(value, null);
    }

    /**
     * 转换为int
     * 如果给定的值为空，或者转换失败，返回默认值
     * 转换失败不会报错
     *
     * @param value        被转换的值
     * @param defaultValue 转换错误时的默认值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null,null -> null", pure = true)
    public static Integer toInt(@Nullable Object value, @Nullable Integer defaultValue) {
        switch (value) {
            case null -> {
                return defaultValue;
            }
            case Integer i -> {
                return i;
            }
            case Number number -> {
                return number.intValue();
            }
            default -> {
            }
        }
        final var valueStr = toStr(value, null);
        if (StringUtils.isEmpty(valueStr)) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(valueStr.trim());
        } catch (Throwable e) {
            return defaultValue;
        }
    }

    /**
     * 转换为int
     * 如果给定的值为null，或者转换失败，返回默认值null
     * 转换失败不会报错
     *
     * @param value 被转换的值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null -> null", pure = true)
    public static Integer toInt(@Nullable Object value) {
        return toInt(value, null);
    }

    /**
     * 转换为Integer数组
     *
     * @param str 被转换的值
     * @return 结果
     */
    @NonNull
    public static Integer[] toIntArray(@Nullable String str) {
        return toIntArray(",", str);
    }

    /**
     * 转换为Long数组
     *
     * @param str 被转换的值
     * @return 结果
     */
    @NonNull
    public static Long[] toLongArray(@Nullable String str) {
        return toLongArray(",", str);
    }

    /**
     * 转换为Integer数组
     *
     * @param split 分隔符
     * @param str   被转换的值
     * @return 结果
     */
    @NonNull
    public static Integer[] toIntArray(@NonNull String split, @Nullable String str) {
        if (StringUtils.isEmpty(str)) {
            return new Integer[]{};
        }
        var arr = str.split(split);
        final var ints = new Integer[arr.length];
        for (int i = 0; i < arr.length; i++) {
            final var v = toInt(arr[i], 0);
            ints[i] = v;
        }
        return ints;
    }

    /**
     * 转换为Long数组
     *
     * @param split 分隔符
     * @param str   被转换的值
     * @return 结果
     */
    @NonNull
    public static Long[] toLongArray(@NonNull String split, @Nullable String str) {
        if (StringUtils.isEmpty(str)) {
            return new Long[]{};
        }
        var arr = str.split(split);
        final var longs = new Long[arr.length];
        for (int i = 0; i < arr.length; i++) {
            final var v = toLong(arr[i], null);
            longs[i] = v;
        }
        return longs;
    }

    /**
     * 转换为String数组
     *
     * @param str 被转换的值
     * @return 结果
     */
    @NonNull
    public static String[] toStrArray(@Nullable String str) {
        return toStrArray(",", str);
    }

    /**
     * 转换为String数组
     *
     * @param split 分隔符
     * @param str   被转换的值
     * @return 结果
     */
    @NonNull
    public static String[] toStrArray(@NonNull String split, @Nullable String str) {
        if (StringUtils.isEmpty(str)) {
            return new String[]{};
        }
        if (StringUtils.isEmpty(split)) {
            return new String[]{str};
        }
        return str.split(split);
    }

    /**
     * 转换为long
     * 如果给定的值为空，或者转换失败，返回默认值
     * 转换失败不会报错
     *
     * @param value        被转换的值
     * @param defaultValue 转换错误时的默认值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null,null -> null", pure = true)
    public static Long toLong(@Nullable Object value, @Nullable Long defaultValue) {
        switch (value) {
            case null -> {
                return defaultValue;
            }
            case Long l -> {
                return l;
            }
            case Number number -> {
                return number.longValue();
            }
            default -> {
            }
        }
        final var valueStr = toStr(value, null);
        if (StringUtils.isEmpty(valueStr)) {
            return defaultValue;
        }
        try {
            return new BigDecimal(valueStr.trim()).longValue();
        } catch (Throwable e) {
            return defaultValue;
        }
    }

    /**
     * 转换为long
     * 如果给定的值为null，或者转换失败，返回默认值null
     * 转换失败不会报错
     *
     * @param value 被转换的值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null -> null", pure = true)
    public static Long toLong(@Nullable Object value) {
        return toLong(value, null);
    }

    /**
     * 转换为double
     * 如果给定的值为空，或者转换失败，返回默认值
     * 转换失败不会报错
     *
     * @param value        被转换的值
     * @param defaultValue 转换错误时的默认值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null,null -> null", pure = true)
    public static Double toDouble(@Nullable Object value, @Nullable Double defaultValue) {
        switch (value) {
            case null -> {
                return defaultValue;
            }
            case Double v -> {
                return v;
            }
            case Number number -> {
                return number.doubleValue();
            }
            default -> {
            }
        }
        final var valueStr = toStr(value, null);
        if (StringUtils.isEmpty(valueStr)) {
            return defaultValue;
        }
        try {
            return new BigDecimal(valueStr.trim()).doubleValue();
        } catch (Throwable e) {
            return defaultValue;
        }
    }

    /**
     * 转换为double
     * 如果给定的值为空，或者转换失败，返回默认值null
     * 转换失败不会报错
     *
     * @param value 被转换的值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null -> null", pure = true)
    public static Double toDouble(@Nullable Object value) {
        return toDouble(value, null);
    }

    /**
     * 转换为Float
     * 如果给定的值为空，或者转换失败，返回默认值
     * 转换失败不会报错
     *
     * @param value        被转换的值
     * @param defaultValue 转换错误时的默认值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null,null -> null", pure = true)
    public static Float toFloat(@Nullable Object value, @Nullable Float defaultValue) {
        switch (value) {
            case null -> {
                return defaultValue;
            }
            case Float v -> {
                return v;
            }
            case Number number -> {
                return number.floatValue();
            }
            default -> {
            }
        }
        final var valueStr = toStr(value, null);
        if (StringUtils.isEmpty(valueStr)) {
            return defaultValue;
        }
        try {
            return Float.parseFloat(valueStr.trim());
        } catch (Throwable e) {
            return defaultValue;
        }
    }

    /**
     * 转换为Float
     * 如果给定的值为空，或者转换失败，返回默认值null
     * 转换失败不会报错
     *
     * @param value 被转换的值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null -> null", pure = true)
    public static Float toFloat(@Nullable Object value) {
        return toFloat(value, null);
    }

    /**
     * 转换为boolean
     * String支持的值为：true、false、yes、ok、no，1,0 如果给定的值为空，或者转换失败，返回默认值
     * 转换失败不会报错
     *
     * @param value        被转换的值
     * @param defaultValue 转换错误时的默认值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null,null -> null", pure = true)
    public static Boolean toBool(@Nullable Object value, @Nullable Boolean defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        var valueStr = toStr(value, null);
        if (StringUtils.isEmpty(valueStr)) {
            return defaultValue;
        }
        valueStr = valueStr.trim().toLowerCase();
        return switch (valueStr) {
            case "true", "yes", "ok", "1" -> true;
            case "false", "no", "0" -> false;
            default -> defaultValue;
        };
    }

    /**
     * 转换为boolean
     * 如果给定的值为空，或者转换失败，返回默认值null
     * 转换失败不会报错
     *
     * @param value 被转换的值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null -> null", pure = true)
    public static Boolean toBool(@Nullable Object value) {
        return toBool(value, null);
    }

    /**
     * 转换为Enum对象
     * 如果给定的值为空，或者转换失败，返回默认值
     *
     * @param clazz        Enum的Class
     * @param value        值
     * @param defaultValue 默认值
     * @return Enum
     */
    @SuppressWarnings("unchecked")
    @Nullable
    @Contract(value = "_,null,null -> null", pure = true)
    public static <T extends Enum<T>> T toEnum(@NonNull Class<T> clazz, @Nullable Object value, @Nullable T defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        if (clazz.isAssignableFrom(value.getClass())) {
            return (T) value;
        }
        final var valueStr = toStr(value, null);
        if (StringUtils.isEmpty(valueStr)) {
            return defaultValue;
        }
        try {
            return Enum.valueOf(clazz, valueStr);
        } catch (Throwable e) {
            return defaultValue;
        }
    }

    /**
     * 转换为Enum对象
     * 如果给定的值为空，或者转换失败，返回默认值null
     *
     * @param clazz Enum的Class
     * @param value 值
     * @return Enum
     */
    @Nullable
    @Contract(value = "_,null -> null", pure = true)
    public static <T extends Enum<T>> T toEnum(@NonNull Class<T> clazz, @Nullable Object value) {
        return toEnum(clazz, value, null);
    }

    /**
     * 转换为BigInteger
     * 如果给定的值为空，或者转换失败，返回默认值
     * 转换失败不会报错
     *
     * @param value        被转换的值
     * @param defaultValue 转换错误时的默认值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null,null -> null", pure = true)
    public static BigInteger toBigInteger(@Nullable Object value, @Nullable BigInteger defaultValue) {
        switch (value) {
            case null -> {
                return defaultValue;
            }
            case BigInteger bigInteger -> {
                return bigInteger;
            }
            case Long l -> {
                return BigInteger.valueOf(l);
            }
            default -> {
            }
        }
        final var valueStr = toStr(value, null);
        if (StringUtils.isEmpty(valueStr)) {
            return defaultValue;
        }
        try {
            return new BigInteger(valueStr);
        } catch (Throwable e) {
            return defaultValue;
        }
    }

    /**
     * 转换为BigInteger
     * 如果给定的值为空，或者转换失败，返回默认值null
     * 转换失败不会报错
     *
     * @param value 被转换的值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null -> null", pure = true)
    public static BigInteger toBigInteger(@Nullable Object value) {
        return toBigInteger(value, null);
    }

    /**
     * 转换为BigDecimal
     * 如果给定的值为空，或者转换失败，返回默认值
     * 转换失败不会报错
     *
     * @param value        被转换的值
     * @param defaultValue 转换错误时的默认值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null,null -> null", pure = true)
    public static BigDecimal toBigDecimal(@Nullable Object value, @Nullable BigDecimal defaultValue) {
        switch (value) {
            case null -> {
                return defaultValue;
            }
            case BigDecimal bigDecimal -> {
                return bigDecimal;
            }
            case Long l -> {
                return new BigDecimal(l);
            }
            case Double v -> {
                return BigDecimal.valueOf(v);
            }
            case Integer i -> {
                return new BigDecimal(i);
            }
            default -> {
            }
        }
        final var valueStr = toStr(value, null);
        if (StringUtils.isEmpty(valueStr)) {
            return defaultValue;
        }
        try {
            return new BigDecimal(valueStr);
        } catch (Throwable e) {
            return defaultValue;
        }
    }

    /**
     * 转换为BigDecimal
     * 如果给定的值为空，或者转换失败，返回默认值
     * 转换失败不会报错
     *
     * @param value 被转换的值
     * @return 结果
     */
    @Nullable
    @Contract(value = "null -> null", pure = true)
    public static BigDecimal toBigDecimal(@Nullable Object value) {
        return toBigDecimal(value, null);
    }

    /**
     * 将对象转为字符串
     * 1、Byte数组和ByteBuffer会被转换为对应字符串的数组 2、对象数组会调用Arrays.toString方法
     *
     * @param obj 对象
     * @return 字符串
     */
    @Nullable
    @Contract(value = "null -> null", pure = true)
    public static String utf8Str(Object obj) {
        return str(obj, CharsetKit.CHARSET_UTF_8);
    }

    /**
     * 将对象转为字符串
     * 1、Byte数组和ByteBuffer会被转换为对应字符串的数组 2、对象数组会调用Arrays.toString方法
     *
     * @param obj         对象
     * @param charsetName 字符集
     * @return 字符串
     */
    @Nullable
    @Contract(value = "null,_ -> null", pure = true)
    public static String str(@Nullable Object obj, @NonNull String charsetName) {
        return str(obj, Charset.forName(charsetName));
    }

    /**
     * 将对象转为字符串
     * 1、Byte数组和ByteBuffer会被转换为对应字符串的数组 2、对象数组会调用Arrays.toString方法
     *
     * @param obj     对象
     * @param charset 字符集
     * @return 字符串
     */
    @Nullable
    @Contract(value = "null,_ -> null", pure = true)
    public static String str(@Nullable Object obj, @Nullable Charset charset) {
        switch (obj) {
            case null -> {
                return null;
            }
            case String s -> {
                return s;
            }
            case byte[] bytes1 -> {
                return str(bytes1, charset);
            }
            case Byte[] bytes1 -> {
                var bytes = toPrimitive(bytes1);
                return str(bytes, charset);
            }
            case ByteBuffer byteBuffer -> {
                return str(byteBuffer, charset);
            }
            default -> {
            }
        }
        return obj.toString();
    }

    private static byte[] toPrimitive(Byte[] array) {
        if (array == null) {
            return null;
        } else if (array.length == 0) {
            return new byte[0];
        } else {
            var result = new byte[array.length];
            for (int i = 0; i < array.length; ++i) {
                result[i] = array[i];
            }
            return result;
        }
    }

    /**
     * 将byte数组转为字符串
     *
     * @param bytes   byte数组
     * @param charset 字符集
     * @return 字符串
     */
    @Nullable
    public static String str(byte[] bytes, String charset) {
        return str(bytes, StringUtils.isEmpty(charset) ? Charset.defaultCharset() : Charset.forName(charset));
    }

    /**
     * 解码字节码
     *
     * @param data    字符串
     * @param charset 字符集，如果此字段为空，则解码的结果取决于平台
     * @return 解码后的字符串
     */
    @Nullable
    public static String str(byte[] data, Charset charset) {
        if (data == null) {
            return null;
        }
        if (null == charset) {
            return new String(data);
        }
        return new String(data, charset);
    }

    /**
     * 将编码的byteBuffer数据转换为字符串
     *
     * @param data    数据
     * @param charset 字符集，如果为空使用当前系统字符集
     * @return 字符串
     */
    @Nullable
    @Contract(value = "null,_ -> null", pure = true)
    public static String str(@Nullable ByteBuffer data, String charset) {
        if (data == null) {
            return null;
        }
        return str(data, Charset.forName(charset));
    }

    /**
     * 将编码的byteBuffer数据转换为字符串
     *
     * @param data    数据
     * @param charset 字符集，如果为空使用当前系统字符集
     * @return 字符串
     */
    @Nullable
    @Contract(value = "null,_ -> null", pure = true)
    public static String str(@Nullable ByteBuffer data, @Nullable Charset charset) {
        if (data == null) {
            return null;
        }
        if (null == charset) {
            charset = Charset.defaultCharset();
        }
        return charset.decode(data).toString();
    }

    /**
     * 半角转全角
     *
     * @param input String.
     * @return 全角字符串.
     */
    @NonNull
    public static String toSBC(@Nullable String input) {
        return toSBC(input, null);
    }

    /**
     * 半角转全角
     *
     * @param input         String
     * @param notConvertSet 不替换的字符集合
     * @return 全角字符串.
     */
    @NonNull
    public static String toSBC(@Nullable String input, @Nullable Set<Character> notConvertSet) {
        if (StringUtils.isEmpty(input)) {
            return "";
        }
        var c = input.toCharArray();
        for (int i = 0; i < c.length; i++) {
            if (null != notConvertSet && notConvertSet.contains(c[i])) {
                // 跳过不替换的字符
                continue;
            }
            if (c[i] == ' ') {
                c[i] = '\u3000';
            } else if (c[i] < '\177') {
                c[i] = (char) (c[i] + 65248);
            }
        }
        return new String(c);
    }

    /**
     * 全角转半角
     *
     * @param input String.
     * @return 半角字符串
     */
    @NonNull
    public static String toDBC(@Nullable String input) {
        return toDBC(input, null);
    }

    /**
     * 替换全角为半角
     *
     * @param text          文本
     * @param notConvertSet 不替换的字符集合
     * @return 替换后的字符
     */
    @NonNull
    public static String toDBC(@Nullable String text, @Nullable Set<Character> notConvertSet) {
        if (StringUtils.isEmpty(text)) {
            return "";
        }
        var c = text.toCharArray();
        for (int i = 0; i < c.length; i++) {
            if (null != notConvertSet && notConvertSet.contains(c[i])) {
                // 跳过不替换的字符
                continue;
            }
            if (c[i] == '\u3000') {
                c[i] = ' ';
            } else if (c[i] > '\uFF00' && c[i] < '｟') {
                c[i] = (char) (c[i] - 65248);
            }
        }
        return new String(c);
    }

    /**
     * 数字金额大写转换 先写个完整的然后将如零拾替换成零
     *
     * @param n 数字
     * @return 中文大写数字
     */
    @NonNull
    public static String digitUppercase(double n) {
        String[] fraction = {"角", "分"};
        String[] digit = {"零", "壹", "贰", "叁", "肆", "伍", "陆", "柒", "捌", "玖"};
        String[][] unit = {{"元", "万", "亿"}, {"", "拾", "佰", "仟"}};
        var head = n < 0 ? "负" : "";
        n = Math.abs(n);
        var s = new StringBuilder();
        for (int i = 0; i < fraction.length; i++) {
            s.append((digit[(int) (Math.floor(n * 10 * Math.pow(10, i)) % 10)] + fraction[i]).replaceAll("(零.)+", ""));
        }
        if (s.isEmpty()) {
            s = new StringBuilder("整");
        }
        long integerPart = (long) Math.floor(n);
        for (int i = 0; i < unit[0].length && integerPart > 0; i++) {
            StringBuilder p = new StringBuilder();
            for (int j = 0; j < unit[1].length && n > 0; j++) {
                p.insert(0, digit[(int) (integerPart % 10)] + unit[1][j]);
                integerPart = integerPart / 10;
            }
            s.insert(0, p.toString().replaceAll("(零.)*零$", "").replaceAll("^$", "零") + unit[0][i]);
        }
        return head + s.toString().replaceAll("(零.)*零元", "元").replaceFirst("(零.)+", "").replaceAll("(零.)+", "零").replaceAll("^整$", "零元整");
    }

    /**
     * 判断一个对象是否为数组
     *
     * @param object 要判断的对象
     * @return 判断的结果
     */
    @Contract(value = "null -> false", pure = true)
    public static boolean isArray(@Nullable Object object) {
        if (object == null) {
            return false;
        }
        if (object.getClass().isArray()) {
            return true;
        }
        return object instanceof Iterable;
    }

    @SuppressWarnings("unchecked")
    @NonNull
    public static <T, N> N typeCast(@NonNull T original) {
        try {
            return (N) original;
        } catch (Exception e) {
            throw new RuntimeException(e.getMessage(), e);
        }
    }

    @SuppressWarnings("unchecked")
    @Nullable
    @Contract(value = "null, _ -> null;_,null->null", pure = true)
    public static <T> T toType(@Nullable String str, @Nullable Class<T> clazz) {
        if (str == null || clazz == null) {
            return null;
        }
        try {
            if (clazz.equals(String.class)) {
                return (T) str;
            }
            return JsonUtils.deserialize(str, clazz);
        } catch (Throwable e) {
            log.error("Convert.toType失败", e);
            log.error("内容：{}", str);
            log.error("类型：{}", clazz);
            return null;
        }
    }
}
package com.openloom.common.utils;


import com.openloom.common.constant.Constants;
import com.openloom.common.exception.ArgumentException;
import org.jetbrains.annotations.Contract;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.Charset;
import java.security.SecureRandom;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public class StringUtils {
    public final static String EMPTY_STRING = "";
    public static final String EMPTY_JSON = "{}";
    public static final char C_BACKSLASH = '\\';
    public static final char C_DELIM_START = '{';
    public static final char C_DELIM_END = '}';

    /**
     * 判断字符串是否为空（null或空字符串）
     *
     * @param str 字符串
     * @return 判断结果
     */
    @Contract(value = "null -> true", pure = true)
    public static boolean isEmpty(CharSequence str) {
        return str == null || str.isEmpty();
    }

    @Contract(value = "null -> false", pure = true)
    public static boolean isNotEmpty(CharSequence str) {
        return !isEmpty(str);
    }

    @Contract(value = "null -> true", pure = true)
    public static boolean isEmpty(Map<?, ?> map) {
        return map == null || map.isEmpty();
    }

    @Contract(value = "null -> false", pure = true)
    public static boolean isNotEmpty(Map<?, ?> map) {
        return !isEmpty(map);
    }


    /**
     * 判断两个字符串是否相等
     *
     * @param s1 字符串1
     * @param s2 字符串2
     * @return 是否相等
     */
    @Contract(value = "null,null->true;null,!null->false;!null,null->false", pure = true)
    public static boolean isSame(String s1, String s2) {
        return isSame(s1, s2, false);
    }

    /**
     * 判断两个字符串是否相等
     *
     * @param s1             字符串1
     * @param s2             字符串2
     * @param emptyStrAsNull 是否将空字符串视为null
     * @return 是否相等
     */
    @Contract(value = "null,null,_->true;null,!null,false->false;!null,null,false->false", pure = true)
    public static boolean isSame(String s1, String s2, boolean emptyStrAsNull) {
        if (s1 == null) {
            if (emptyStrAsNull) {
                return s2 == null || s2.isEmpty();
            } else {
                return s2 == null;
            }
        }
        if (s1.isEmpty() && emptyStrAsNull) {
            return s2 == null || s2.isEmpty();
        }
        return s1.equals(s2);
    }

    /**
     * byte转成16进制格式的字符
     *
     * @param b byte
     * @return 16进制格式的字符
     */
    @NonNull
    public static String byteToHex(byte b) {
        var hex = Integer.toHexString(b & 0xFF);
        if (hex.length() < 2) {
            hex = "0" + hex;
        }
        return hex.toUpperCase();
    }

    /**
     * byte数组转成16进制格式的字符串
     *
     * @param bytes byte数组
     * @return 16进制格式的字符串
     */
    @NonNull
    public static String bytesToHex(byte[] bytes) {
        if (bytes == null)
            return EMPTY_STRING;
        var sb = new StringBuilder();
        for (byte aByte : bytes) {
            String hex = byteToHex(aByte);
            sb.append(hex);
        }
        return sb.toString();
    }

    /**
     * 16进制字符转byte
     *
     * @param hex 16进制格式字符
     * @return 16进制格式字符对应的byte
     */
    public static byte hexToByte(@NonNull String hex) {
        AssertUtils.notEmpty(hex, "empty string can't convert to byte");
        return (byte) Integer.parseInt(hex, 16);
    }

    /**
     * 16进制字符串转byte数组
     *
     * @param hex 16进制格式字符串
     * @return 16进制格式字符串对应的byte数组
     */
    public static byte[] hexToBytes(@NonNull String hex) {
        if (StringUtils.isEmpty(hex))
            return null;
        int hexLength = hex.length();
        if (hexLength % 2 == 1) {
            hexLength++;
            hex = "0" + hex;
        }
        var result = new byte[(hexLength / 2)];
        int j = 0;
        for (int i = 0; i < hexLength; i += 2) {
            result[j] = hexToByte(hex.substring(i, i + 2));
            j++;
        }
        return result;
    }

    /**
     * 产生指定长度随机字符串（仅大小写字母及数字）
     *
     * @param length 字符串长度
     */
    @NonNull
    public static String randomString(int length) {
        var sb = new StringBuilder(length);
        var random = new SecureRandom();
        for (int i = 0; i < length; i++) {
            sb.append(Constants.CHARACTERS.charAt(random.nextInt(Constants.CHARACTERS.length())));
        }
        return sb.toString();
    }

    @NonNull
    public static String randomString(int length, String characters) {
        if (StringUtils.isEmpty(characters)) {
            return "";
        }
        var sb = new StringBuilder(length);
        var random = new SecureRandom();
        for (int i = 0; i < length; i++) {
            sb.append(characters.charAt(random.nextInt(characters.length())));
        }
        return sb.toString();
    }

    /**
     * 生成随机密码
     *
     * @param length 密码长度
     * @return 生成的随机密码
     */
    @NonNull
    public static String randomPwd(int length) {
        if (length < 1) {
            throw new ArgumentException("要生成的随机密码长度不应小于1");
        }
        var lowerStr = "abcdefghijkmnpqrstuvwxyz";//去掉ol
        var upperStr = "ABCDEFGHJKLMNPQRSTUVWXYZ";//去掉IO
        var numberStr = "23456789";//去掉01
        var specialStr = "~!@#$%^&*()-+_=,.";
        var characters = lowerStr + upperStr + numberStr + specialStr;
        var result = new StringBuilder(length);
        if (length <= 4) {//个数≤4则直接从字符串中随机取
            return randomString(length, characters);
        }
        //当要生成的字符数量大于4，则要确保小写字母、大写字母、数字、特殊字符都有相同的几率出现，否则直接随机的话出现字母的概率会比其他高很多
        var random = new SecureRandom();
        for (int i = 0; i < length; i++) {
            //生产0-3之间的随机数
            switch (random.nextInt(4)) {
                case 0:
                    result.append(lowerStr.charAt(random.nextInt(lowerStr.length())));
                    break;
                case 1:
                    result.append(upperStr.charAt(random.nextInt(upperStr.length())));
                    break;
                case 2:
                    result.append(numberStr.charAt(random.nextInt(numberStr.length())));
                    break;
                case 3:
                    result.append(specialStr.charAt(random.nextInt(specialStr.length())));
                    break;
            }
        }
        return result.toString();
    }

    @Contract(value = "null->false", pure = true)
    public static boolean isNumber(String str) {
        return isNotEmpty(str) && str.matches("^[0-9]+$");
    }

    @Contract(value = "null->true", pure = true)
    public static boolean isNotNumber(String str) {
        return !isNumber(str);
    }

    @NonNull
    public static String join(@NonNull String separator, List<?> list) {
        if (list == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        list.forEach(i -> {
            if (!builder.isEmpty()) {
                builder.append(separator);
            }
            String str = i == null ? "null" : i.toString();
            if (str.isEmpty()) {
                str = "empty";
            }
            builder.append(str);
        });
        return builder.toString();
    }

    /**
     * 格式化字符串
     * 此方法只是简单将占位符 {} 按照顺序替换为参数
     * 如果想输出 {} 使用 \\转义 { 即可，如果想输出 {} 之前的 \ 使用双转义符 \\\\ 即可
     * 例：
     * 通常使用：format("this is {} for {}", "a", "b") -> this is a for b
     * 转义{}： format("this is \\{} for {}", "a", "b") -> this is \{} for a
     * 转义\： format("this is \\\\{} for {}", "a", "b") -> this is \a for b
     *
     * @param strPattern 字符串模板
     * @param argArray   参数列表
     * @return 结果
     */
    @NonNull
    public static String format(@NonNull final String strPattern, final Object... argArray) {
        if (StringUtils.isEmpty(strPattern) || ListUtils.isEmpty(argArray)) {
            return strPattern;
        }
        final int strPatternLength = strPattern.length();
        // 初始化定义好的长度以获得更好的性能
        var sbuf = new StringBuilder(strPatternLength + 50);
        int handledPosition = 0;
        int delimIndex;// 占位符所在位置
        for (int argIndex = 0; argIndex < argArray.length; argIndex++) {
            delimIndex = strPattern.indexOf(EMPTY_JSON, handledPosition);
            if (delimIndex == -1) {
                if (handledPosition == 0) {
                    return strPattern;
                } else { // 字符串模板剩余部分不再包含占位符，加入剩余部分后返回结果
                    sbuf.append(strPattern, handledPosition, strPatternLength);
                    return sbuf.toString();
                }
            } else {
                if (delimIndex > 0 && strPattern.charAt(delimIndex - 1) == C_BACKSLASH) {
                    if (delimIndex > 1 && strPattern.charAt(delimIndex - 2) == C_BACKSLASH) {
                        // 转义符之前还有一个转义符，占位符依旧有效
                        sbuf.append(strPattern, handledPosition, delimIndex - 1);
                        sbuf.append(Convert.utf8Str(argArray[argIndex]));
                        handledPosition = delimIndex + 2;
                    } else {
                        // 占位符被转义
                        argIndex--;
                        sbuf.append(strPattern, handledPosition, delimIndex - 1);
                        sbuf.append(C_DELIM_START);
                        handledPosition = delimIndex + 1;
                    }
                } else {
                    // 正常占位符
                    sbuf.append(strPattern, handledPosition, delimIndex);
                    sbuf.append(Convert.utf8Str(argArray[argIndex]));
                    handledPosition = delimIndex + 2;
                }
            }
        }
        // 加入最后一个占位符后所有的字符
        sbuf.append(strPattern, handledPosition, strPattern.length());
        return sbuf.toString();
    }

    public static int length(@Nullable CharSequence cs) {
        return cs == null ? 0 : cs.length();
    }

    /**
     * 将字符串的首字母大写
     */
    @NonNull
    public static String capitalize(@NonNull String str) {
        int strLen = length(str);
        if (strLen == 0) {
            return str;
        } else {
            int firstCodepoint = str.codePointAt(0);
            int newCodePoint = Character.toTitleCase(firstCodepoint);
            if (firstCodepoint == newCodePoint) {
                return str;
            } else {
                int[] newCodePoints = new int[strLen];
                int outOffset = 0;
                newCodePoints[outOffset++] = newCodePoint;

                int codePoint;
                for (int inOffset = Character.charCount(firstCodepoint); inOffset < strLen; inOffset += Character.charCount(codePoint)) {
                    codePoint = str.codePointAt(inOffset);
                    newCodePoints[outOffset++] = codePoint;
                }

                return new String(newCodePoints, 0, outOffset);
            }
        }
    }

    /**
     * 首字母转小写
     */
    @NonNull
    public static String uncapitalize(@NonNull String str) {
        int strLen = length(str);
        if (strLen == 0) {
            return str;
        } else {
            int firstCodePoint = str.codePointAt(0);
            int newCodePoint = Character.toLowerCase(firstCodePoint);
            if (firstCodePoint == newCodePoint) {
                return str;
            } else {
                int[] newCodePoints = new int[strLen];
                int outOffset = 0;
                newCodePoints[outOffset++] = newCodePoint;

                int codePoint;
                for (int inOffset = Character.charCount(firstCodePoint); inOffset < strLen; inOffset += Character.charCount(codePoint)) {
                    codePoint = str.codePointAt(inOffset);
                    newCodePoints[outOffset++] = codePoint;
                }

                return new String(newCodePoints, 0, outOffset);
            }
        }
    }

    /**
     * 按指定分隔符切分字符串（分隔符按字面量处理，不作为正则表达式）
     *
     * @param str           待切分的字符串
     * @param separatorChar 分隔符（字面量）
     * @return 切分后的字符串数组
     */
    @NonNull
    public static String[] split(@NonNull String str, @NonNull String separatorChar) {
        return isEmpty(str) || isEmpty(separatorChar) ? new String[]{str} : str.split(Pattern.quote(separatorChar));
    }

    @NonNull
    public static String substringBefore(@NonNull String str, @Nullable String separator) {
        if (!isEmpty(str) && separator != null) {
            if (separator.isEmpty()) {
                return "";
            } else {
                int pos = str.indexOf(separator);
                return pos == -1 ? str : str.substring(0, pos);
            }
        } else {
            return str;
        }
    }

    /**
     * 判断字符串中是否有乱码
     *
     * @param str         要判断的字符串
     * @param charsetName 字符串编码
     * @return 是否有乱码
     */
    @Contract(value = "null,_->false;!null,null->false", pure = true)
    public static boolean hasGarbage(@Nullable String str, @Nullable String charsetName) {
        if (str == null || charsetName == null) {
            return false; // null 时不判断
        }
        Charset charset = Charset.forName(charsetName);
        try {
            // 将字符串编码为字节数组
            byte[] bytes = str.getBytes(charset);
            // 用相同的编码解码
            String decodedStr = new String(bytes, charset);
            // 判断原字符串和解码后的字符串是否一致
            return !str.equals(decodedStr);
        } catch (Exception ignore) {
            return true; // 捕获异常时认为有乱码
        }
    }

    /**
     * 判断字符串是否乱码（使用UTF-8编码）
     *
     * @param str 要判断的字符串
     * @return 是否有乱码
     */
    @Contract(value = "null->false", pure = true)
    public static boolean hasGarbage(@Nullable String str) {
        return hasGarbage(str, "UTF-8");
    }

    /**
     * 对象转字符串
     *
     * @param obj 对象
     * @return 字符串
     */
    @Contract(value = "null->null", pure = true)
    public static String toString(@Nullable Object obj) {
        return obj == null ? null : obj.toString();
    }

    /**
     * 获取异常的堆栈信息
     *
     * @param t 异常
     * @return 堆栈信息
     */
    @Contract(value = "null->null", pure = true)
    public static String getStackTrace(@Nullable Throwable t) {
        if (t == null) {
            return null;
        }
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        return sw.toString();
    }
}
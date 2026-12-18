package com.openloom.core.domain.bizData;

import com.openloom.common.utils.JsonUtils;
import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 业务数据列值的归一化与展示工具。
 * <p>变更审计 diff（BizDataService）与流程字段权限校验（FieldPermService）共用本类，
 * 两处必须使用完全一致的语义：否则数值精度、日期格式、null 与空白串的差异会把
 * 「未改动」误判为「已改动」，导致合法的流程提交被拒。</p>
 */
public final class BizValueKeys {
    private static final DateTimeFormatter DATETIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private BizValueKeys() {
    }

    /**
     * 变更详情展示值：统一转字符串（日期时间格式化、集合逗号 join、数组类型 JSON 文本解析后 join），空值返回 null
     *
     * @param type  字段类型，可为 null
     * @param value 列值
     * @return 展示字符串；空值返回 null
     */
    public static String displayValue(String type, Object value) {
        if (value == null || value instanceof Map) {
            return null;
        }
        if (BizDesignFieldConstants.isArrayType(type) && value instanceof String text) {
            var parsed = parseJsonArray(text);
            if (parsed != null) {
                return joinKey(parsed);
            }
        }
        if (value instanceof Collection<?> c) {
            return joinKey(c);
        }
        if (value instanceof Object[] arr) {
            return joinKey(Arrays.asList(arr));
        }
        var text = valueKey(value).trim();
        return text.isEmpty() ? null : text;
    }

    /**
     * 变更对比键：null/空白串/嵌套结构归一为 null；数值型（INTEGER/DECIMAL/ID 或值本身为数值）忽略类型与精度；
     * 布尔型（BOOLEAN）宽松解析 1/0；日期型（DATE/DATETIME/TIME）统一空格分隔秒精度；集合/数组逗号 join；其余 trim 后字符串
     *
     * @param type  字段类型，可为 null
     * @param value 列值
     * @return 对比键；等效于空时返回 null
     */
    public static String normalizedKey(String type, Object value) {
        if (value == null || value instanceof Map) {
            return null;
        }
        //数组类型：磁盘 JSON 数组文本与运行时集合统一按元素序列归一（'["1","2"]' ≡ ["1","2"]），
        //否则变更审计会把「未改动」误判为「已改动」
        if (BizDesignFieldConstants.isArrayType(type) && value instanceof String text) {
            var parsed = parseJsonArray(text);
            if (parsed != null) {
                return joinKey(parsed);
            }
        }
        if (value instanceof Collection<?> c) {
            return joinKey(c);
        }
        if (value instanceof Object[] arr) {
            return joinKey(Arrays.asList(arr));
        }
        var text = valueKey(value).trim();
        if (text.isEmpty()) {
            return null;
        }
        if (isNumericType(type) || value instanceof Number) {
            var decimal = toBigDecimal(text);
            if (decimal != null) {
                return decimal.stripTrailingZeros().toPlainString();
            }
        }
        if ("BOOLEAN".equals(type)) {
            if ("1".equals(text) || "true".equalsIgnoreCase(text)) {
                return "true";
            }
            if ("0".equals(text) || "false".equalsIgnoreCase(text)) {
                return "false";
            }
        }
        if (isDateType(type)) {
            text = text.replace('T', ' ');
            var dot = text.indexOf('.');
            if (dot > 0) {
                text = text.substring(0, dot);
            }
        }
        return text;
    }

    /**
     * 解析数组类型字段的 JSON 数组文本（非数组形态/非法 JSON 返回 null，由调用方回退常规文本处理）
     *
     * @param text JSON 文本
     * @return 解析出的元素列表；不是合法 JSON 数组时返回 null
     */
    public static List<?> parseJsonArray(String text) {
        var trimmed = text == null ? null : text.trim();
        if (trimmed == null || !trimmed.startsWith("[")) {
            return null;
        }
        try {
            return JsonUtils.deserialize(trimmed) instanceof List<?> list ? list : null;
        } catch (Exception ignore) {
            return null;
        }
    }

    /**
     * 值的字符串形式：日期时间类型格式化为前端通用格式，其余 String.valueOf
     *
     * @param value 列值
     * @return 字符串形式
     */
    public static String valueKey(Object value) {
        if (value instanceof LocalDateTime time) {
            return time.truncatedTo(ChronoUnit.SECONDS).format(DATETIME_FORMATTER);
        }
        if (value instanceof LocalDate date) {
            return date.format(DateTimeFormatter.ISO_LOCAL_DATE);
        }
        if (value instanceof LocalTime time) {
            return time.truncatedTo(ChronoUnit.SECONDS).toString();
        }
        return String.valueOf(value);
    }

    /**
     * 集合值对比键：逐项字符串化 trim 后逗号 join，跳过空项
     *
     * @param values 集合值
     * @return join 后的字符串；全空时返回 null
     */
    public static String joinKey(Collection<?> values) {
        var parts = values.stream()
                .map(v -> v == null ? "" : String.valueOf(v).trim())
                .filter(s -> !s.isEmpty())
                .collect(Collectors.joining(","));
        return parts.isEmpty() ? null : parts;
    }

    /**
     * 数值型字段类型（含雪花ID引用）
     *
     * @param type 字段类型
     * @return true 表示数值型
     */
    public static boolean isNumericType(String type) {
        return "INTEGER".equals(type) || "DECIMAL".equals(type) || "ID".equals(type);
    }

    /**
     * 日期型字段类型
     *
     * @param type 字段类型
     * @return true 表示日期型
     */
    public static boolean isDateType(String type) {
        return "DATE".equals(type) || "DATETIME".equals(type) || "TIME".equals(type);
    }

    /**
     * 文本安全转数值（非法格式返回 null，由调用方回退字符串比较）
     *
     * @param text 数值文本
     * @return BigDecimal 值；非法格式时返回 null
     */
    public static BigDecimal toBigDecimal(String text) {
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException _) {
            return null;
        }
    }
}

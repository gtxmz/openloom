package com.openloom.core.domain.bizData;

import com.openloom.common.exception.ArgumentException;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Timestamp;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 业务字段写入值转换层：按「业务字段类型 + 方言物理列类型」把前端/脚本给出的原始值转换成与物理列匹配的 Java 类型。
 *
 * <p>map 族写入 API（{@code mapInsertable/mapUpdatable}）按运行时值的精确 Java 类选择 JDBC TypeHandler，
 * 字符串日期、字符串数字、布尔串最终原样交给驱动，靠数据库隐式转换兜底：MySQL/SQLServer/Oracle 容忍，
 * PostgreSQL/金仓/高斯/ClickHouse 等严格类型库直接报类型错误。本类为消除该可移植性差异的唯一入口。</p>
 *
 * <p>绑定类型必须跟随物理列而不是业务语义：Oracle/达梦/TDengine 的 TIME 物理列是 {@code varchar(8)}、
 * ClickHouse 的 TIME 是 {@code String}、SQLite 的 DATE/DATETIME/TIME 全是 {@code text}，
 * 这些方言下时间值必须输出规范文本串，绑成 Java 时间对象反而会报错。</p>
 *
 * <p>转换失败一律抛 {@link ArgumentException}，消息带字段显示名与原值，不静默落 null、不回落字符串：
 * 失败后由数据库"自行猜测"正是本类要消除的行为。</p>
 */
public final class BizFieldValueConverter {

    /**
     * 规范日期串格式（文本存储的 DATE 列）
     */
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ISO_LOCAL_DATE;

    /**
     * 规范日期时间串格式（文本存储的 DATETIME 列）
     */
    private static final DateTimeFormatter DATETIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * 规范时间串格式（文本存储的 TIME 列）
     */
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm:ss");

    /**
     * 时间文本：{@code HH:mm}、{@code HH:mm:ss}、{@code HH:mm:ss.SSS}（小时允许一位数，兼容移动端选择器输出）
     */
    private static final Pattern TIME_TEXT_PATTERN = Pattern.compile("(\\d{1,2}):(\\d{1,2})(?::(\\d{1,2})(?:\\.(\\d{1,9}))?)?");

    /**
     * 单数字月/日的兜底格式：{@code yyyy-M-d}，可选 {@code H:m[:s]}，缺省时间部分按当日零点
     */
    private static final DateTimeFormatter FLEX_DATETIME_FORMATTER = new DateTimeFormatterBuilder()
            .appendPattern("yyyy-M-d")
            .optionalStart().appendLiteral(' ').appendPattern("H:m").optionalEnd()
            .optionalStart().appendLiteral(':').appendPattern("s").optionalEnd()
            .parseDefaulting(ChronoField.HOUR_OF_DAY, 0)
            .parseDefaulting(ChronoField.MINUTE_OF_HOUR, 0)
            .parseDefaulting(ChronoField.SECOND_OF_MINUTE, 0)
            .toFormatter();

    /**
     * 布尔真值文本（忽略大小写）
     */
    private static final Set<String> TRUE_TEXTS = Set.of("true", "1", "yes", "y");

    /**
     * 布尔假值文本（忽略大小写）
     */
    private static final Set<String> FALSE_TEXTS = Set.of("false", "0", "no", "n");

    private BizFieldValueConverter() {
    }

    /**
     * 列值绑定类型：决定值应转换成的 Java 类型（TEXT/ID/INTEGER/DECIMAL/BOOLEAN 为原生绑定，
     * LOCAL_* 为原生时间列绑定，*_TEXT 为文本存储的时间列绑定）
     */
    public enum BindingKind {
        /**
         * 文本绑定（String 原样，其他标量转字符串）
         */
        TEXT,
        /**
         * 雪花ID/引用对象绑定（Long）
         */
        ID,
        /**
         * 32 位整型绑定（Integer）
         */
        INTEGER,
        /**
         * 定点小数绑定（BigDecimal）
         */
        DECIMAL,
        /**
         * 布尔绑定（Boolean）
         */
        BOOLEAN,
        /**
         * 原生日期列绑定（LocalDate）
         */
        LOCAL_DATE,
        /**
         * 原生日期时间列绑定（LocalDateTime）
         */
        LOCAL_DATETIME,
        /**
         * 原生时间列绑定（LocalTime）
         */
        LOCAL_TIME,
        /**
         * 文本存储的日期列绑定（规范串 yyyy-MM-dd）
         */
        DATE_TEXT,
        /**
         * 文本存储的日期时间列绑定（规范串 yyyy-MM-dd HH:mm:ss）
         */
        DATETIME_TEXT,
        /**
         * 文本存储的时间列绑定（规范串 HH:mm:ss）
         */
        TIME_TEXT,
        /**
         * 未知类型原样透传（不做任何转换，保持驱动既有绑定行为）
         */
        PASSTHROUGH
    }

    /**
     * 解析字段类型在本方言下的列值绑定类型。
     *
     * <p>时间类型的文本绑定与 {@link DynamicDatabase#columnType} 的物理映射一一对应：
     * SQLite 的 DATE/DATETIME/TIME、Oracle/达梦/TDengine/ClickHouse 的 TIME 都是文本物理列。</p>
     *
     * @param type     业务字段类型（{@link BizDesignFieldConstants} 中的 FIELD_TYPE_* 或 INTEGER/DATETIME/TIME 等字面量）
     * @param database 目标数据源方言；null 按无方言信息处理（时间类走原生绑定）
     * @return 列值绑定类型；未知类型返回 {@link BindingKind#PASSTHROUGH}
     */
    public static BindingKind bindingOf(String type, DynamicDatabase database) {
        if (type == null) {
            return BindingKind.PASSTHROUGH;
        }
        return switch (type) {
            case BizDesignFieldConstants.FIELD_TYPE_TEXT, "LONG_TEXT", BizDesignFieldConstants.FIELD_TYPE_CODE, "BILL_NO",
                 BizDesignFieldConstants.FIELD_TYPE_ARRAY_MAX, BizDesignFieldConstants.FIELD_TYPE_ARRAY_1000 ->
                    BindingKind.TEXT;
            case BizDesignFieldConstants.FIELD_TYPE_ID, BizDesignFieldConstants.FIELD_TYPE_OBJECT -> BindingKind.ID;
            case "INTEGER" -> BindingKind.INTEGER;
            case BizDesignFieldConstants.FIELD_TYPE_DECIMAL -> BindingKind.DECIMAL;
            case "BOOLEAN" -> BindingKind.BOOLEAN;
            case "DATE" -> database != null && database.dateAsText() ? BindingKind.DATE_TEXT : BindingKind.LOCAL_DATE;
            case "DATETIME" -> database != null && database.datetimeAsText()
                    ? BindingKind.DATETIME_TEXT : BindingKind.LOCAL_DATETIME;
            case "TIME" -> database != null && database.timeAsText() ? BindingKind.TIME_TEXT : BindingKind.LOCAL_TIME;
            default -> BindingKind.PASSTHROUGH;
        };
    }

    /**
     * 把原始值转换成与物理列匹配的 Java 值。
     *
     * <p>null 原样返回；除 TEXT 外的绑定把空白串归为 null（空串对这些列不是有效值，落库只会触发截断错误）；
     * TEXT 绑定的空串保留，因为空串在文本列上是有效值。转换失败抛
     * {@link ArgumentException}，消息形如 {@code 字段[计划开始时间]的值[abc]不是有效的日期时间格式}。</p>
     *
     * @param binding 列值绑定类型；null 按 {@link BindingKind#PASSTHROUGH} 处理
     * @param value   原始值，可为 null
     * @param label   字段显示名（错误信息用）
     * @return 与物理列匹配的 Java 值；空值返回 null
     * @throws ArgumentException 值不能转换为目标绑定类型时抛出
     */
    public static Object toColumnValue(BindingKind binding, Object value, String label) {
        if (binding == null || binding == BindingKind.PASSTHROUGH || value == null) {
            return value;
        }
        if (binding == BindingKind.TEXT) {
            return toText(value);
        }
        if (value instanceof CharSequence text && text.toString().trim().isEmpty()) {
            return null;
        }
        return switch (binding) {
            case TEXT -> toText(value);
            case ID -> toId(value, label);
            case INTEGER -> toInteger(value, label);
            case DECIMAL -> toDecimal(value, label);
            case BOOLEAN -> toBoolean(value, label);
            case LOCAL_DATE -> toLocalDate(value, label);
            case LOCAL_DATETIME -> toLocalDateTime(value, label);
            case LOCAL_TIME -> toLocalTime(value, label);
            case DATE_TEXT -> toLocalDate(value, label).format(DATE_FORMATTER);
            case DATETIME_TEXT -> toLocalDateTime(value, label).truncatedTo(ChronoUnit.SECONDS).format(DATETIME_FORMATTER);
            case TIME_TEXT -> toLocalTime(value, label).truncatedTo(ChronoUnit.SECONDS).format(TIME_FORMATTER);
            case PASSTHROUGH -> value;
        };
    }

    /**
     * 文本值转换：String 原样，Number/Boolean 转字符串，其余（Map/List 等）原样交给驱动。
     * 不在此序列化嵌套结构：序列化会绕过调用方的内容净化（{@code ContentSanitizer}）
     *
     * @param value 原始值
     * @return 文本值或原样值
     */
    private static Object toText(Object value) {
        if (value instanceof String text) {
            return text;
        }
        if (value instanceof Number || value instanceof Boolean) {
            return String.valueOf(value);
        }
        return value;
    }

    /**
     * ID 值转换：Number/BigInteger/字符串转 Long（要求精确整数，超出范围或带小数报错）；
     * OBJECT 的 {@code {id,label}} 形态取 id 键，缺 id 归 null；List 不是单值报错
     *
     * @param value 原始值
     * @param label 字段显示名
     * @return Long 值或 null
     * @throws ArgumentException 无法精确转为 Long 时抛出
     */
    private static Long toId(Object value, String label) {
        if (value instanceof Map<?, ?> map) {
            var nested = map.get(Entity.Fields.id);
            return nested == null ? null : toId(nested, label);
        }
        if (value instanceof List<?>) {
            throw invalid(label, value, "不是有效的ID");
        }
        var decimal = decimalOf(value, label, "不是有效的ID");
        try {
            return decimal.longValueExact();
        } catch (ArithmeticException e) {
            throw invalid(label, value, "不是有效的ID");
        }
    }

    /**
     * 32 位整型转换：先按 BigDecimal 解析再取精确整数值，带小数或超出 int 范围报错
     * （过去 MySQL 非严格模式会静默截断，这里改为明确报错）
     *
     * @param value 原始值
     * @param label 字段显示名
     * @return Integer 值
     * @throws ArgumentException 非整数或超出 int 范围时抛出
     */
    private static Integer toInteger(Object value, String label) {
        var decimal = decimalOf(value, label, "不是有效的整数");
        try {
            return decimal.intValueExact();
        } catch (ArithmeticException e) {
            throw invalid(label, value, "不是有效的整数");
        }
    }

    /**
     * 定点小数转换：字符串按十进制字面量解析，Double/Float 取最短十进制表示消除二进制浮点噪声；
     * 不按列 scale 预舍入，由数据库按列精度舍入
     *
     * @param value 原始值
     * @param label 字段显示名
     * @return BigDecimal 值
     * @throws ArgumentException 非数值时抛出
     */
    private static BigDecimal toDecimal(Object value, String label) {
        return decimalOf(value, label, "不是有效的数字");
    }

    /**
     * 布尔转换：true/false、1/0、yes/no、y/n（忽略大小写）；数字与数字串非 0 为 true；其余报错
     *
     * @param value 原始值
     * @param label 字段显示名
     * @return 布尔值
     * @throws ArgumentException 不是有效布尔形态时抛出
     */
    private static Boolean toBoolean(Object value, String label) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof Number) {
            return decimalOf(value, label, "不是有效的布尔值").compareTo(BigDecimal.ZERO) != 0;
        }
        if (value instanceof CharSequence text) {
            var compact = text.toString().trim();
            var lower = compact.toLowerCase(Locale.ROOT);
            if (TRUE_TEXTS.contains(lower)) {
                return true;
            }
            if (FALSE_TEXTS.contains(lower)) {
                return false;
            }
            try {
                return new BigDecimal(compact).compareTo(BigDecimal.ZERO) != 0;
            } catch (NumberFormatException _) {
                //非数值文本落到下方统一报错
            }
        }
        throw invalid(label, value, "不是有效的布尔值（true/false）");
    }

    /**
     * 日期转换：Java 时间类型直通/取日期部分；文本按宽松格式解析后取日期部分
     *
     * @param value 原始值
     * @param label 字段显示名
     * @return LocalDate 值
     * @throws ArgumentException 不是有效日期形态时抛出
     */
    private static LocalDate toLocalDate(Object value, String label) {
        if (value instanceof LocalDate date) {
            return date;
        }
        if (value instanceof LocalDateTime time) {
            return time.toLocalDate();
        }
        if (value instanceof Timestamp timestamp) {
            return timestamp.toLocalDateTime().toLocalDate();
        }
        if (value instanceof java.sql.Date date) {
            return date.toLocalDate();
        }
        if (value instanceof Date date) {
            return ofDate(date).toLocalDate();
        }
        if (value instanceof CharSequence text) {
            return parseDateTimeText(text.toString(), value, label).toLocalDate();
        }
        throw invalid(label, value, "不是有效的日期格式");
    }

    /**
     * 日期时间转换：Java 时间类型直通/归一；文本按宽松格式解析，纯日期按当日零点
     *
     * @param value 原始值
     * @param label 字段显示名
     * @return LocalDateTime 值
     * @throws ArgumentException 不是有效日期时间形态时抛出
     */
    private static LocalDateTime toLocalDateTime(Object value, String label) {
        if (value instanceof LocalDateTime time) {
            return time;
        }
        if (value instanceof LocalDate date) {
            return date.atStartOfDay();
        }
        if (value instanceof Timestamp timestamp) {
            return timestamp.toLocalDateTime();
        }
        if (value instanceof java.sql.Date date) {
            return date.toLocalDate().atStartOfDay();
        }
        if (value instanceof Date date) {
            return ofDate(date);
        }
        if (value instanceof CharSequence text) {
            return parseDateTimeText(text.toString(), value, label);
        }
        throw invalid(label, value, "不是有效的日期时间格式");
    }

    /**
     * 时间转换：Java 时间类型直通/取时间部分；文本按 {@code HH:mm[:ss[.SSS]]} 解析
     *
     * @param value 原始值
     * @param label 字段显示名
     * @return LocalTime 值
     * @throws ArgumentException 不是有效时间形态时抛出
     */
    private static LocalTime toLocalTime(Object value, String label) {
        if (value instanceof LocalTime time) {
            return time;
        }
        if (value instanceof LocalDateTime time) {
            return time.toLocalTime();
        }
        if (value instanceof Timestamp timestamp) {
            return timestamp.toLocalDateTime().toLocalTime();
        }
        if (value instanceof Date date) {
            return ofDate(date).toLocalTime();
        }
        if (value instanceof CharSequence text) {
            return parseTimeText(text.toString(), value, label);
        }
        throw invalid(label, value, "不是有效的时间格式");
    }

    /**
     * 宽松日期时间文本解析：ISO（T 分隔、可带秒/毫秒）、空格分隔、{@code yyyy/MM/dd}、纯日期，
     * 以及单数字月日的兜底；带时区偏移的字符串不接受（时区语义由部署侧 JVM/会话时区承担）
     *
     * @param text  文本值
     * @param raw   原始值（错误信息用）
     * @param label 字段显示名
     * @return 日期时间；纯日期为当日零点
     * @throws ArgumentException 文本不是有效日期时间形态时抛出
     */
    private static LocalDateTime parseDateTimeText(String text, Object raw, String label) {
        var normalized = text.trim().replace('/', '-');
        try {
            return LocalDateTime.parse(normalized.replace(' ', 'T'));
        } catch (DateTimeParseException _) {
            //继续尝试纯日期与宽松格式
        }
        try {
            return LocalDate.parse(normalized).atStartOfDay();
        } catch (DateTimeParseException _) {
            //继续尝试宽松格式
        }
        try {
            return LocalDateTime.parse(normalized, FLEX_DATETIME_FORMATTER);
        } catch (DateTimeParseException _) {
            throw invalid(label, raw, "不是有效的日期时间格式");
        }
    }

    /**
     * 时间文本解析：{@code HH:mm}、{@code HH:mm:ss}、{@code HH:mm:ss[.SSS]}，小时允许一位数
     *
     * @param text  文本值
     * @param raw   原始值（错误信息用）
     * @param label 字段显示名
     * @return 时间
     * @throws ArgumentException 文本不是有效时间形态时抛出
     */
    private static LocalTime parseTimeText(String text, Object raw, String label) {
        var matcher = TIME_TEXT_PATTERN.matcher(text.trim());
        if (!matcher.matches()) {
            throw invalid(label, raw, "不是有效的时间格式");
        }
        try {
            var hour = Integer.parseInt(matcher.group(1));
            var minute = Integer.parseInt(matcher.group(2));
            var second = matcher.group(3) == null ? 0 : Integer.parseInt(matcher.group(3));
            var fraction = matcher.group(4);
            var nano = fraction == null ? 0 : Integer.parseInt((fraction + "000000000").substring(0, 9));
            return LocalTime.of(hour, minute, second, nano);
        } catch (DateTimeException e) {
            throw invalid(label, raw, "不是有效的时间格式");
        }
    }

    /**
     * 数值解析：BigDecimal 原样，BigInteger 精确转，Double 取最短十进制表示，Float 按 Float.toString，
     * 其余 Number 按文本形式，字符串按十进制字面量
     *
     * @param value   原始值
     * @param label   字段显示名
     * @param message 转换失败时的错误说明
     * @return BigDecimal 值
     * @throws ArgumentException 值不是数值时抛出
     */
    private static BigDecimal decimalOf(Object value, String label, String message) {
        try {
            if (value instanceof BigDecimal decimal) {
                return decimal;
            }
            if (value instanceof BigInteger integer) {
                return new BigDecimal(integer);
            }
            if (value instanceof Double number) {
                if (!Double.isFinite(number)) {
                    throw new NumberFormatException();
                }
                return BigDecimal.valueOf(number);
            }
            if (value instanceof Float number) {
                if (!Float.isFinite(number)) {
                    throw new NumberFormatException();
                }
                return new BigDecimal(Float.toString(number));
            }
            if (value instanceof Number number) {
                return new BigDecimal(number.toString());
            }
            if (value instanceof CharSequence text) {
                return new BigDecimal(text.toString().trim());
            }
        } catch (NumberFormatException e) {
            throw invalid(label, value, message);
        }
        throw invalid(label, value, message);
    }

    /**
     * {@link java.util.Date} 按 JVM 默认时区转本地日期时间（与 easy-query 绑定 Timestamp 的换算口径一致）
     *
     * @param date 日期对象
     * @return 本地日期时间
     */
    private static LocalDateTime ofDate(Date date) {
        return LocalDateTime.ofInstant(date.toInstant(), ZoneId.systemDefault());
    }

    /**
     * 构造带字段名与原值的参数异常
     *
     * @param label   字段显示名
     * @param value   原始值
     * @param message 错误说明
     * @return 参数异常
     */
    private static ArgumentException invalid(String label, Object value, String message) {
        return new ArgumentException("字段[" + label + "]的值[" + value + "]" + message);
    }
}

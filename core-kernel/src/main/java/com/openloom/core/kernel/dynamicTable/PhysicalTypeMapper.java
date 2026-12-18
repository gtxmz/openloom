package com.openloom.core.kernel.dynamicTable;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.StringUtils;
import org.jspecify.annotations.Nullable;

import java.util.Locale;

/**
 * 物理列类型 → 动态表语义类型的映射器（从已有数据库表导入数据模型用）
 * <p>三级匹配：方言特例 → 通用精确表 → 模式兜底，三级都未命中的类型返回 null，
 * 由调用方收集后一次性报错——数据库类型层出不穷，映射表永远滞后，报错比错误映射安全。</p>
 * <p>方言特例先于通用表：ClickHouse 的 Int8/Int64 与 PostgreSQL 的 int8/int64 同名不同义，
 * 必须先按方言分流。映射是本系统物理类型翻译（{@link DynamicDatabase#columnType}）的逆向：
 * 只保证「导入的字段行经 columnType 翻译后与原列类型同族」，不追求逐字还原。</p>
 */
public final class PhysicalTypeMapper {
    private PhysicalTypeMapper() {
    }

    /**
     * 映射结果
     *
     * @param kind   语义列类型
     * @param length 长度或精度（STRING=长度、DECIMAL=精度），该类型无长度概念时为 null
     * @param scale  小数位数（仅 DECIMAL），其余为 null
     */
    public record Mapping(DynamicColumnKind kind, @Nullable Integer length, @Nullable Integer scale) {
    }

    /**
     * 物理类型映射为语义列类型
     *
     * @param dialect  数据库方言
     * @param typeName 物理类型名（TYPE_NAME，可能带精度段如 decimal(18,2)）
     * @param size     长度或精度（COLUMN_SIZE），读不到为 null
     * @param scale    标度（DECIMAL_DIGITS），读不到为 null
     * @return 映射结果；类型不支持导入时返回 null
     */
    public static @Nullable Mapping map(DynamicDatabase dialect, @Nullable String typeName,
                                        @Nullable Integer size, @Nullable Integer scale) {
        if (StringUtils.isEmpty(typeName)) {
            return null;
        }
        var base = baseTypeName(typeName);
        var width = displayWidth(typeName);
        var mapping = dialect.physicalType(base, size, scale);
        if (mapping == null) {
            mapping = mapGeneric(base, width, size, scale);
        }
        if (mapping == null) {
            mapping = mapFallback(base);
        }
        return mapping;
    }

    /**
     * 语义列类型 → 业务字段类型（{@code BizDataService.toColumn} 的反向映射）
     *
     * @param kind   语义列类型
     * @param length 长度（STRING 超长时兜底转大文本，正常路径映射器已产出 LONG_TEXT）
     * @return 业务字段类型
     */
    public static String businessType(DynamicColumnKind kind, @Nullable Integer length) {
        return switch (kind) {
            case ID -> "ID";
            case INT -> "INTEGER";
            case DECIMAL -> "DECIMAL";
            case STRING -> length != null && length > 2000 ? "LONG_TEXT" : "TEXT";
            case LONG_TEXT -> "LONG_TEXT";
            case DATE -> "DATE";
            case TIME -> "TIME";
            case DATETIME -> "DATETIME";
            case BOOLEAN -> "BOOLEAN";
            case AUTO -> throw new ArgumentException("占位类型AUTO没有对应的业务字段类型");
        };
    }

    /**
     * 类型名归一：剥 Nullable/LowCardinality 外壳（递归）、去括号精度段、小写
     */
    private static String baseTypeName(String typeName) {
        var t = typeName.trim();
        var lower = t.toLowerCase(Locale.ROOT);
        for (var shell : new String[]{"nullable", "lowcardinality"}) {
            if (lower.startsWith(shell + "(") && t.endsWith(")")) {
                return baseTypeName(t.substring(shell.length() + 1, t.length() - 1));
            }
        }
        var paren = lower.indexOf('(');
        return (paren >= 0 ? t.substring(0, paren) : t).trim().toLowerCase(Locale.ROOT);
    }

    /**
     * 抽取类型名紧跟基本名的首段精度参数（如 tinyint(1) 的显示宽度 1）；无精度段或非纯数字返回 null
     * <p>MySQL 目录 column_type 是显示宽度的唯一来源：tinyint(1) 是布尔约定、tinyint(4) 是真整数，
     * data_type/COLUMN_SIZE 两者都报数值精度 3，丢失宽度后无法区分</p>
     *
     * @param typeName 物理类型名原值，可为任意形态（带/不带精度段、带 unsigned 后缀）
     * @return 首段精度参数；读不到返回 null
     */
    private static @Nullable Integer displayWidth(String typeName) {
        var open = typeName.indexOf('(');
        if (open < 0) {
            return null;
        }
        var rest = typeName.substring(open + 1);
        var close = rest.indexOf(')');
        var comma = rest.indexOf(',');
        var end = comma >= 0 && comma < close ? comma : close;
        try {
            return Integer.parseInt(rest.substring(0, end).trim());
        } catch (NumberFormatException | IndexOutOfBoundsException e) {
            return null;
        }
    }

    /**
     * ClickHouse 私有类型（类型名已在归一时转小写；Date/DateTime/Decimal/String 等与通用表同名或同族，交给通用表）
     * <p>由 {@code ClickHouseDialect.physicalType} 调用：方言特例先于通用表</p>
     *
     * @param base 归一后的类型名
     * @return 映射结果；无特例返回 null
     */
    public static @Nullable Mapping clickHouseType(String base) {
        return switch (base) {
            case "int8", "int16", "int32", "uint8", "uint16", "uint32" -> new Mapping(DynamicColumnKind.INT, null, null);
            case "int64", "uint64" -> new Mapping(DynamicColumnKind.ID, null, null);
            case "string", "fixedstring" -> new Mapping(DynamicColumnKind.STRING, null, null);
            case "float32", "float64" -> new Mapping(DynamicColumnKind.DECIMAL, 18, 6);
            default -> null;
        };
    }

    /**
     * Oracle/达梦：number 精度语义（JDBC 报告 COLUMN_SIZE=精度、DECIMAL_DIGITS=标度）；
     * DATE 含时分秒，导入为 DATETIME 才不丢时间部分
     * <p>由 {@code OracleFamilyDialect.physicalType} 调用：方言特例先于通用表</p>
     *
     * @param base  归一后的类型名
     * @param size  长度或精度，可为空
     * @param scale 标度，可为空
     * @return 映射结果；无特例返回 null
     */
    public static @Nullable Mapping oracleLikeType(String base, @Nullable Integer size, @Nullable Integer scale) {
        if ("date".equals(base)) {
            return new Mapping(DynamicColumnKind.DATETIME, null, null);
        }
        if (!"number".equals(base)) {
            return null;
        }
        if (size == null || size <= 0) {
            //裸 number：无精度约束，按平台 DECIMAL 默认精度承接
            return new Mapping(DynamicColumnKind.DECIMAL, 18, 2);
        }
        if (scale == null || scale == 0) {
            //1 位整型按平台 BOOLEAN=number(1) 口径回归布尔；整型断点对齐平台 INT=number(11)，
            //保证平台自产列回环同型（ID 语义列物理上是 number(21)）
            if (size == 1) {
                return new Mapping(DynamicColumnKind.BOOLEAN, null, null);
            }
            return size <= 11 ? new Mapping(DynamicColumnKind.INT, null, null)
                    : new Mapping(DynamicColumnKind.ID, null, null);
        }
        return decimalMapping(size, scale);
    }

    /**
     * 通用精确表：各方言通用、语义无歧义的类型
     * <p>浮点经十进制精度(18,6)承载必有精度损失，导入后按 DECIMAL 语义读写。</p>
     */
    private static @Nullable Mapping mapGeneric(String base, @Nullable Integer width,
                                                @Nullable Integer size, @Nullable Integer scale) {
        return switch (base) {
            case "bigint", "int8", "int64", "bigserial" -> new Mapping(DynamicColumnKind.ID, null, null);
            case "int", "integer", "int4", "int32", "smallint", "int2", "mediumint", "serial" ->
                    new Mapping(DynamicColumnKind.INT, null, null);
            //宽度 1（MySQL 目录 column_type 口径）或精度 1（JDBC 口径）即布尔约定，真整数 tinyint(4) 不受影响
            case "tinyint" -> width != null && width == 1 || size != null && size == 1
                    ? new Mapping(DynamicColumnKind.BOOLEAN, null, null)
                    : new Mapping(DynamicColumnKind.INT, null, null);
            case "decimal", "numeric", "number", "dec" -> decimalMapping(size, scale);
            case "varchar", "varchar2", "nvarchar", "nvarchar2", "char", "nchar", "character varying" -> stringMapping(size);
            //标准 SQL 大文本全称（H2 目录报 CHARACTER LARGE OBJECT 等）与各库别名一并归入大文本
            case "text", "longtext", "mediumtext", "tinytext", "clob", "nclob", "ntext", "json", "jsonb", "xml",
                 "character large object", "char large object",
                 "national character large object", "national char large object",
                 "long varchar", "longvarchar" -> new Mapping(DynamicColumnKind.LONG_TEXT, null, null);
            case "time" -> new Mapping(DynamicColumnKind.TIME, null, null);
            case "datetime", "datetime2", "timestamp", "smalldatetime", "timestamptz" ->
                    new Mapping(DynamicColumnKind.DATETIME, null, null);
            case "boolean", "bool" -> new Mapping(DynamicColumnKind.BOOLEAN, null, null);
            case "bit" -> size != null && size > 1 ? null : new Mapping(DynamicColumnKind.BOOLEAN, null, null);
            case "float", "double", "real", "binary_float", "binary_double", "double precision" ->
                    new Mapping(DynamicColumnKind.DECIMAL, 18, 6);
            case "uuid", "uniqueidentifier" -> new Mapping(DynamicColumnKind.STRING, 64, null);
            //二进制/方言私有/集合类型：无对应业务语义，不支持导入
            case "blob", "binary", "varbinary", "bytea", "image", "raw", "enum", "set", "money",
                 "geometry", "array", "map" -> null;
            default -> null;
        };
    }

    /**
     * 精确小数映射：精度钳 1-38（超出语义类型的表示范围不支持导入），标度钳 0-精度
     */
    private static @Nullable Mapping decimalMapping(@Nullable Integer size, @Nullable Integer scale) {
        if (size != null && (size < 0 || size > 38)) {
            return null;
        }
        var precision = size == null ? 18 : Math.max(1, size);
        var s = scale == null ? 0 : Math.clamp(scale, 0, precision);
        return new Mapping(DynamicColumnKind.DECIMAL, precision, s);
    }

    /**
     * 字符串映射：长度读不到按大文本保守承接（如 SQLServer nvarchar(max) 目录报 null，
     * 猜 255 会截断数据），超长转大文本（TEXT 业务类型上限 2000）
     */
    private static Mapping stringMapping(@Nullable Integer size) {
        if (size != null && (size < 0 || size >= Integer.MAX_VALUE)) {
            //varchar(max)/nvarchar(max)：JDBC 报 -1 或 int 上限
            return new Mapping(DynamicColumnKind.LONG_TEXT, null, null);
        }
        if (size == null) {
            return new Mapping(DynamicColumnKind.LONG_TEXT, null, null);
        }
        return size > 2000
                ? new Mapping(DynamicColumnKind.LONG_TEXT, null, null)
                : new Mapping(DynamicColumnKind.STRING, size, null);
    }

    /**
     * 模式兜底：精确表未收录但名字里有可辨识模式的类型，给出保守映射
     */
    private static @Nullable Mapping mapFallback(String base) {
        var t = base.endsWith(" unsigned") ? base.substring(0, base.length() - " unsigned".length()) : base;
        if (t.contains("int")) {
            return t.contains("64") || t.contains("big") ? new Mapping(DynamicColumnKind.ID, null, null)
                    : new Mapping(DynamicColumnKind.INT, null, null);
        }
        if (t.contains("char") || t.contains("text") || t.contains("string") || t.contains("clob")) {
            return stringMapping(null);
        }
        if (t.contains("decimal") || t.contains("numeric") || t.contains("number")) {
            return decimalMapping(null, null);
        }
        if (t.equals("date")) {
            return new Mapping(DynamicColumnKind.DATE, null, null);
        }
        if (t.contains("datetime") || t.contains("timestamp")) {
            return new Mapping(DynamicColumnKind.DATETIME, null, null);
        }
        if (t.contains("time")) {
            return new Mapping(DynamicColumnKind.TIME, null, null);
        }
        if (t.contains("bool") || t.equals("bit")) {
            return new Mapping(DynamicColumnKind.BOOLEAN, null, null);
        }
        if (t.contains("float") || t.contains("double") || t.equals("real")) {
            return new Mapping(DynamicColumnKind.DECIMAL, 18, 6);
        }
        return null;
    }
}

package com.openloom.core.service.impl.schema;

import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.PhysicalTypeMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import com.openloom.core.service.impl.schema.DynamicTableFacade;

/**
 * 平台类型回环不变量测试（防漂移钉子）。
 *
 * <p>不变量：每个 {@link DynamicColumnKind} 经某方言 {@link DynamicDatabase#columnType} 翻译成物理 DDL 后，
 * 按该方言系统目录的视角（{@code listColumnTypesSql} 的返回形态，未实现手写查询的方言按驱动元数据形态）
 * 反向经 {@link PhysicalTypeMapper#map} 映射，必须满足三条：</p>
 * <ol>
 * <li>平台自产类型必须可导入（映射结果非 null，否则刚建好的表都无法导入自己的模型）；</li>
 * <li>回环后与声明比对无类型差异（{@link DynamicTableFacade#columnTypeProblem} 返回 null，
 * 否则刚同步完的表立刻亮红点且同步永远消不掉）；</li>
 * <li>语义类型回环同型——除非方言类型系统先天有损，已在 {@link #KIND_ROUND_TRIP_LOSSY} 显式登记。</li>
 * </ol>
 *
 * <p>新增方言或语义类型时本测试自动纳入新组合：要么全过，要么 conscious 地把先天有损组合登记进白名单。</p>
 */
class PhysicalTypeRoundTripTest {

    /**
     * 语义类型回环有损白名单（方言:语义类型）——均为方言类型系统先天不足，非映射缺陷：
     * SQLite 的 integer/text 弱类型无法区分 ID/BOOLEAN 与 INT、大文本与一切文本/时间类型；
     * DB2 布尔落 smallint 无法与真 smallint 区分；Oracle/达梦 DATE 含时分秒（有意升 DATETIME）、
     * TIME 借 varchar(8) 承载；ClickHouse 无独立大文本/时间类型（String 一肩挑）；
     * TDengine DATE 落 timestamp。登记前先确认无法通过映射或目录投影修复。
     */
    private static final Set<String> KIND_ROUND_TRIP_LOSSY = Set.of(
            "ORACLE:DATE", "ORACLE:TIME", "DAMENG:DATE", "DAMENG:TIME",
            "DB2:BOOLEAN", "SQLITE:ID", "SQLITE:STRING", "SQLITE:DATE", "SQLITE:TIME",
            "SQLITE:DATETIME", "SQLITE:BOOLEAN", "CLICKHOUSE:LONG_TEXT", "CLICKHOUSE:TIME",
            "TDENGINE:DATE", "TDENGINE:TIME");

    static Stream<Arguments> dialectsAndKinds() {
        var combos = new ArrayList<Arguments>();
        for (DynamicDatabase dialect : DynamicDatabase.values()) {
            for (DynamicColumnKind kind : DynamicColumnKind.values()) {
                if (kind != DynamicColumnKind.AUTO) {
                    combos.add(Arguments.of(dialect, kind));
                }
            }
        }
        return combos.stream();
    }

    @ParameterizedTest
    @MethodSource("dialectsAndKinds")
    void roundTripIsStable(DynamicDatabase dialect, DynamicColumnKind kind) {
        var col = columnOf(kind);
        var declared = dialect.columnType(col);
        var view = catalogView(dialect, declared);
        var mapping = PhysicalTypeMapper.map(dialect, view.typeName(), view.size(), view.scale());
        assertNotNull(mapping, dialect + " 平台自产类型[" + declared + "]按目录视角必须可导入");
        var problem = DynamicTableFacade.columnTypeProblem(dialect, col,
                new DynamicTableFacade.PhysicalColumn("c", view.typeName(), view.size(), view.scale(), null));
        assertNull(problem, dialect + " [" + kind + "] 声明[" + declared + "]回环后不应产生类型差异: "
                + (problem == null ? "" : problem.message()));
        if (!KIND_ROUND_TRIP_LOSSY.contains(dialect.name() + ":" + kind.name())) {
            assertEquals(kind, mapping.kind(), dialect + " [" + kind + "] 声明[" + declared
                    + "]应回环同型，实际[" + mapping.kind() + "]");
        }
    }

    /**
     * 各语义类型的代表性列定义（带长度/标度，触发精度段翻译路径）
     *
     * @param kind 语义列类型
     * @return 列定义
     */
    private static DynamicColumn columnOf(DynamicColumnKind kind) {
        return switch (kind) {
            case ID -> DynamicColumn.of("c", DynamicColumnKind.ID);
            case INT -> DynamicColumn.of("c", DynamicColumnKind.INT);
            case DECIMAL -> DynamicColumn.of("c", DynamicColumnKind.DECIMAL).length(18).scale(2);
            case STRING -> DynamicColumn.of("c", DynamicColumnKind.STRING).length(100);
            case LONG_TEXT -> DynamicColumn.of("c", DynamicColumnKind.LONG_TEXT);
            case DATE -> DynamicColumn.of("c", DynamicColumnKind.DATE);
            case TIME -> DynamicColumn.of("c", DynamicColumnKind.TIME);
            case DATETIME -> DynamicColumn.of("c", DynamicColumnKind.DATETIME);
            case BOOLEAN -> DynamicColumn.of("c", DynamicColumnKind.BOOLEAN);
            case AUTO -> throw new IllegalArgumentException("占位类型AUTO不参与回环");
        };
    }

    /**
     * 方言目录视角投影（catalog 契约的文档化）：把平台 DDL 全文翻译成该方言目录/驱动实际会报告的
     * typeName/size/scale 三元组。以 {@code DynamicDatabase.listColumnTypesSql()} 的取列口径为准：
     * MySQL 报 column_type 全文（宽度段唯此可见），其余手写方言报 data_type 基本名 + 独立精度列；
     * 未实现手写查询的方言（H2/ClickHouse/TDengine/DuckDB/SQL92）按驱动 TYPE_NAME 形态。
     *
     * @param dialect  数据库方言
     * @param declared 平台翻译出的物理 DDL 全文（如 varchar(100)/tinyint(1)/nvarchar(max)）
     * @return 目录视角的 typeName/size/scale
     */
    private static CatalogType catalogView(DynamicDatabase dialect, String declared) {
        var base = base(declared);
        var params = args(declared);
        return switch (dialect) {
            case MYSQL -> new CatalogType(declared, mysqlSize(base, params), mysqlScale(base, params));
            case ORACLE, DAMENG -> new CatalogType(base,
                    switch (base) {
                        //number/nvarchar2/varchar 都带长度或精度（达梦 STRING 声明为 varchar(n)，user_tab_columns 报 char_length）
                        case "number", "nvarchar2", "varchar" -> params.get(0);
                        default -> null;
                    },
                    //TIMESTAMP 的小数秒位数由 user_tab_columns.data_scale 承载，data_precision 为空
                    switch (base) {
                        case "number" -> params.size() > 1 ? params.get(1) : 0;
                        case "timestamp" -> params.isEmpty() ? null : params.get(0);
                        default -> null;
                    });
            case SQLSERVER -> new CatalogType(base,
                    params.isEmpty() ? switch (base) {
                        case "bigint" -> 19;
                        case "int" -> 10;
                        case "bit" -> 1;
                        default -> null;
                    } : params.get(0),
                    "decimal".equals(base) && params.size() > 1 ? params.get(1) : null);
            case POSTGRESQL, KINGBASE, GAUSS -> new CatalogType(switch (base) {
                case "timestamp" -> "timestamp without time zone";
                case "time" -> "time without time zone";
                default -> base;
            }, params.isEmpty() ? null : params.get(0),
                    "numeric".equals(base) && params.size() > 1 ? params.get(1) : null);
            case DB2 -> new CatalogType(base, switch (base) {
                case "varchar", "decimal", "clob" -> params.get(0);
                case "bigint" -> 19;
                case "integer" -> 10;
                case "smallint" -> 5;
                default -> null;
            }, "decimal".equals(base) && params.size() > 1 ? params.get(1) : null);
            case SQLITE -> new CatalogType(declared, null, null);
            case H2 -> new CatalogType(switch (base) {
                case "varchar" -> "character varying";
                //H2 驱动按标准 SQL 全称报告大文本类型，不是 "clob"
                case "clob" -> "character large object";
                default -> base;
            }, params.isEmpty() ? null : params.get(0),
                    "decimal".equals(base) && params.size() > 1 ? params.get(1) : null);
            case DUCKDB, SQL92 -> new CatalogType(base,
                    params.isEmpty() ? null : params.get(0),
                    "decimal".equals(base) && params.size() > 1 ? params.get(1) : null);
            case CLICKHOUSE -> new CatalogType(base,
                    "decimal".equals(base) ? params.get(0) : null,
                    "decimal".equals(base) && params.size() > 1 ? params.get(1) : null);
            case TDENGINE -> new CatalogType(base, params.isEmpty() ? null : params.get(0), null);
        };
    }

    /**
     * MySQL information_schema 口径的 size：coalesce(character_maximum_length, numeric_precision)；
     * 整型报数值精度（tinyint 报 3 而非显示宽度 1），大文本超 int 范围由 catalogColumns 置 null
     *
     * @param base   类型基本名
     * @param params DDL 精度参数
     * @return 目录 size；不报数值精度的类型为 null
     */
    private static Integer mysqlSize(String base, List<Integer> params) {
        return switch (base) {
            case "varchar", "decimal" -> params.get(0);
            case "tinyint" -> 3;
            case "int" -> 10;
            case "bigint" -> 19;
            case "bit" -> 1;
            default -> null;
        };
    }

    /**
     * MySQL information_schema 口径的 scale：numeric_scale，仅小数与整型有值
     *
     * @param base   类型基本名
     * @param params DDL 精度参数
     * @return 目录 scale
     */
    private static Integer mysqlScale(String base, List<Integer> params) {
        if ("decimal".equals(base)) {
            return params.get(1);
        }
        return "tinyint".equals(base) || "int".equals(base) || "bigint".equals(base) ? 0 : null;
    }

    /**
     * 取 DDL 的基本名（去精度段小写）
     *
     * @param declared DDL 全文
     * @return 小写基本名
     */
    private static String base(String declared) {
        var open = declared.indexOf('(');
        return (open < 0 ? declared : declared.substring(0, open)).trim().toLowerCase(Locale.ROOT);
    }

    /**
     * 解析 DDL 精度段为整型参数（nvarchar(max) 等非常量参数返回空清单，与 parseType 口径一致）
     *
     * @param declared DDL 全文
     * @return 精度参数清单
     */
    private static List<Integer> args(String declared) {
        var open = declared.indexOf('(');
        var close = declared.lastIndexOf(')');
        if (open < 0 || close <= open) {
            return List.of();
        }
        var parsed = new ArrayList<Integer>();
        for (var part : declared.substring(open + 1, close).split(",")) {
            try {
                parsed.add(Integer.parseInt(part.trim()));
            } catch (NumberFormatException e) {
                return List.of();
            }
        }
        return parsed;
    }

    /**
     * 目录视角投影结果
     *
     * @param typeName 目录/驱动报告的类型名（可能带精度段如 tinyint(1)）
     * @param size     目录 size（长度或精度），读不到为 null
     * @param scale    目录 scale（标度），读不到为 null
     */
    private record CatalogType(String typeName, Integer size, Integer scale) {
    }
}

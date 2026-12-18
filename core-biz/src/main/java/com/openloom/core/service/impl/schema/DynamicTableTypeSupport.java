package com.openloom.core.service.impl.schema;

import com.openloom.core.utils.DbUtils;
import com.openloom.core.service.impl.bizData.FieldEncryptor;
import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.Encryption;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.configuration.nameconversion.NameConversion;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizDesign.EncryptType;
import com.openloom.core.domain.dyapi.DyApiTableMeta;
import com.openloom.core.kernel.dynamicTable.*;
import com.openloom.core.strategy.AESEncryptionStrategy;
import com.openloom.core.strategy.FieldTokenEncryptionStrategy;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import javax.sql.DataSource;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.DynamicIndex;
import com.openloom.core.kernel.dynamicTable.PhysicalTableColumn;
import com.openloom.core.kernel.dynamicTable.TableColumn;

import static com.openloom.core.service.impl.schema.DynamicTableSupport.*;
import static com.openloom.core.service.impl.schema.DynamicTablePhysical.*;
import static com.openloom.core.service.impl.schema.DynamicTableIntrospect.*;
import com.openloom.core.service.impl.schema.DynamicTableFacade.IndexDiff;
import com.openloom.core.service.impl.schema.DynamicTableFacade.IndexInspection;
import com.openloom.core.service.impl.schema.DynamicTableFacade.IndexIssue;
import com.openloom.core.service.impl.schema.DynamicTableFacade.ColumnDiff;
import com.openloom.core.service.impl.schema.DynamicTableFacade.ColumnInspection;
import com.openloom.core.service.impl.schema.DynamicTableFacade.ColumnIssue;
import com.openloom.core.service.impl.schema.DynamicTableFacade.ColumnNotNullEnforcement;
import com.openloom.core.service.impl.schema.DynamicTableFacade.EntityDiffItem;
import com.openloom.core.service.impl.schema.DynamicTableFacade.EntityDiff;
import com.openloom.core.service.impl.schema.DynamicTableFacade.ColumnExpansion;
import com.openloom.core.service.impl.schema.DynamicTableFacade.TableSpec;
import com.openloom.core.service.impl.schema.DynamicTableFacade.TableColumnSpec;
import com.openloom.core.service.impl.schema.DynamicTableFacade.TableIndexSpec;
import com.openloom.core.service.impl.schema.DynamicTableFacade.PlatformEncryptedColumn;
import com.openloom.core.service.impl.schema.DynamicTableFacade.CreatePlan;
import com.openloom.core.service.impl.schema.DynamicTableFacade.IndexPlan;
import com.openloom.core.service.impl.schema.DynamicTableFacade.PrimaryKeyInfo;
import com.openloom.core.service.impl.schema.DynamicTableFacade.ActualIndex;
import com.openloom.core.service.impl.schema.DynamicTableFacade.PhysicalColumn;
import com.openloom.core.service.impl.schema.DynamicTableFacade.TypeProblem;

@XSlf4j
class DynamicTableTypeSupport {

    /**
     * 可空性差异判定：模型列要求必填（NOT NULL）而物理列为可空时出差异项
     * <p>只做「模型必填 → 物理可空」单向检测；物理 NOT NULL 但模型非必填不改可空（避免误删约束）。
     * 物理可空性读不到（目录/驱动未返回）时不出结论，避免误报；
     * 类型不一致的列由改型 SQL 一并带 NOT NULL，不重复出可空性差异</p>
     *
     * @param dialect  数据库方言（生成收紧 SQL）
     * @param table    物理表名
     * @param col      模型声明的列定义
     * @param physical 数据库实际列元数据
     * @return 可空性差异项；无需提示时为 null
     */
    @Nullable
    static ColumnIssue nullableIssueOf(DynamicDatabase dialect, String table, DynamicColumn col, PhysicalColumn physical) {
        if (!col.isNotNull() || physical.nullable() == null || !physical.nullable()) {
            return null;
        }
        var sql = dialect.setNotNullSql(table, col);
        var messages = new ArrayList<String>();
        messages.add("表[" + table + "]列[" + col.getName() + "]模型要求必填（NOT NULL），数据库中该列可空");
        if (sql == null) {
            messages.add("方言[" + dialect.displayName() + "]不支持在线收紧 NOT NULL，请人工迁移（重建表搬数据）");
        }
        return new ColumnIssue(ColumnIssue.Kind.NULLABLE_MISMATCH, col.getName(), "not null", "null", messages, sql, true);
    }

    /**
     * 比对单个列的声明物理类型与数据库实际类型
     *
     * @param dialect  数据库方言（取声明类型的物理翻译）
     * @param col      模型声明的列定义
     * @param physical 数据库实际列元数据
     * @return null=一致；否则返回差异（actionable=true 表示已确认不一致、可据声明生成改型 SQL）
     */
    @Nullable
    static TypeProblem columnTypeProblem(DynamicDatabase dialect, DynamicColumn col, PhysicalColumn physical) {
        var declared = parseType(dialect.columnType(col));
        var declaredGroup = typeGroup(declared.base());
        var actualGroup = typeGroup(baseTypeName(physical.typeName()));
        if (declaredGroup == null || actualGroup == null) {
            return new TypeProblem(false, "类型无法自动比对，请人工确认（声明：" + dialect.columnType(col)
                    + "；数据库：" + physical.typeName() + "）");
        }
        if (!groupsCompatible(declaredGroup, actualGroup)
                || !precisionMatches(declaredGroup, declared.args(), physical, col.isCapacityAtLeast())) {
            return new TypeProblem(true, "类型不一致（声明：" + dialect.columnType(col)
                    + "；数据库：" + physicalDetail(physical) + "）");
        }
        return null;
    }

    /**
     * 无损扩宽判定：声明容量大于物理容量且不截断任何已存数据，仅此两类情形允许同步流程自动改型
     * <p>一是字符串容量扩宽：两侧同属字符串体系（varchar 组或长文本映射），声明长度超过方言 varchar 上限时
     * 会降级为长文本物理类型（见 {@link DynamicDatabase#columnType}），长文本容量必然大于任何 varchar；
     * 二是 DATETIME 族内小数秒精度扩宽（如秒 → 毫秒）。缩减、非同类类型变化与无法归组的类型一律交人工</p>
     *
     * @param dialect  数据库方言（取声明类型的物理翻译）
     * @param col      模型声明的列定义
     * @param physical 数据库实际列元数据
     * @return true=可证明为容量扩大
     */
    static boolean capacityGrows(DynamicDatabase dialect, DynamicColumn col, PhysicalColumn physical) {
        var declared = parseType(dialect.columnType(col));
        var declaredGroup = typeGroup(declared.base());
        var actualGroup = typeGroup(baseTypeName(physical.typeName()));
        if (declaredGroup == null || actualGroup == null) {
            return false;
        }
        if (declaredGroup.equals("lob")) {
            return actualGroup.equals("varchar");
        }
        //DATETIME 族内小数秒精度扩宽（秒 → 毫秒）不截断任何已存数据，可按无损扩容自动执行
        if (declaredGroup.equals("datetime")) {
            if (!actualGroup.equals("datetime") || declared.args().isEmpty()) {
                return false;
            }
            var actualPrecision = temporalPrecision(physical);
            return declared.args().getFirst() > actualPrecision;
        }
        if (!declaredGroup.equals("varchar") || !actualGroup.equals("varchar")) {
            return false;
        }
        //varchar 组内比长度：声明长度或物理长度无法取得时证明不了扩大，保守交人工
        return !declared.args().isEmpty() && physical.size() != null && declared.args().getFirst() > physical.size();
    }

    /**
     * 取物理列的小数秒精度（DATETIME 族）
     * <p>优先取类型名括号内（MySQL 目录 column_type 如 datetime(3)、ClickHouse DateTime64(3)），
     * 其次取目录的 scale（PG/SQLServer/Oracle 族由 numeric/data scale 承载小数秒位数）；
     * 类型名无括号且 scale 读不到时按 0 处理（MySQL/SQLite 无括号即无小数秒，避免存量秒级列判成不可比对）</p>
     *
     * @param physical 数据库实际列元数据
     * @return 小数秒精度
     */
    static int temporalPrecision(PhysicalColumn physical) {
        var args = parseType(physical.typeName() == null ? "" : physical.typeName()).args();
        if (!args.isEmpty()) {
            return args.getFirst();
        }
        return physical.scale() == null ? 0 : physical.scale();
    }

    /**
     * 物理列类型展示文本（类型名带精度段，如 varchar(255)；精度读不到时只给类型名）
     * <p>类型名本身已含长度段时（MySQL 的 column_type，如 int(11)）原样返回，避免拼成 int(11)(10,0)</p>
     *
     * @param physical 数据库实际列元数据
     * @return 展示文本
     */
    static String physicalDetail(PhysicalColumn physical) {
        var typeName = physical.typeName();
        if (StringUtils.isEmpty(typeName)) {
            return "";
        }
        if (typeName.contains("(") || physical.size() == null) {
            return typeName;
        }
        return typeName + "(" + physical.size() + (physical.scale() == null ? "" : "," + physical.scale()) + ")";
    }

    /**
     * 同族兼容的组集合（见 {@link #groupsCompatible}）
     */
    static final Set<String> INT_FAMILY = Set.of("tinyint", "smallint", "int", "bigint");

    static final Set<String> BOOLEAN_FAMILY = Set.of("boolean", "bit", "tinyint");

    static final Set<String> NUMERIC_FAMILY = Set.of("decimal", "float");

    static final Set<String> TEMPORAL_FAMILY = Set.of("date", "datetime");

    /**
     * 组同族兼容判定：同组必兼容；跨组仅当同属一族才兼容（整数宽度族/位布尔族/近似数族/日期时间族）
     * <p>口径：同步到数据库本就不改型（改型可能锁表丢数据），类型组的跨组差异只会生成永远消不掉的
     * 改型提示——窄整型、近似浮点、位布尔、日期时间等族内差异均来自外部表导入的保守承载
     * （平台 DDL 不会产出），报差异违背红点只反映「可被同步消除」语义；
     * varchar/decimal 的精度参数仍由 {@link #precisionMatches} 严格比对，同族化不放松精度漂移检测</p>
     *
     * @param declaredGroup 声明类型的组名
     * @param actualGroup   数据库实际类型的组名
     * @return true=同组或同族，不构成改型差异
     */
    static boolean groupsCompatible(String declaredGroup, String actualGroup) {
        if (declaredGroup.equals(actualGroup)) {
            return true;
        }
        return INT_FAMILY.contains(declaredGroup) && INT_FAMILY.contains(actualGroup)
                || BOOLEAN_FAMILY.contains(declaredGroup) && BOOLEAN_FAMILY.contains(actualGroup)
                || NUMERIC_FAMILY.contains(declaredGroup) && NUMERIC_FAMILY.contains(actualGroup)
                || TEMPORAL_FAMILY.contains(declaredGroup) && TEMPORAL_FAMILY.contains(actualGroup);
    }

    /**
     * 同组类型核对精度参数（仅 varchar 比长度、decimal 比精度与标度，其余组不比参数）
     * 声明无参数或读不到长度时视为不冲突：缺证据不该报差异，改型是要锁表的
     *
     * @param group    同义词组名
     * @param args     声明类型的精度参数（decimal 单参数时标度视为 0）
     * @param physical 数据库实际列元数据
     * @param capacityAtLeast 声明长度是否为最小容量语义（true 时 varchar 物理容量 ≥ 声明即通过；加密列密文膨胀上界口径）
     * @return true=精度一致或不参与比对
     */
    static boolean precisionMatches(String group, List<Integer> args, PhysicalColumn physical, boolean capacityAtLeast) {
        if (args.isEmpty()) {
            return true;
        }
        //DATETIME 的小数秒精度不受 COLUMN_SIZE 承载（MySQL 的 size 对大文本/时间列常为 null），改用类型名括号或 scale；
        //物理为 date 等同族类型时不比精度（同族差异本就不出结论）
        if (group.equals("datetime")) {
            if (!"datetime".equals(typeGroup(baseTypeName(physical.typeName())))) {
                return true;
            }
            var actualPrecision = temporalPrecision(physical);
            return actualPrecision >= args.getFirst();
        }
        if (physical.size() == null) {
            return true;
        }
        if (!group.equals("varchar") && !group.equals("decimal")) {
            return true;
        }
        //最小容量语义：物理容量足够即视为对齐（历史更大声明承载过的加密列不报差异、不生成缩列 SQL）
        if (capacityAtLeast && group.equals("varchar") && physical.size() >= args.getFirst()) {
            return true;
        }
        if (!args.getFirst().equals(physical.size())) {
            return false;
        }
        if (group.equals("decimal")) {
            var declaredScale = args.size() > 1 ? args.get(1) : 0;
            return declaredScale == (physical.scale() == null ? 0 : physical.scale());
        }
        return true;
    }

    /**
     * 物理类型名 → 同义词组名（双方各归组后比对，吸收各库对同一逻辑类型的不同拼写）；无法归组返回 null
     * <p>组名即组内最通用的类型拼写。只收本系统 DDL 会产出、以及常见手工改型的类型名；
     * Oracle 的 LONG 是大文本类型不是整数，刻意不进 bigint 组</p>
     *
     * @param base 小写的类型基本名（不含精度段）
     * @return 同义词组名；不认识的类型返回 null
     */
    static String typeGroup(String base) {
        return switch (base) {
            case "varchar", "varchar2", "nvarchar", "nvarchar2", "character varying", "string" -> "varchar";
            case "tinyint" -> "tinyint";
            case "smallint", "int2" -> "smallint";
            case "int", "integer", "int4", "int32", "mediumint" -> "int";
            case "bigint", "int8", "int64" -> "bigint";
            case "decimal", "numeric", "number", "dec", "fixed" -> "decimal";
            case "date" -> "date";
            case "time", "time without time zone", "time with time zone" -> "time";
            case "datetime", "datetime2", "timestamp", "smalldatetime",
                 "timestamp without time zone", "timestamp with time zone" -> "datetime";
            case "boolean", "bool", "bit" -> "boolean";
            //标准 SQL 类型全称与各库别名：H2 目录报 CHARACTER LARGE OBJECT（CLOB 全称）等
            case "text", "longtext", "mediumtext", "tinytext", "clob", "nclob", "ntext", "json", "jsonb", "xml",
                 "character large object", "char large object",
                 "national character large object", "national char large object",
                 "long varchar", "longvarchar" -> "lob";
            case "double", "float", "real" -> "float";
            default -> null;
        };
    }

    /**
     * 取类型名的基本名（去精度段并小写，如 timestamp(6) → timestamp）
     * <p>MySQL 目录 column_type 会带无符号后缀（bigint unsigned），与有符号同组——剥掉再归组，
     * 否则带后缀的类型名归不进任何组只能降级人工提示</p>
     *
     * @param typeName JDBC TYPE_NAME 原值
     * @return 小写基本名
     */
    static String baseTypeName(String typeName) {
        if (StringUtils.isEmpty(typeName)) {
            return "";
        }
        var paren = typeName.indexOf('(');
        var base = (paren >= 0 ? typeName.substring(0, paren) : typeName).trim();
        if (base.toLowerCase(Locale.ROOT).endsWith(" unsigned")) {
            base = base.substring(0, base.length() - " unsigned".length());
        }
        return base.toLowerCase(Locale.ROOT);
    }

    /**
     * 解析物理类型声明为基本名 + 精度参数（如 varchar(255) → varchar/[255]）
     * 带 max 等非常量参数时返回空参数清单（不参与精度比对，只按类型组比对）
     *
     * @param type 方言翻译出的物理类型声明
     * @return 基本名（小写）与精度参数
     */
    static DeclaredType parseType(String type) {
        var open = type.indexOf('(');
        var close = type.lastIndexOf(')');
        if (open < 0 || close <= open) {
            return new DeclaredType(type.trim().toLowerCase(), List.of());
        }
        var base = type.substring(0, open).trim().toLowerCase();
        var args = new ArrayList<Integer>();
        for (var part : type.substring(open + 1, close).split(",")) {
            try {
                args.add(Integer.parseInt(part.trim()));
            } catch (NumberFormatException e) {
                return new DeclaredType(base, List.of());
            }
        }
        return new DeclaredType(base, args);
    }

    /**
     * 声明类型的解析结果
     *
     * @param base 基本名（小写，不含精度段）
     * @param args 精度参数（varchar 为长度、decimal 为精度+标度；无参数为空列表）
     */
    record DeclaredType(String base, List<Integer> args) {
    }
}

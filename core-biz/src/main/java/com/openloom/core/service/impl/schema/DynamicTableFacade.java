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

/**
 * 动态表物理结构工具：按指定数据库方言建表/补列/表注释同步/删表/查存在
 * 补列只增不删、不改型；实体注解路径的补列同步会对声明容量大于物理容量的字符串列自动扩容（口径同「同步到数据库」）
 * 系统为多数据源，方言不做进程级缓存：每个操作可传 EasyEntityQuery（方言随库解析、SQL 也在该源执行）
 * 或直接传 DynamicDatabase（SQL 在默认数据源执行）；不传参数时取默认数据源
 * 另支持传实体类：读取实体（含父类链）上标注 {@link TableColumn} 的字段生成列定义，
 * 表名/表注释取 easy-query {@link Table} 注解；未标注 @TableColumn 的字段不参与建表
 * 索引取 easy-query {@link TableIndex} 注解：仅建表时随建创建；已存在的表只比对差异并打印 SQL 由管理员手动处理
 */
@XSlf4j
public class DynamicTableFacade {

    /**
     * 索引比对结果（表已存在时不自动变更索引，SQL 由管理员评估后手工执行）
     *
     * @param sqls           已与数据库现状核对过的待执行 SQL，按执行顺序排列（缺少索引=新增；定义不一致=先删后建）
     * @param unverifiedSqls 读不到数据库索引现状、因而<b>未经核对</b>的 SQL：索引可能早已存在，管理员必须先自行确认再执行。
     *                       该分量刻意排在中间，让「顺手追加到末尾」的改动在编译期就暴露，
     *                       否则未核对的 SQL 会重新静默混进已核对清单
     * @param messages       比对结论（含数据库中存在但配置外的索引；删除类 SQL 只写进结论不进 sqls，避免管理员一键执行时误删手工建的索引）
     */
    public record IndexDiff(List<String> sqls, List<String> unverifiedSqls, List<String> messages) {
        /**
         * 空结果（无索引配置或表不存在）
         */
        public static IndexDiff empty() {
            return new IndexDiff(List.of(), List.of(), List.of());
        }

        /**
         * 是否存在未经核对的 SQL
         *
         * @return true=有未核对 SQL，调用方必须把它与已核对 SQL 分区展示，不能合并成一个「待执行」清单
         */
        public boolean hasUnverified() {
            return !unverifiedSqls.isEmpty();
        }
    }
    /**
     * 索引结构检查结果（只读；索引差异展示与同步结果共用的唯一来源）
     *
     * @param tableExists      物理表是否存在
     * @param metadataReadable 是否读到数据库索引清单（false=只能给未经核对的建索引 SQL）
     * @param notice           降级说明（读不到索引清单时给出）
     * @param issues           逐索引差异项，顺序为配置内索引→库中多出的索引
     */
    public record IndexInspection(boolean tableExists, boolean metadataReadable, @Nullable String notice,
                                  List<IndexIssue> issues) {
        /**
         * 表不存在的检查结果
         *
         * @return 空检查结果
         */
        public static IndexInspection missingTable() {
            return new IndexInspection(false, false, null, List.of());
        }
    }
    /**
     * 单个索引结构差异项
     *
     * @param kind            差异类别
     * @param indexName       索引名（库中多出的索引保留数据库原始大小写）
     * @param declared        配置中的索引定义文本，库中多出的索引为 null
     * @param actual          数据库实际索引定义文本，缺失索引为 null
     * @param messages        差异说明（与同步结果弹窗同文案）
     * @param sqls            已核对的待执行 SQL（缺失=建、不一致=先删后建）
     * @param unverifiedSqls  未经核对的 SQL（读不到索引现状时的建索引语句）
     * @param suggestedSql    建议删除语句（库中多出的索引，只提示不进入待执行清单）
     * @param affectsNeedSync 是否计入「需要同步」红点判定（索引差异目前不参与，恒为 false）
     */
    public record IndexIssue(Kind kind, String indexName, @Nullable String declared, @Nullable String actual,
                             List<String> messages, List<String> sqls, List<String> unverifiedSqls,
                             @Nullable String suggestedSql, boolean affectsNeedSync) {
        /**
         * 索引差异类别
         */
        public enum Kind {
            /**
             * 配置有、数据库缺少
             */
            MISSING,
            /**
             * 唯一性/列集合/列序与配置不一致
             */
            MISMATCH,
            /**
             * 数据库有、配置外（可能是手工创建，只提示不自动删）
             */
            EXTRA,
            /**
             * 读不到数据库索引现状，只能给出未经核对的 SQL
             */
            UNVERIFIED
        }
    }
    /**
     * 列类型比对结果（物理列类型与模型声明不一致时不自动改型，SQL 由管理员评估后手工执行）
     *
     * @param sqls          已与数据库现状核对过的待执行改型 SQL，按列声明顺序排列
     * @param messages      比对结论（类型不一致、无法自动比对的列、读取列元数据失败降级说明）
     * @param orphanColumns 数据库存在而模型已删除的孤儿列（保留数据库原始大小写），只提示不自动删列
     */
    public record ColumnDiff(List<String> sqls, List<String> messages, List<String> orphanColumns) {
        /**
         * 空结果（表不存在）
         */
        public static ColumnDiff empty() {
            return new ColumnDiff(List.of(), List.of(), List.of());
        }
    }
    /**
     * 列结构检查结果（只读；列差异展示与红点判定共用的唯一来源）
     *
     * @param tableExists      物理表是否存在
     * @param metadataReadable 是否读到数据库列类型元数据（false=类型/孤儿列无法比对，仅缺列可比）
     * @param notices          降级说明（元数据读不到时给出，展示在差异清单顶部）
     * @param issues           逐列差异项，顺序为缺列→类型差异→孤儿列
     */
    public record ColumnInspection(boolean tableExists, boolean metadataReadable, List<String> notices,
                                   List<ColumnIssue> issues) {
        /**
         * 表不存在的检查结果
         *
         * @return 空检查结果
         */
        public static ColumnInspection missingTable() {
            return new ColumnInspection(false, false, List.of(), List.of());
        }

        /**
         * 是否需要同步（红点判定唯一口径：表未建，或存在影响同步的列差异）
         *
         * @return true=模型列表与同步按钮需要显示「未同步」标记
         */
        public boolean outdated() {
            return !tableExists || issues.stream().anyMatch(ColumnIssue::affectsNeedSync);
        }
    }
    /**
     * 单列结构差异项
     *
     * @param kind            差异类别
     * @param columnName      列名（保留数据库原始大小写）
     * @param declared        模型声明的物理类型文本，缺列时仍有值、孤儿列时为 null
     * @param actual          数据库实际类型文本，缺列时为 null
     * @param messages        差异说明（与同步结果弹窗同文案）
     * @param sql             待执行改型 SQL（仅可确认不一致且方言支持在线改型时有值）
     * @param affectsNeedSync 是否计入「需要同步」红点判定
     */
    public record ColumnIssue(Kind kind, String columnName, @Nullable String declared, @Nullable String actual,
                              List<String> messages, @Nullable String sql, boolean affectsNeedSync) {
        /**
         * 列差异类别
         */
        public enum Kind {
            /**
             * 模型定义有、数据库表中没有（同步时自动补列）
             */
            MISSING,
            /**
             * 数据库表有、模型已删除（本系统不自动删列）
             */
            ORPHAN,
            /**
             * 类型/长度/精度不一致且可生成改型 SQL
             */
            TYPE_MISMATCH,
            /**
             * 类型无法自动比对，仅供人工确认
             */
            UNVERIFIABLE,
            /**
             * 模型要求必填（NOT NULL），数据库列可空（同步时自动收紧，存在空值则跳过）
             */
            NULLABLE_MISMATCH
        }
    }
    /**
     * 必填列 NOT NULL 收紧结果
     *
     * @param columns  本次已成功收紧的列名，按列声明顺序排列
     * @param messages 每列的收紧说明（成功、因存量空值跳过、方言不支持、执行失败降级）
     */
    public record ColumnNotNullEnforcement(List<String> columns, List<String> messages) {
        /**
         * 空结果（表不存在或列元数据不可读）
         *
         * @return 空结果
         */
        public static ColumnNotNullEnforcement empty() {
            return new ColumnNotNullEnforcement(List.of(), List.of());
        }
    }
    // ===================== 实体表结构差异聚合（表结构差异扫描页） =====================

    /**
     * 实体表结构差异项：把列/索引/主键/表注释四类检查收敛成统一的「可展示 + 可执行」单元
     * <p>{@code key} 是结构指纹（类别|差异类型|对象名|声明值|实际值）：前端勾选后只回传 key，
     * 后端重新扫描后按 key 匹配再取 SQL 执行，结构一旦变化指纹随之变化、匹配不到即 skipped，天然幂等</p>
     *
     * @param key            结构指纹
     * @param category       差异对象类别
     * @param kind           差异类型
     * @param objectName     对象名（列名/索引名/主键列清单/表名）
     * @param declared       实体声明值，无声明时为 null
     * @param actual         数据库实际值，库中缺失时为 null
     * @param messages       差异说明
     * @param sqls           已核对的待执行 SQL（空列表=不可执行，前端置灰并展示原因）
     * @param unverifiedSqls 未经核对的 SQL（读不到数据库现状时给出，不可执行）
     * @param destructive    是否破坏性变更（删列/删索引/索引重建）
     * @param hint           执行提示（风险与前置条件），可为 null
     */
    public record EntityDiffItem(String key, Category category, Kind kind, String objectName,
                                 @Nullable String declared, @Nullable String actual,
                                 List<String> messages, List<String> sqls, List<String> unverifiedSqls,
                                 boolean destructive, @Nullable String hint) {

        /**
         * 差异对象类别
         */
        public enum Category {
            /**
             * 表本身
             */
            TABLE,
            /**
             * 列
             */
            COLUMN,
            /**
             * 索引
             */
            INDEX,
            /**
             * 主键
             */
            PRIMARY_KEY,
            /**
             * 表注释
             */
            TABLE_COMMENT
        }

        /**
         * 差异类型
         */
        public enum Kind {
            /**
             * 实体声明有、数据库缺失
             */
            MISSING,
            /**
             * 数据库有、实体已删除
             */
            ORPHAN,
            /**
             * 类型/长度/精度不一致
             */
            TYPE_MISMATCH,
            /**
             * 实体要求必填、数据库列可空
             */
            NULLABLE_MISMATCH,
            /**
             * 定义与实体不一致（索引列集合/唯一性）
             */
            MISMATCH,
            /**
             * 数据库有、实体声明外
             */
            EXTRA,
            /**
             * 读不到数据库现状或方言不支持生成 SQL，只能人工核对
             */
            UNVERIFIABLE
        }
    }
    /**
     * 单表结构差异聚合结果
     *
     * @param table          物理表名
     * @param tableExists    物理表是否存在
     * @param notices        降级说明（元数据读不到等），展示在差异清单顶部
     * @param items          逐项差异
     * @param createTableSqls 表不存在时的建表 + 建索引 SQL；表已存在时为空列表
     */
    public record EntityDiff(String table, boolean tableExists, List<String> notices,
                             List<EntityDiffItem> items, List<String> createTableSqls) {

        /**
         * 是否存在差异
         *
         * @return true=有需要同步的项
         */
        public boolean needSync() {
            return !items.isEmpty();
        }
    }
    /**
     * 列扩容同步结果（仅容量扩大类改型会被执行，判定口径见 {@link #capacityGrows}）
     *
     * @param columns  本次已执行扩容的列名，按列声明顺序排列
     * @param messages 每列的扩容说明（已执行的成功说明与失败降级说明，供同步结果呈现）
     */
    public record ColumnExpansion(List<String> columns, List<String> messages) {
        /**
         * 空结果（表不存在或列元数据不可读）
         */
        public static ColumnExpansion empty() {
            return new ColumnExpansion(List.of(), List.of());
        }
    }
    /**
     * 表结构规格（列语义类型 + 索引定义）
     *
     * @param columns 列规格（物理列序）
     * @param indexes 非主键索引清单
     */
    public record TableSpec(List<TableColumnSpec> columns, List<TableIndexSpec> indexes) {
    }
    /**
     * 列规格（语义类型映射结果，自动建表继承用）
     *
     * @param name       列名（数据库原始大小写）
     * @param kind       语义列类型
     * @param length     长度或精度，可为空
     * @param scale      小数位，可为空
     * @param notNull    是否非空（可空列为 false）
     * @param comment    列注释，可为空
     * @param primaryKey 是否主键列
     */
    public record TableColumnSpec(String name, DynamicColumnKind kind, @Nullable Integer length,
                                  @Nullable Integer scale, boolean notNull, @Nullable String comment,
                                  boolean primaryKey) {
    }
    /**
     * 索引规格（自动建表继承用）
     *
     * @param name    索引名（数据库原始名）
     * @param unique  是否唯一索引
     * @param columns 索引列名（按索引内列序）
     */
    public record TableIndexSpec(String name, boolean unique, List<String> columns) {
    }
    /**
     * 平台加密列描述（{@link #platformEncryptedColumns} 的返回元素）
     *
     * @param column      物理列名（@TableColumn.name > @Column.value > NameConversion 转换的字段名，与建表 DDL 同源）
     * @param encryptType 加密方式（AES/TOKEN，由字段标注策略映射；恒非 NONE）
     * @param plainLength 实体声明的明文长度（@TableColumn.length > @Column.length；未声明为 null）
     */
    public record PlatformEncryptedColumn(String column, EncryptType encryptType, Integer plainLength) {
    }
    /**
     * 建表语句计划
     *
     * @param tableStatements 建表与注释语句（按执行顺序）
     * @param indexPlans      索引语句分组
     */
    record CreatePlan(List<String> tableStatements, List<IndexPlan> indexPlans) {
    }
    /**
     * 单个索引的 DDL 语句计划
     *
     * @param indexName  索引名
     * @param statements 语句清单（空=方言不支持建索引）
     */
    record IndexPlan(String indexName, List<String> statements) {
    }
    /**
     * 物理表主键信息
     *
     * @param names   主键索引名（小写，含兜底的 primary）
     * @param columns 主键列（按主键列序，小写）
     */
    record PrimaryKeyInfo(Set<String> names, List<String> columns) {
    }
    /**
     * 物理表实际存在的索引（索引清单查询结果行模型）
     *
     * @param name    索引名（保留数据库原始大小写）
     * @param unique  是否唯一索引
     * @param columns 索引列名清单（按列序）
     */
    record ActualIndex(String name, boolean unique, List<String> columns) {
        /**
         * 判断实际索引与实体声明是否一致（唯一性、列数、列序及列名忽略大小写均相同）
         *
         * @param index 实体声明的索引定义
         * @return true=一致
         */
        boolean matches(DynamicIndex index) {
            if (unique != index.isUnique() || columns.size() != index.getColumns().size()) {
                return false;
            }
            for (var i = 0; i < columns.size(); i++) {
                if (!columns.get(i).equalsIgnoreCase(index.getColumns().get(i))) {
                    return false;
                }
            }
            return true;
        }
    }
    /**
     * 单列类型比对结论
     *
     * @param actionable true=已确认类型不一致，可生成改型 SQL；false=无法自动比对，只能提示人工确认
     * @param message    差异描述（不含表名列名前缀）
     */
    record TypeProblem(boolean actionable, String message) {
    }
    /**
     * 数据库实际列的 JDBC 元数据（长度/标度读不到时为 null，视为不参与比对）
     *
     * @param name     列名（数据库原始大小写）
     * @param typeName 类型名（TYPE_NAME 原值，可能带精度段）
     * @param size     长度或精度（COLUMN_SIZE）
     * @param scale    标度（DECIMAL_DIGITS）
     * @param nullable 是否可空；null=读不到可空性，不参与可空性比对
     */
    record PhysicalColumn(String name, String typeName, Integer size, Integer scale, Boolean nullable) {
    }
    private DynamicTableFacade() {
    }
    public static boolean exists(String table) {
        return DynamicTableDdl.exists(table);
    }
    public static boolean exists(EasyEntityQuery db, String table) {
        return DynamicTableDdl.exists(db, table);
    }
    public static boolean exists(DynamicDatabase dialect, String table) {
        return DynamicTableDdl.exists(dialect, table);
    }
    public static void createTable(String table, String tableComment, List<DynamicColumn> columns) {
        DynamicTableDdl.createTable(table, tableComment, columns);
    }
    public static List<String> createTable(String table, String tableComment, List<DynamicColumn> columns, List<DynamicIndex> indexes) {
        return DynamicTableDdl.createTable(table, tableComment, columns, indexes);
    }
    public static void createTable(EasyEntityQuery db, String table, String tableComment, List<DynamicColumn> columns) {
        DynamicTableDdl.createTable(db, table, tableComment, columns);
    }
    public static List<String> createTable(EasyEntityQuery db, String table, String tableComment, List<DynamicColumn> columns, List<DynamicIndex> indexes) {
        return DynamicTableDdl.createTable(db, table, tableComment, columns, indexes);
    }
    public static void createTable(DynamicDatabase dialect, String table, String tableComment, List<DynamicColumn> columns) {
        DynamicTableDdl.createTable(dialect, table, tableComment, columns);
    }
    public static List<String> syncColumns(String table, List<DynamicColumn> columns) {
        return DynamicTableDdl.syncColumns(table, columns);
    }
    public static List<String> syncColumns(EasyEntityQuery db, String table, List<DynamicColumn> columns) {
        return DynamicTableDdl.syncColumns(db, table, columns);
    }
    public static List<String> syncColumns(DynamicDatabase dialect, String table, List<DynamicColumn> columns) {
        return DynamicTableDdl.syncColumns(dialect, table, columns);
    }
    public static List<String> missingColumns(String table, List<DynamicColumn> columns) {
        return DynamicTableDdl.missingColumns(table, columns);
    }
    public static void syncTableComment(String table, String comment) {
        DynamicTableDdl.syncTableComment(table, comment);
    }
    public static void syncTableComment(EasyEntityQuery db, String table, String comment) {
        DynamicTableDdl.syncTableComment(db, table, comment);
    }
    public static void syncTableComment(DynamicDatabase dialect, String table, String comment) {
        DynamicTableDdl.syncTableComment(dialect, table, comment);
    }
    public static void dropTableIfExists(String table) {
        DynamicTableDdl.dropTableIfExists(table);
    }
    public static void dropTableIfExists(EasyEntityQuery db, String table) {
        DynamicTableDdl.dropTableIfExists(db, table);
    }
    public static void dropTableIfExists(DynamicDatabase dialect, String table) {
        DynamicTableDdl.dropTableIfExists(dialect, table);
    }
    public static boolean tableExists(String table) {
        return DynamicTableDdl.tableExists(table);
    }
    public static boolean tableExists(EasyEntityQuery db, String table) {
        return DynamicTableDdl.tableExists(db, table);
    }
    public static boolean viewExists(String view) {
        return DynamicTableDdl.viewExists(view);
    }
    public static boolean viewExists(EasyEntityQuery db, String view) {
        return DynamicTableDdl.viewExists(db, view);
    }
    public static void dropViewIfExists(String view) {
        DynamicTableDdl.dropViewIfExists(view);
    }
    public static void dropViewIfExists(EasyEntityQuery db, String view) {
        DynamicTableDdl.dropViewIfExists(db, view);
    }
    public static void createOrReplaceView(String view, List<String> ddl) {
        DynamicTableDdl.createOrReplaceView(view, ddl);
    }
    public static void createOrReplaceView(EasyEntityQuery db, String view, List<String> ddl) {
        DynamicTableDdl.createOrReplaceView(db, view, ddl);
    }
    public static boolean exists(Class<?> entityType) {
        return DynamicTableDdl.exists(entityType);
    }
    public static boolean exists(EasyEntityQuery db, Class<?> entityType) {
        return DynamicTableDdl.exists(db, entityType);
    }
    public static void createTable(Class<?> entityType) {
        DynamicTableDdl.createTable(entityType);
    }
    public static void createTable(EasyEntityQuery db, @NonNull Class<?> entityType) {
        DynamicTableDdl.createTable(db, entityType);
    }
    public static void createTable(EasyEntityQuery db, String table, @NonNull Class<?> entityType) {
        DynamicTableDdl.createTable(db, table, entityType);
    }
    public static void syncColumns(Class<?> entityType) {
        DynamicTableDdl.syncColumns(entityType);
    }
    public static void syncColumns(EasyEntityQuery db, @NonNull Class<?> entityType) {
        DynamicTableDdl.syncColumns(db, entityType);
    }
    public static List<String> syncColumns(EasyEntityQuery db, String table, @NonNull Class<?> entityType) {
        return DynamicTableDdl.syncColumns(db, table, entityType);
    }
    public static void dropTableIfExists(@NonNull Class<?> entityType) {
        DynamicTableDdl.dropTableIfExists(entityType);
    }
    public static void dropTableIfExists(EasyEntityQuery db, @NonNull Class<?> entityType) {
        DynamicTableDdl.dropTableIfExists(db, entityType);
    }
    public static void syncIndexes(@NonNull Class<?> entityType) {
        DynamicTableDdl.syncIndexes(entityType);
    }
    public static void syncIndexes(EasyEntityQuery db, @NonNull Class<?> entityType) {
        DynamicTableDdl.syncIndexes(db, entityType);
    }
    public static void syncIndexes(EasyEntityQuery db, String table, @NonNull Class<?> entityType) {
        DynamicTableDdl.syncIndexes(db, table, entityType);
    }
    public static String syncPrimaryKey(@NonNull Class<?> entityType) {
        return DynamicTableDdl.syncPrimaryKey(entityType);
    }
    public static String syncPrimaryKey(EasyEntityQuery db, @NonNull Class<?> entityType) {
        return DynamicTableDdl.syncPrimaryKey(db, entityType);
    }
    public static void createTableDetached(String table, @NonNull Class<?> entityType) {
        DynamicTableMeta.createTableDetached(table, entityType);
    }
    public static EntityDiff inspectEntity(EasyEntityQuery db, @NonNull Class<?> entityType) {
        return DynamicTableMeta.inspectEntity(db, entityType);
    }
    public static EntityDiff inspectEntity(EasyEntityQuery db, @NonNull Class<?> entityType, @Nullable Map<String, String> tableComments) {
        return DynamicTableMeta.inspectEntity(db, entityType, tableComments);
    }
    @Nullable public static Map<String, String> tableComments(EasyEntityQuery db) {
        return DynamicTableMeta.tableComments(db);
    }
    public static void executeDdl(EasyEntityQuery db, String sql) {
        DynamicTableMeta.executeDdl(db, sql);
    }
    public static DynamicDatabase currentDialect() {
        return DynamicTableMeta.currentDialect();
    }
    @Nullable public static DynamicDatabase currentDialectOrNull() {
        return DynamicTableMeta.currentDialectOrNull();
    }
    public static String columnName(String property) {
        return DynamicTableMeta.columnName(property);
    }
    public static Map<String, String> userTables() {
        return DynamicTableMeta.userTables();
    }
    public static List<PhysicalTableColumn> importColumns(String table) {
        return DynamicTableMeta.importColumns(table);
    }
    public static List<DyApiTableMeta> metaTables(@Nullable String dsName) {
        return DynamicTableMeta.metaTables(dsName);
    }
    public static List<DyApiTableMeta> metaTables(@Nullable String dsName, @Nullable String catalog, @Nullable String schema, @Nullable String keyword) {
        return DynamicTableMeta.metaTables(dsName, catalog, schema, keyword);
    }
    public static List<TableNamespace> metaNamespaces(@Nullable String dsName) {
        return DynamicTableMeta.metaNamespaces(dsName);
    }
    public static String resolveTableName(@Nullable String dsName, @Nullable String catalog, @Nullable String schema, String table) {
        return DynamicTableMeta.resolveTableName(dsName, catalog, schema, table);
    }
    public static String qualifiedName(DynamicDatabase dialect, @Nullable String catalog, @Nullable String schema, String table) {
        return DynamicTableMeta.qualifiedName(dialect, catalog, schema, table);
    }
    public static boolean isView(@Nullable String dsName, String name) {
        return DynamicTableMeta.isView(dsName, name);
    }
    public static List<PhysicalTableColumn> importColumns(@Nullable String dsName, String table) {
        return DynamicTableMeta.importColumns(dsName, table);
    }
    public static List<PhysicalTableColumn> importColumns(@Nullable String dsName, @Nullable String catalog, @Nullable String schema, String table) {
        return DynamicTableMeta.importColumns(dsName, catalog, schema, table);
    }
    public static TableSpec importTableSpec(@Nullable String dsName, @Nullable String catalog, @Nullable String schema, String table) {
        return DynamicTableMeta.importTableSpec(dsName, catalog, schema, table);
    }
    public static List<TableIndexSpec> importIndexes(@Nullable String dsName, @Nullable String catalog, @Nullable String schema, String table) {
        return DynamicTableMeta.importIndexes(dsName, catalog, schema, table);
    }
    public static boolean hasRows(String table) {
        return DynamicTableMeta.hasRows(table);
    }
    public static String tableNameOrNull(Class<?> entityType) {
        return DynamicTableMeta.tableNameOrNull(entityType);
    }
    public static List<PlatformEncryptedColumn> platformEncryptedColumns(Class<?> entityType) {
        return DynamicTableMeta.platformEncryptedColumns(entityType);
    }
    public static List<PlatformEncryptedColumn> platformEncryptedColumns(@Nullable NameConversion nameConversion, Class<?> entityType) {
        return DynamicTableMeta.platformEncryptedColumns(nameConversion, entityType);
    }
    public static IndexDiff diffIndexes(@NonNull String table, @NonNull List<DynamicIndex> indexes) {
        return DynamicTableDiagnostics.diffIndexes(table, indexes);
    }
    public static IndexInspection inspectIndexes(@NonNull String table, @NonNull List<DynamicIndex> indexes) {
        return DynamicTableDiagnostics.inspectIndexes(table, indexes);
    }
    public static ColumnDiff diffColumns(@NonNull String table, @NonNull List<DynamicColumn> columns) {
        return DynamicTableDiagnostics.diffColumns(table, columns);
    }
    public static ColumnInspection inspectColumns(@NonNull String table, @NonNull List<DynamicColumn> columns) {
        return DynamicTableDiagnostics.inspectColumns(table, columns);
    }
    public static ColumnExpansion expandColumns(@NonNull String table, @NonNull List<DynamicColumn> columns) {
        return DynamicTableDiagnostics.expandColumns(table, columns);
    }
    public static ColumnNotNullEnforcement enforceNotNull(@NonNull String table, @NonNull List<DynamicColumn> columns) {
        return DynamicTableDiagnostics.enforceNotNull(table, columns);
    }
    static List<DynamicColumn> missingOf(Set<String> existingColumns, List<DynamicColumn> columns) {
        return DynamicTableSupport.missingOf(existingColumns, columns);
    }
    static List<DynamicColumn> entityColumns(NameConversion nameConversion, Class<?> entityType) {
        return DynamicTableSupport.entityColumns(nameConversion, entityType);
    }
    static EncryptType encryptTypeOf(@Nullable Encryption encryption) {
        return DynamicTableSupport.encryptTypeOf(encryption);
    }
    static String resolveIndexColumn(String field, List<DynamicColumn> columns, Map<String, String> fieldColumns, Class<?> entityType, String indexName) {
        return DynamicTableSupport.resolveIndexColumn(field, columns, fieldColumns, entityType, indexName);
    }
    static CreatePlan planCreateTable(DynamicDatabase dialect, String table, String tableComment, List<DynamicColumn> columns, @Nullable List<DynamicIndex> indexes) {
        return DynamicTablePhysical.planCreateTable(dialect, table, tableComment, columns, indexes);
    }
    static void dropPrimaryIndexes(Map<String, ActualIndex> actual, List<DynamicIndex> configured, @Nullable PrimaryKeyInfo primaryKey) {
        DynamicTablePhysical.dropPrimaryIndexes(actual, configured, primaryKey);
    }
    static IndexDiff indexDiffOf(IndexInspection inspection) {
        return DynamicTableIntrospect.indexDiffOf(inspection);
    }
    static ColumnDiff columnDiffOf(ColumnInspection inspection) {
        return DynamicTableIntrospect.columnDiffOf(inspection);
    }
    static EntityDiffItem columnDiffItem(DynamicDatabase dialect, String table, ColumnIssue issue, Map<String, DynamicColumn> declaredByName) {
        return DynamicTableIntrospect.columnDiffItem(dialect, table, issue, declaredByName);
    }
    static EntityDiffItem indexDiffItem(String table, IndexIssue issue) {
        return DynamicTableIntrospect.indexDiffItem(table, issue);
    }
    @Nullable static EntityDiffItem tableCommentDiffItem(DynamicDatabase dialect, String table, @Nullable String declared, @Nullable Map<String, String> tableComments) {
        return DynamicTableIntrospect.tableCommentDiffItem(dialect, table, declared, tableComments);
    }
    @Nullable static ColumnIssue nullableIssueOf(DynamicDatabase dialect, String table, DynamicColumn col, PhysicalColumn physical) {
        return DynamicTableTypeSupport.nullableIssueOf(dialect, table, col, physical);
    }
    static boolean capacityGrows(DynamicDatabase dialect, DynamicColumn col, PhysicalColumn physical) {
        return DynamicTableTypeSupport.capacityGrows(dialect, col, physical);
    }
    static String physicalDetail(PhysicalColumn physical) {
        return DynamicTableTypeSupport.physicalDetail(physical);
    }
    static TypeProblem columnTypeProblem(DynamicDatabase dialect, DynamicColumn col, PhysicalColumn physical) {
        return DynamicTableTypeSupport.columnTypeProblem(dialect, col, physical);
    }
    static List<PhysicalTableColumn> importColumns(Connection conn, DynamicDatabase dialect,
                                                   @Nullable String catalog, @Nullable String schema,
                                                   String table) throws SQLException {
        return DynamicTableMeta.importColumns(conn, dialect, catalog, schema, table);
    }
    static List<TableIndexSpec> importIndexes(Connection conn, @Nullable String catalog, @Nullable String schema,
                                              String table) throws SQLException {
        return DynamicTableMeta.importIndexes(conn, catalog, schema, table);
    }
}

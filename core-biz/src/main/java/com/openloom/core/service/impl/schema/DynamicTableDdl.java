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
import static com.openloom.core.service.impl.schema.DynamicTableTypeSupport.*;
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
class DynamicTableDdl {

    /**
     * 表是否存在（默认数据源，方言随库解析）
     *
     * @param table 物理表名
     * @return true=表已存在
     */
    public static boolean exists(String table) {
        return exists(DbUtils.getEasyEntityQuery(), table);
    }

    /**
     * 表是否存在（指定数据源，方言随库解析）
     *
     * @param db    目标数据源对应的 EasyEntityQuery
     * @param table 物理表名
     * @return true=表已存在
     */
    public static boolean exists(EasyEntityQuery db, String table) {
        return doExists(db, resolveDialect(db), table);
    }

    /**
     * 表是否存在（显式方言，SQL 仍在默认数据源执行）
     *
     * @param dialect 显式指定的数据库方言
     * @param table   物理表名
     * @return true=表已存在
     */
    public static boolean exists(DynamicDatabase dialect, String table) {
        return doExists(DbUtils.getEasyEntityQuery(), dialect, table);
    }

    /**
     * 建表（默认数据源；表已存在时报错；注释语句随主语句一并执行）
     *
     * @param table        物理表名
     * @param tableComment 表注释，可为空
     * @param columns      列定义全集
     */
    public static void createTable(String table, String tableComment, List<DynamicColumn> columns) {
        createTable(DbUtils.getEasyEntityQuery(), table, tableComment, columns);
    }

    /**
     * 建表并创建索引（默认数据源；表已存在时报错；索引随建表一并创建）
     * 单个索引创建失败不回滚已建好的表，失败原因与对应 SQL 通过返回值交回调用方
     *
     * @param table        物理表名
     * @param tableComment 表注释，可为空
     * @param columns      列定义全集
     * @param indexes      索引定义全集，可为空列表
     * @return 索引未能创建时的提示清单（方言不支持或执行失败），全部成功时为空列表
     */
    public static List<String> createTable(String table, String tableComment, List<DynamicColumn> columns, List<DynamicIndex> indexes) {
        var db = DbUtils.getEasyEntityQuery();
        return doCreateTable(db, resolveDialect(db), table, tableComment, columns, indexes);
    }

    /**
     * 建表（指定数据源，方言随库解析；表已存在时报错；注释语句随主语句一并执行）
     *
     * @param db           目标数据源对应的 EasyEntityQuery
     * @param table        物理表名
     * @param tableComment 表注释，可为空
     * @param columns      列定义全集
     */
    public static void createTable(EasyEntityQuery db, String table, String tableComment, List<DynamicColumn> columns) {
        doCreateTable(db, resolveDialect(db), table, tableComment, columns, List.of());
    }

    /**
     * 建表并创建索引（指定数据源，方言随库解析；表已存在时报错；单个索引创建失败不回滚已建好的表）
     *
     * @param db           目标数据源对应的 EasyEntityQuery
     * @param table        物理表名
     * @param tableComment 表注释，可为空
     * @param columns      列定义全集
     * @param indexes      索引定义全集，可为空列表
     * @return 索引未能创建时的提示清单（方言不支持或执行失败），全部成功时为空列表
     */
    public static List<String> createTable(EasyEntityQuery db, String table, String tableComment,
                                           List<DynamicColumn> columns, List<DynamicIndex> indexes) {
        return doCreateTable(db, resolveDialect(db), table, tableComment, columns, indexes);
    }

    /**
     * 建表（显式方言，SQL 在默认数据源执行；表已存在时报错；注释语句随主语句一并执行）
     *
     * @param dialect      显式指定的数据库方言
     * @param table        物理表名
     * @param tableComment 表注释，可为空
     * @param columns      列定义全集
     */
    public static void createTable(DynamicDatabase dialect, String table, String tableComment, List<DynamicColumn> columns) {
        doCreateTable(DbUtils.getEasyEntityQuery(), dialect, table, tableComment, columns, List.of());
    }

    /**
     * 补列（默认数据源；只增补表中缺失的列，不修改/删除已有列）
     *
     * @param table   物理表名
     * @param columns 列定义全集，与物理表逐列比对
     * @return 本次实际新增的列名清单，无新增时为空列表
     */
    public static List<String> syncColumns(String table, List<DynamicColumn> columns) {
        return syncColumns(DbUtils.getEasyEntityQuery(), table, columns);
    }

    /**
     * 补列（指定数据源，方言随库解析；只增补表中缺失的列，不修改/删除已有列）
     *
     * @param db      目标数据源对应的 EasyEntityQuery
     * @param table   物理表名
     * @param columns 列定义全集，与物理表逐列比对
     * @return 本次实际新增的列名清单，无新增时为空列表
     */
    public static List<String> syncColumns(EasyEntityQuery db, String table, List<DynamicColumn> columns) {
        return doSyncColumns(db, resolveDialect(db), table, columns);
    }

    /**
     * 补列（显式方言，SQL 在默认数据源执行；只增补表中缺失的列，不修改/删除已有列）
     *
     * @param dialect 显式指定的数据库方言
     * @param table   物理表名
     * @param columns 列定义全集，与物理表逐列比对
     * @return 本次实际新增的列名清单，无新增时为空列表
     */
    public static List<String> syncColumns(DynamicDatabase dialect, String table, List<DynamicColumn> columns) {
        return doSyncColumns(DbUtils.getEasyEntityQuery(), dialect, table, columns);
    }

    /**
     * 缺列检查（默认数据源，只读；与补列同口径逐列比对，但不执行任何 DDL，供状态查询类接口使用）
     *
     * @param table   物理表名
     * @param columns 列定义全集，与物理表逐列比对
     * @return 表中缺失的列名清单，无缺失时为空列表
     */
    public static List<String> missingColumns(String table, List<DynamicColumn> columns) {
        var db = DbUtils.getEasyEntityQuery();
        return missingOf(listColumns(db, resolveDialect(db), table), columns)
                .stream().map(DynamicColumn::getName).toList();
    }

    /**
     * 表注释同步（默认数据源；方言不支持或注释为空时跳过）
     *
     * @param table   物理表名
     * @param comment 表注释
     */
    public static void syncTableComment(String table, String comment) {
        syncTableComment(DbUtils.getEasyEntityQuery(), table, comment);
    }

    /**
     * 表注释同步（指定数据源，方言随库解析；方言不支持或注释为空时跳过）
     *
     * @param db      目标数据源对应的 EasyEntityQuery
     * @param table   物理表名
     * @param comment 表注释
     */
    public static void syncTableComment(EasyEntityQuery db, String table, String comment) {
        doSyncTableComment(db, resolveDialect(db), table, comment);
    }

    /**
     * 表注释同步（显式方言，SQL 在默认数据源执行；方言不支持或注释为空时跳过）
     *
     * @param dialect 显式指定的数据库方言
     * @param table   物理表名
     * @param comment 表注释
     */
    public static void syncTableComment(DynamicDatabase dialect, String table, String comment) {
        doSyncTableComment(DbUtils.getEasyEntityQuery(), dialect, table, comment);
    }

    /**
     * 删表（默认数据源；表不存在则忽略）
     *
     * @param table 物理表名
     */
    public static void dropTableIfExists(String table) {
        dropTableIfExists(DbUtils.getEasyEntityQuery(), table);
    }

    /**
     * 删表（指定数据源，方言随库解析；表不存在则忽略）
     *
     * @param db    目标数据源对应的 EasyEntityQuery
     * @param table 物理表名
     */
    public static void dropTableIfExists(EasyEntityQuery db, String table) {
        doDropTableIfExists(db, resolveDialect(db), table);
    }

    /**
     * 删表（显式方言，SQL 在默认数据源执行；表不存在则忽略）
     *
     * @param dialect 显式指定的数据库方言
     * @param table   物理表名
     */
    public static void dropTableIfExists(DynamicDatabase dialect, String table) {
        doDropTableIfExists(DbUtils.getEasyEntityQuery(), dialect, table);
    }

    // ===================== 数据库视图 =====================

    /**
     * 物理表是否存在（默认数据源，方言随库解析；只认表，同名视图不算。与 {@link #exists(String)} 的差别：
     * 后者沿用历史 existsSql 口径、部分方言把视图也计入，建视图判同名表冲突必须用本方法）
     *
     * @param table 物理表名
     * @return true=表已存在
     */
    public static boolean tableExists(String table) {
        return tableExists(DbUtils.getEasyEntityQuery(), table);
    }

    /**
     * 物理表是否存在（指定数据源，方言随库解析；只认表，同名视图不算）
     *
     * @param db    目标数据源对应的 EasyEntityQuery
     * @param table 物理表名
     * @return true=表已存在
     */
    public static boolean tableExists(EasyEntityQuery db, String table) {
        return existsByCount(db, resolveDialect(db).tableExistsSql(), table);
    }

    /**
     * 视图是否存在（默认数据源，方言随库解析；只认视图，同名物理表不算）
     *
     * @param view 视图名
     * @return true=视图已存在
     */
    public static boolean viewExists(String view) {
        return viewExists(DbUtils.getEasyEntityQuery(), view);
    }

    /**
     * 视图是否存在（指定数据源，方言随库解析；只认视图，同名物理表不算）
     *
     * @param db   目标数据源对应的 EasyEntityQuery
     * @param view 视图名
     * @return true=视图已存在
     */
    public static boolean viewExists(EasyEntityQuery db, String view) {
        return doViewExists(db, resolveDialect(db), view);
    }

    /**
     * 删视图（默认数据源；不存在则忽略）
     *
     * @param view 视图名
     */
    public static void dropViewIfExists(String view) {
        dropViewIfExists(DbUtils.getEasyEntityQuery(), view);
    }

    /**
     * 删视图（指定数据源，方言随库解析；不存在则忽略）
     *
     * @param db   目标数据源对应的 EasyEntityQuery
     * @param view 视图名
     */
    public static void dropViewIfExists(EasyEntityQuery db, String view) {
        doDropViewIfExists(db, resolveDialect(db), view);
    }

    /**
     * 建/替换视图（默认数据源；已存在同名视图先删后建，同名物理表不删；执行失败原样抛出，
     * 视图未变更或不存在半成品，由调用方在事务中回滚）
     *
     * @param view 视图名
     * @param ddl  方言生成的视图 DDL（create view 主语句，见 {@link DynamicDatabase#createViewSql}）
     * @throws ArgumentException 方言不支持视图时抛出
     */
    public static void createOrReplaceView(String view, List<String> ddl) {
        createOrReplaceView(DbUtils.getEasyEntityQuery(), view, ddl);
    }

    /**
     * 建/替换视图（指定数据源，方言随库解析；已存在同名视图先删后建，同名物理表不删）
     *
     * @param db   目标数据源对应的 EasyEntityQuery
     * @param view 视图名
     * @param ddl  方言生成的视图 DDL（create view 主语句，见 {@link DynamicDatabase#createViewSql}）
     * @throws ArgumentException 方言不支持视图时抛出
     */
    public static void createOrReplaceView(EasyEntityQuery db, String view, List<String> ddl) {
        doCreateOrReplaceView(db, resolveDialect(db), view, ddl);
    }

    /**
     * 视图是否存在
     *
     * @param db      执行查询的数据源
     * @param dialect 数据库方言
     * @param view    视图名
     * @return true=视图已存在
     */
    static boolean doViewExists(EasyEntityQuery db, DynamicDatabase dialect, String view) {
        return existsByCount(db, dialect.viewExistsSql(), view);
    }

    /**
     * 删视图（不存在则忽略）
     *
     * @param db      执行 DDL 的数据源
     * @param dialect 数据库方言
     * @param view    视图名
     */
    static void doDropViewIfExists(EasyEntityQuery db, DynamicDatabase dialect, String view) {
        if (doViewExists(db, dialect, view)) {
            var sql = dialect.dropViewSql(view);
            log.info("[dynamicTable][{}]执行DDL: {}", dialect, sql);
            execute(db, sql);
        }
    }

    /**
     * 建/替换视图（同名视图先删后建；语句按传入顺序执行）
     *
     * @param db      执行 DDL 的数据源
     * @param dialect 数据库方言
     * @param view    视图名
     * @param ddl     视图 DDL 语句清单
     */
    static void doCreateOrReplaceView(EasyEntityQuery db, DynamicDatabase dialect, String view, List<String> ddl) {
        if (doViewExists(db, dialect, view)) {
            var dropSql = dialect.dropViewSql(view);
            log.info("[dynamicTable][{}]执行DDL: {}", dialect, dropSql);
            execute(db, dropSql);
        }
        for (var sql : ddl) {
            log.info("[dynamicTable][{}]执行DDL: {}", dialect, sql);
            execute(db, sql);
        }
    }

    // ===================== 实体类驱动（@TableColumn） =====================

    /**
     * 表是否存在（默认数据源；仅读取实体中标注 @TableColumn 的字段，无注解字段不参与建表）
     *
     * @param entityType 实体类，表名取其（含父类链）easy-query @Table 注解
     * @return true=表已存在
     */
    public static boolean exists(Class<?> entityType) {
        return exists(DbUtils.getEasyEntityQuery(), entityType);
    }

    /**
     * 表是否存在（指定数据源，方言随库解析；仅读取实体中标注 @TableColumn 的字段，无注解字段不参与建表）
     *
     * @param db         目标数据源对应的 EasyEntityQuery
     * @param entityType 实体类，表名取其（含父类链）easy-query @Table 注解
     * @return true=表已存在
     */
    public static boolean exists(EasyEntityQuery db, Class<?> entityType) {
        return doExists(db, resolveDialect(db), resolveTableName(entityType));
    }

    /**
     * 建表（默认数据源；表已存在时报错；表注释取 @Table 的 comment；仅读取实体中标注 @TableColumn 的字段，无注解字段不参与建表）
     *
     * @param entityType 实体类，表名取其（含父类链）easy-query @Table 注解
     */
    public static void createTable(Class<?> entityType) {
        createTable(DbUtils.getEasyEntityQuery(), entityType);
    }

    /**
     * 建表（指定数据源，方言随库解析；表已存在时报错；表注释取 @Table 的 comment；仅读取实体中标注 @TableColumn 的字段，无注解字段不参与建表）
     * 无注解字段的默认列名按该数据源 easy-query 配置的 NameConversion 转换，未配置时与字段名一致
     *
     * @param db         目标数据源对应的 EasyEntityQuery
     * @param entityType 实体类，表名取其（含父类链）easy-query @Table 注解
     */
    public static void createTable(EasyEntityQuery db, @NonNull Class<?> entityType) {
        var nameConversion = resolveNameConversion(db);
        var table = resolveTableName(entityType);
        var columns = entityColumns(nameConversion, entityType);
        doCreateTable(db, resolveDialect(db), table, resolveTable(entityType).comment(), columns, entityIndexes(table, nameConversion, entityType, columns));
    }

    /**
     * 建表（指定数据源，方言随库解析；表已存在时报错）
     * 表名显式指定、不取实体 @Table 注解，适用于同结构分表场景：列/索引/表注释仍从实体派生——
     * 列取实体（含父类链）标注 @TableColumn 的字段，索引取 easy-query @TableIndex 注解，表注释取 @Table 的 comment；
     * 无注解字段的默认列名按该数据源 easy-query 配置的 NameConversion 转换，未配置时与字段名一致
     *
     * @param db         目标数据源对应的 EasyEntityQuery
     * @param table      物理表名
     * @param entityType 实体类，仅用于派生列/索引/注释
     */
    public static void createTable(EasyEntityQuery db, String table, @NonNull Class<?> entityType) {
        var nameConversion = resolveNameConversion(db);
        var columns = entityColumns(nameConversion, entityType);
        doCreateTable(db, resolveDialect(db), table, resolveTable(entityType).comment(), columns,
                entityIndexes(table, nameConversion, entityType, columns));
    }

    /**
     * 补列并扩容（默认数据源；补表中缺失的列，并对声明容量大于物理容量的字符串列自动扩容（可证明无损，口径同「同步到数据库」）；不修改/删除其他列；仅读取实体中标注 @TableColumn 的字段，无注解字段不参与建表）
     *
     * @param entityType 实体类，表名取其（含父类链）easy-query @Table 注解
     */
    public static void syncColumns(Class<?> entityType) {
        syncColumns(DbUtils.getEasyEntityQuery(), entityType);
    }

    /**
     * 补列并扩容（指定数据源，方言随库解析；补表中缺失的列，并对声明容量大于物理容量的字符串列自动扩容（可证明无损，口径同「同步到数据库」）；不修改/删除其他列；仅读取实体中标注 @TableColumn 的字段，无注解字段不参与建表）
     * 无注解字段的默认列名按该数据源 easy-query 配置的 NameConversion 转换，未配置时与字段名一致
     *
     * @param db         目标数据源对应的 EasyEntityQuery
     * @param entityType 实体类，表名取其（含父类链）easy-query @Table 注解
     */
    public static void syncColumns(EasyEntityQuery db, @NonNull Class<?> entityType) {
        doSyncEntityColumns(db, resolveDialect(db), resolveTableName(entityType), entityColumns(resolveNameConversion(db), entityType));
    }

    /**
     * 补列并扩容（指定数据源与物理表名；补表中缺失的列，并对声明容量大于物理容量的字符串列自动扩容（可证明无损，口径同「同步到数据库」）；不修改/删除其他列；仅读取实体中标注 @TableColumn 的字段）。
     * 表名显式指定、不取实体 @Table 注解，适用于同结构分表场景（对称 {@link #createTable(EasyEntityQuery, String, Class)}）
     *
     * @param db         目标数据源对应的 EasyEntityQuery
     * @param table      物理表名
     * @param entityType 实体类，仅用于派生列
     * @return 本次实际新增的列名清单，无新增时为空列表
     */
    public static List<String> syncColumns(EasyEntityQuery db, String table, @NonNull Class<?> entityType) {
        return doSyncEntityColumns(db, resolveDialect(db), table, entityColumns(resolveNameConversion(db), entityType));
    }

    /**
     * 删表（默认数据源；表不存在则忽略）
     *
     * @param entityType 实体类，表名取其（含父类链）easy-query @Table 注解
     */
    public static void dropTableIfExists(@NonNull Class<?> entityType) {
        dropTableIfExists(DbUtils.getEasyEntityQuery(), entityType);
    }

    /**
     * 删表（指定数据源，方言随库解析；表不存在则忽略）
     *
     * @param db         目标数据源对应的 EasyEntityQuery
     * @param entityType 实体类，表名取其（含父类链）easy-query @Table 注解
     */
    public static void dropTableIfExists(EasyEntityQuery db, @NonNull Class<?> entityType) {
        doDropTableIfExists(db, resolveDialect(db), resolveTableName(entityType));
    }

    /**
     * 索引比对同步（默认数据源；仅当实体声明了 easy-query {@link TableIndex} 且表已存在时生效）
     * 与物理表索引清单比对：缺少/定义不一致/多出的索引均只打印告警及对应 SQL（新增 create index、修改 drop+create、删除 drop index），由管理员手动执行，不做自动变更
     *
     * @param entityType 实体类，表名取其（含父类链）easy-query @Table 注解
     */
    public static void syncIndexes(@NonNull Class<?> entityType) {
        syncIndexes(DbUtils.getEasyEntityQuery(), entityType);
    }

    /**
     * 索引比对同步（指定数据源，方言随库解析；仅当实体声明了 easy-query {@link TableIndex} 且表已存在时生效）
     * 与物理表索引清单比对：缺少/定义不一致/多出的索引均只打印告警及对应 SQL（新增 create index、修改 drop+create、删除 drop index），由管理员手动执行，不做自动变更
     *
     * @param db         目标数据源对应的 EasyEntityQuery
     * @param entityType 实体类，表名取其（含父类链）easy-query @Table 注解
     */
    public static void syncIndexes(EasyEntityQuery db, @NonNull Class<?> entityType) {
        var nameConversion = resolveNameConversion(db);
        var table = resolveTableName(entityType);
        var columns = entityColumns(nameConversion, entityType);
        doSyncIndexes(db, resolveDialect(db), table, entityIndexes(table, nameConversion, entityType, columns));
    }

    /**
     * 索引比对同步（指定数据源与物理表名；仅当实体声明了 easy-query {@link TableIndex} 且表已存在时生效）。
     * 表名显式指定、不取实体 @Table 注解，适用于同结构分表场景（对称 {@link #createTable(EasyEntityQuery, String, Class)}）
     *
     * @param db         目标数据源对应的 EasyEntityQuery
     * @param table      物理表名
     * @param entityType 实体类，仅用于派生索引
     */
    public static void syncIndexes(EasyEntityQuery db, String table, @NonNull Class<?> entityType) {
        var nameConversion = resolveNameConversion(db);
        var columns = entityColumns(nameConversion, entityType);
        doSyncIndexes(db, resolveDialect(db), table, entityIndexes(table, nameConversion, entityType, columns));
    }

    /**
     * 主键同步（默认数据源；表已存在、实体声明了主键而物理表缺主键时补建）
     * <p>历史版本或外部脚本创建的旧表只补列不补主键，会一直缺主键；本方法用于启动同步时自愈，
     * 方言不支持在线补建主键时只告警并给出人工迁移提示</p>
     *
     * @param entityType 实体类，表名与主键列均取实体注解
     * @return 实际执行的 DDL；无需补建或补建失败时返回 null
     */
    public static String syncPrimaryKey(@NonNull Class<?> entityType) {
        return syncPrimaryKey(DbUtils.getEasyEntityQuery(), entityType);
    }

    /**
     * 主键同步（指定数据源；表已存在、实体声明了主键而物理表缺主键时补建）
     *
     * @param db         目标数据源对应的 EasyEntityQuery
     * @param entityType 实体类，表名与主键列均取实体注解
     * @return 实际执行的 DDL；无需补建或补建失败时返回 null
     */
    public static String syncPrimaryKey(EasyEntityQuery db, @NonNull Class<?> entityType) {
        var nameConversion = resolveNameConversion(db);
        var table = resolveTableName(entityType);
        var columns = entityColumns(nameConversion, entityType);
        return doSyncPrimaryKey(db, resolveDialect(db), table, columns);
    }
}

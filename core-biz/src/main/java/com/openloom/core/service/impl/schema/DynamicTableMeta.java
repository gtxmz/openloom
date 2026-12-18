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
class DynamicTableMeta {

    /**
     * 系统级目录/库名（选命名空间时排除，小写）
     */
    static final Set<String> SYSTEM_CATALOGS = Set.of(
            "information_schema", "mysql", "performance_schema", "sys",
            "master", "model", "msdb", "tempdb", "template0", "template1");

    /**
     * 系统级模式名（选命名空间时排除，小写）
     */
    static final Set<String> SYSTEM_SCHEMAS = Set.of(
            "information_schema", "pg_catalog", "pg_toast", "pg_temp_1", "sys", "outln", "system", "xdb");

    /**
     * 建表（默认数据源，脱离当前事务：DDL 走独立连接执行）
     * <p>
     * 用于「事务中途才发现要建表」的场景：MySQL/Oracle/达梦等库的 DDL 会隐式提交当前事务，
     * 在事务里建表会把它前面已写的 DML 全部提前提交。表不存在说明当前事务必然没写过它，
     * 独立连接不会与业务事务争元数据锁，因此这里是安全的（补列不适用：表已存在时可能已有写锁）。
     * 方言与默认数据源保持一致，列/索引/表注释仍从实体派生。
     *
     * @param table      物理表名
     * @param entityType 实体类，仅用于派生列/索引/注释
     */
    public static void createTableDetached(String table, @NonNull Class<?> entityType) {
        var db = DbUtils.getEasyEntityQuery();
        var dialect = resolveDialect(db);
        var nameConversion = resolveNameConversion(db);
        var columns = entityColumns(nameConversion, entityType);
        AssertUtils.isFalse(doExists(db, dialect, table), "表[" + table + "]已存在");
        var dataSource = DbUtils.getDataSource();
        try (var conn = dataSource.getConnection(); var stmt = conn.createStatement()) {
            for (var sql : dialect.createTableSql(table, resolveTable(entityType).comment(), columns)) {
                log.info("[dynamicTable][{}]执行DDL(独立连接): {}", dialect, sql);
                stmt.execute(sql);
            }
            //索引失败不影响已建好的表，与事务内建表口径一致：只记日志，由管理员手工补建
            for (var index : entityIndexes(table, nameConversion, entityType, columns)) {
                var sqls = dialect.createIndexDdl(table, index);
                for (var sql : sqls) {
                    try {
                        log.info("[dynamicTable][{}]执行DDL(独立连接): {}", dialect, sql);
                        stmt.execute(sql);
                    } catch (SQLException e) {
                        log.warn("[dynamicTable][{}]表[{}]的索引[{}]创建失败：{}，可手工执行：{}",
                                dialect, table, index.getName(), e.getMessage(), sql);
                        break;
                    }
                }
            }
        } catch (SQLException e) {
            throw new ArgumentException("建表[" + table + "]失败：" + e.getMessage());
        }
    }

    /**
     * 实体表结构差异检查（默认数据源，只读）
     *
     * @param db         目标数据源对应的 EasyEntityQuery
     * @param entityType 实体类，表名/列/索引/注释均取实体注解
     * @return 差异聚合结果
     */
    public static EntityDiff inspectEntity(EasyEntityQuery db, @NonNull Class<?> entityType) {
        return doInspectEntity(db, resolveDialect(db), entityType, null);
    }

    /**
     * 实体表结构差异检查（指定表注释快照，只读；批量扫描多表时先调一次 {@link #tableComments(EasyEntityQuery)} 复用）
     *
     * @param db            目标数据源对应的 EasyEntityQuery
     * @param entityType    实体类，表名/列/索引/注释均取实体注解
     * @param tableComments 全库表注释快照（表名小写 → 注释），可为 null（不核对表注释）
     * @return 差异聚合结果
     */
    public static EntityDiff inspectEntity(EasyEntityQuery db, @NonNull Class<?> entityType,
                                           @Nullable Map<String, String> tableComments) {
        return doInspectEntity(db, resolveDialect(db), entityType, tableComments);
    }

    /**
     * 读取全库表注释快照（指定数据源；批量扫描时读一次复用，避免每张表都查一遍系统目录）
     *
     * @param db 目标数据源对应的 EasyEntityQuery
     * @return 表名（小写）→ 表注释；方言无注释机制或读取失败时返回 null
     */
    @Nullable
    public static Map<String, String> tableComments(EasyEntityQuery db) {
        var dataSource = db.getRuntimeContext().getEasyQueryDataSource().getDefaultDataSource();
        if (dataSource == null) {
            return null;
        }
        try (var conn = dataSource.getConnection()) {
            return catalogTableComments(conn, resolveDialect(db));
        } catch (SQLException e) {
            log.warn("[dynamicTable]读取表注释快照失败，表注释不参与差异比对：{}", e.getMessage());
            return null;
        }
    }

    /**
     * 执行单条 DDL（差异页确认执行用；记录与同步路径一致的执行日志）
     *
     * @param db  执行语句的数据源
     * @param sql 待执行语句
     */
    public static void executeDdl(EasyEntityQuery db, String sql) {
        log.info("[dynamicTable][{}]执行DDL: {}", resolveDialect(db), sql);
        execute(db, sql);
    }

    /**
     * 默认数据源的数据库方言（业务动态表建在默认数据源上，判定索引可行性时无需显式传数据源）
     *
     * @return 解析到的方言
     * @throws com.openloom.common.exception.ArgumentException 数据库类型无法识别时抛出
     */
    public static DynamicDatabase currentDialect() {
        return resolveDialect(DbUtils.getEasyEntityQuery());
    }

    /**
     * 默认数据源的数据库方言，无法识别时返回 null
     * <p>识别依赖 easy-query 运行时的 ExpressionFactory 类型，配置为非受支持的 database 时会失败；
     * 索引可行性判定属于提示性质，不该因识别失败中断保存/同步，故由调用方回落与方言无关的兜底规则
     *
     * @return 解析到的方言；无法识别时为 null
     */
    @Nullable
    public static DynamicDatabase currentDialectOrNull() {
        try {
            return currentDialect();
        } catch (RuntimeException e) {
            log.warn("[dynamicTable]无法识别默认数据源的数据库类型，索引可行性判定回落通用规则：{}", e.getMessage());
            return null;
        }
    }

    /**
     * 属性名按默认数据源 easy-query 配置的 NameConversion 转换为物理列名
     * <p>map 族 API（mapQueryable/mapInsertable/mapUpdatable）不做命名转换、key 即物理列名，
     * 动态表内置审计列的物理列名统一由此推导，与实体建表路径（entityColumns→defaultColumnName）同源</p>
     *
     * @param property 实体属性名（如 Entity.Fields.createTime）
     * @return 物理列名；未配置 NameConversion 时与属性名一致
     */
    public static String columnName(String property) {
        var nameConversion = resolveNameConversion(DbUtils.getEasyEntityQuery());
        return nameConversion == null ? property : nameConversion.convert(property);
    }

    // ===================== 从已有数据库表导入（默认数据源） =====================

    /**
     * 读取默认数据源中当前用户可见的用户表清单（从已有数据库表导入数据模型用）
     * <p>按 JDBC 标准取 {@link DatabaseMetaData#getTables} 且仅 TABLE 类型（排除视图/系统表/同义词），
     * 表注释以方言系统目录为准（部分驱动的元数据 REMARKS 不可靠，见 {@link DynamicDatabase#tableCommentsSql()}），
     * 目录不可用时回退驱动元数据值；系统平台表（sys_ 前缀）的排除由调用方按业务规则过滤，本方法只负责如实读取</p>
     *
     * @return 表名（保留数据库原始大小写）→ 表注释（无注释为空串），按表名忽略大小写排序
     * @throws ArgumentException 默认数据源不可用或读取元数据失败时抛出
     */
    public static Map<String, String> userTables() {
        var db = DbUtils.getEasyEntityQuery();
        var dataSource = db.getRuntimeContext().getEasyQueryDataSource().getDefaultDataSource();
        if (dataSource == null) {
            throw new ArgumentException("默认数据源不可用");
        }
        var dialect = resolveDialect(db);
        var tables = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        try (var conn = dataSource.getConnection()) {
            var comments = catalogTableComments(conn, dialect);
            var metaData = conn.getMetaData();
            var catalog = conn.getCatalog();
            //schema 为 null 时由驱动按连接默认模式处理，MySQL 等无模式概念的库本就返回 null
            var schema = conn.getSchema();
            try (var rs = metaData.getTables(catalog, schema, "%", new String[]{"TABLE"})) {
                while (rs.next()) {
                    var name = rs.getString("TABLE_NAME");
                    if (StringUtils.isEmpty(name)) {
                        continue;
                    }
                    tables.put(name, resolveComment(rs.getString("REMARKS"), comments, name));
                }
            }
        } catch (SQLException e) {
            throw new ArgumentException("读取数据库表清单失败：" + e.getMessage());
        }
        return tables;
    }

    /**
     * 读取默认数据源中指定物理表的全部列元数据（从已有数据库表导入数据模型用）
     *
     * @param table 物理表名
     * @return 列元数据清单，按列序（ordinal）升序排列
     * @throws ArgumentException 默认数据源不可用、读取元数据失败或表不存在（无任何可读列）时抛出
     */
    public static List<PhysicalTableColumn> importColumns(String table) {
        return importColumns(null, table);
    }

    /**
     * 读取指定数据源中当前用户可见的表与视图清单（默认连接命名空间）
     *
     * @param dsName 数据源名称，可为空（空=默认数据源）
     * @return 表/视图元数据清单，按名称忽略大小写排序
     * @throws ArgumentException 数据源不可用或读取元数据失败时抛出
     */
    public static List<DyApiTableMeta> metaTables(@Nullable String dsName) {
        return metaTables(dsName, null, null, null);
    }

    /**
     * 读取指定数据源、指定命名空间内的表与视图清单（选表控件用）
     * <p>按 JDBC 标准取 {@link DatabaseMetaData#getTables} 且 types=[TABLE, VIEW]（排除系统表/同义词），
     * catalog/schema 为空时由驱动按连接默认命名空间处理；表注释以方言系统目录为准，
     * 目录不可用时回退驱动元数据值；系统平台表（sys_ 前缀）的排除由调用方按业务规则过滤，本方法只负责如实读取</p>
     *
     * @param dsName  数据源名称，可为空（空=默认数据源）
     * @param catalog 目录名，可为空（空=连接默认目录）
     * @param schema  模式名，可为空（空=连接默认模式）
     * @param keyword 名称关键字（忽略大小写包含匹配），可为空（空=不过滤）
     * @return 表/视图元数据清单，按名称忽略大小写排序
     * @throws ArgumentException 数据源不可用或读取元数据失败时抛出
     */
    public static List<DyApiTableMeta> metaTables(@Nullable String dsName, @Nullable String catalog,
                                                  @Nullable String schema, @Nullable String keyword) {
        var dataSource = resolveDataSource(dsName);
        var dialect = resolveDialect(dsName);
        var tables = new ArrayList<DyApiTableMeta>();
        var filter = StringUtils.isEmpty(keyword) ? null : keyword.trim().toLowerCase(Locale.ROOT);
        try (var conn = dataSource.getConnection()) {
            var comments = catalogTableComments(conn, dialect);
            var metaData = conn.getMetaData();
            var catalogName = StringUtils.isEmpty(catalog) ? conn.getCatalog() : catalog;
            //schema 为 null 时由驱动按连接默认模式处理，MySQL 等无模式概念的库本就返回 null
            var schemaName = StringUtils.isEmpty(schema) ? conn.getSchema() : schema;
            try (var rs = metaData.getTables(catalogName, schemaName, "%", new String[]{"TABLE", "VIEW"})) {
                while (rs.next()) {
                    var name = rs.getString("TABLE_NAME");
                    if (StringUtils.isEmpty(name)) {
                        continue;
                    }
                    if (filter != null && !name.toLowerCase(Locale.ROOT).contains(filter)) {
                        continue;
                    }
                    var tableType = rs.getString("TABLE_TYPE");
                    var comment = resolveComment(rs.getString("REMARKS"), comments, name);
                    //MySQL 视图的 TABLE_COMMENT 是固定占位值 VIEW（视图本身无注释语法），按无注释处理
                    if (dialect.viewCommentIsPlaceholder() && "VIEW".equalsIgnoreCase(comment)
                            && "VIEW".equalsIgnoreCase(tableType)) {
                        comment = "";
                    }
                    var meta = new DyApiTableMeta();
                    meta.setName(name);
                    meta.setComment(comment);
                    meta.setTableType(tableType);
                    tables.add(meta);
                }
            }
        } catch (SQLException e) {
            throw new ArgumentException("读取数据库表清单失败：" + e.getMessage());
        }
        tables.sort(Comparator.comparing(DyApiTableMeta::getName, String.CASE_INSENSITIVE_ORDER));
        return tables;
    }

    /**
     * 读取指定数据源的可选命名空间清单（目录 + 模式组合，选表控件第一级下拉用）
     * <p>按 JDBC 元数据合并：库级目录（MySQL/SQL Server）与模式（PG/Oracle/达梦/SQL Server）两种层级，
     * 系统库/系统模式（information_schema、pg_catalog、master 等）一律排除；无任何命名空间概念的数据源
     * （如 SQLite）返回空清单，由调用方回退为“当前连接默认命名空间”</p>
     *
     * @param dsName 数据源名称，可为空（空=默认数据源）
     * @return 命名空间清单（按显示名忽略大小写排序）
     * @throws ArgumentException 数据源不可用或读取元数据失败时抛出
     */
    public static List<TableNamespace> metaNamespaces(@Nullable String dsName) {
        var dataSource = resolveDataSource(dsName);
        var result = new LinkedHashMap<String, TableNamespace>();
        try (var conn = dataSource.getConnection()) {
            var metaData = conn.getMetaData();
            var schemas = new LinkedHashMap<String, List<String>>();
            try (var rs = metaData.getSchemas()) {
                while (rs.next()) {
                    var schema = rs.getString("TABLE_SCHEM");
                    if (StringUtils.isEmpty(schema) || SYSTEM_SCHEMAS.contains(schema.toLowerCase(Locale.ROOT))) {
                        continue;
                    }
                    var cat = "";
                    try {
                        var value = rs.getString("TABLE_CATALOG");
                        cat = value == null ? "" : value;
                    } catch (SQLException ignored) {
                        // 个别驱动的 getSchemas 不返回目录列
                    }
                    if (!cat.isEmpty() && SYSTEM_CATALOGS.contains(cat.toLowerCase(Locale.ROOT))) {
                        continue;
                    }
                    schemas.computeIfAbsent(cat, key -> new ArrayList<>()).add(schema);
                }
            }
            if (!schemas.isEmpty()) {
                for (var entry : schemas.entrySet()) {
                    var catalogName = entry.getKey().isEmpty() ? null : entry.getKey();
                    for (var schema : entry.getValue()) {
                        var label = catalogName == null ? schema : catalogName + "." + schema;
                        result.putIfAbsent(label, new TableNamespace(catalogName, schema, label));
                    }
                }
            } else {
                try (var rs = metaData.getCatalogs()) {
                    while (rs.next()) {
                        var cat = rs.getString("TABLE_CAT");
                        if (StringUtils.isEmpty(cat) || SYSTEM_CATALOGS.contains(cat.toLowerCase(Locale.ROOT))) {
                            continue;
                        }
                        result.putIfAbsent(cat, new TableNamespace(cat, null, cat));
                    }
                }
            }
        } catch (SQLException e) {
            throw new ArgumentException("读取数据库命名空间失败：" + e.getMessage());
        }
        var list = new ArrayList<>(result.values());
        list.sort(Comparator.comparing(TableNamespace::label, String.CASE_INSENSITIVE_ORDER));
        return list;
    }

    /**
     * 解析表的可查询限定名（按方言引用标识符拼接，供选表模式生成 SQL）
     * <p>层级按方言收敛：MySQL 族用 {@code 库.表}；SQL Server 用 {@code 库.模式.表}；
     * PG 族/Oracle/达梦等目录不可跨库引用，只用 {@code 模式.表}</p>
     *
     * @param dsName  数据源名称，可为空（空=默认数据源）
     * @param catalog 目录名，可为空
     * @param schema  模式名，可为空
     * @param table   表名（必填）
     * @return 限定名（保留名逐段引用）
     * @throws ArgumentException 数据源不可用、方言识别失败或表名为空时抛出
     */
    public static String resolveTableName(@Nullable String dsName, @Nullable String catalog,
                                          @Nullable String schema, String table) {
        AssertUtils.notEmpty(table, "表名不能为空");
        return qualifiedName(resolveDialect(dsName), catalog, schema, table);
    }

    /**
     * 解析表的可查询限定名（纯函数：方言已解析，按方言引用标识符拼接）
     * <p>层级按方言收敛：MySQL 族用 {@code 库.表}；SQL Server 用 {@code 库.模式.表}；
     * PG 族/Oracle/达梦等目录不可跨库引用，只用 {@code 模式.表}</p>
     *
     * @param dialect 数据库方言
     * @param catalog 目录名，可为空
     * @param schema  模式名，可为空
     * @param table   表名（必填）
     * @return 限定名（保留名逐段引用）
     */
    public static String qualifiedName(DynamicDatabase dialect, @Nullable String catalog,
                                       @Nullable String schema, String table) {
        AssertUtils.notEmpty(table, "表名不能为空");
        return dialect.qualifiedName(catalog, schema, table);
    }

    /**
     * 判断指定数据源中的数据库对象是否为视图（表绑定接口的写入限制判定用）
     *
     * @param dsName 数据源名称，可为空（空=默认数据源）
     * @param name   数据库对象名（忽略大小写匹配）
     * @return true=视图；false=物理表或对象不存在
     * @throws ArgumentException 数据源不可用或读取元数据失败时抛出
     */
    public static boolean isView(@Nullable String dsName, String name) {
        return metaTables(dsName).stream()
                .anyMatch(item -> item.getName().equalsIgnoreCase(name)
                        && "VIEW".equalsIgnoreCase(item.getTableType()));
    }

    /**
     * 读取指定数据源中指定物理表的全部列元数据（从已有数据库表导入数据模型用）
     * <p>列类型优先取方言系统目录查询（{@link DynamicDatabase#listColumnTypesSql()}）返回的真实类型定义，
     * 不经 JDBC 驱动翻译——MySQL 驱动默认会把 tinyint(1) 翻译成 BIT(1)，照驱动值映射会把布尔当成长度1的整数；
     * 未实现该查询的方言回退驱动翻译值。可空性/注释/列序恒取 {@link DatabaseMetaData#getColumns}</p>
     * <p>导入语义要求硬错误：与列类型比对的「读不到就跳过」不同，本方法任何读取失败都抛出，
     * 不允许静默降级出半份字段清单</p>
     *
     * @param dsName 数据源名称，可为空（空=默认数据源）
     * @param table  物理表名
     * @return 列元数据清单，按列序（ordinal）升序排列
     * @throws ArgumentException 数据源不可用、读取元数据失败或表不存在（无任何可读列）时抛出
     */
    public static List<PhysicalTableColumn> importColumns(@Nullable String dsName, String table) {
        return importColumns(dsName, null, null, table);
    }

    /**
     * 读取指定数据源、指定命名空间内指定物理表的全部列元数据（选表模式列勾选用）
     * <p>列类型优先取方言系统目录查询返回的真实类型定义，不经 JDBC 驱动翻译；
     * 未实现该查询的方言回退驱动翻译值。可空性/注释/列序恒取 {@link DatabaseMetaData#getColumns}</p>
     *
     * @param dsName  数据源名称，可为空（空=默认数据源）
     * @param catalog 目录名，可为空（空=连接默认目录）
     * @param schema  模式名，可为空（空=连接默认模式）
     * @param table   物理表名
     * @return 列元数据清单，按列序（ordinal）升序排列
     * @throws ArgumentException 数据源不可用、读取元数据失败或表不存在（无任何可读列）时抛出
     */
    public static List<PhysicalTableColumn> importColumns(@Nullable String dsName, @Nullable String catalog,
                                                          @Nullable String schema, String table) {
        var dataSource = resolveDataSource(dsName);
        var dialect = resolveDialect(dsName);
        try (var conn = dataSource.getConnection()) {
            return importColumns(conn, dialect, catalog, schema, table);
        } catch (SQLException e) {
            throw new ArgumentException("读取表[" + table + "]列元数据失败：" + e.getMessage());
        }
    }

    /**
     * 读取列元数据（显式连接与方言，供同进程组合读取与测试复用）
     *
     * @param conn    数据库连接
     * @param dialect 数据库方言
     * @param catalog 目录名，可为空（空=连接默认目录）
     * @param schema  模式名，可为空（空=连接默认模式）
     * @param table   物理表名
     * @return 列元数据清单，按列序（ordinal）升序排列
     * @throws SQLException         读取元数据失败时抛出
     * @throws ArgumentException    表不存在（无任何可读列）时抛出
     */
    static List<PhysicalTableColumn> importColumns(Connection conn, DynamicDatabase dialect,
                                                   @Nullable String catalog, @Nullable String schema,
                                                   String table) throws SQLException {
        var columns = new ArrayList<PhysicalTableColumn>();
        Map<String, PhysicalColumn> types = null;
        var typeSql = dialect.listColumnTypesSql();
        if (typeSql != null) {
            types = catalogColumns(conn, typeSql, table);
        }
        var metaData = conn.getMetaData();
        var catalogName = StringUtils.isEmpty(catalog) ? conn.getCatalog() : catalog;
        var schemaName = StringUtils.isEmpty(schema) ? conn.getSchema() : schema;
        var primaryKeys = new HashSet<String>();
        for (var key : readPrimaryKeyColumns(metaData, catalogName, schemaName, table)) {
            primaryKeys.add(key.toLowerCase());
        }
        try (var rs = metaData.getColumns(catalogName, schemaName, table, "%")) {
            while (rs.next()) {
                var name = rs.getString("COLUMN_NAME");
                if (StringUtils.isEmpty(name)) {
                    continue;
                }
                //目录查询命中时类型/精度/标度以真实类型定义为准，未命中（或方言未实现目录查询）回退驱动翻译值
                var physical = types == null ? null : types.get(name.toLowerCase());
                var typeName = physical != null ? physical.typeName() : rs.getString("TYPE_NAME");
                var size = physical != null ? physical.size() : intOrNull(rs, "COLUMN_SIZE");
                var scale = physical != null ? physical.scale() : intOrNull(rs, "DECIMAL_DIGITS");
                var nullable = !"NO".equalsIgnoreCase(rs.getString("IS_NULLABLE"));
                var remarks = rs.getString("REMARKS");
                columns.add(new PhysicalTableColumn(name, typeName == null ? "" : typeName, size, scale,
                        nullable, remarks, rs.getInt("ORDINAL_POSITION"),
                        primaryKeys.contains(name.toLowerCase())));
            }
        }
        if (columns.isEmpty()) {
            throw new ArgumentException("表[" + table + "]不存在或没有可读取的列");
        }
        //getColumns 的返回顺序规范上按 ORDINAL_POSITION，个别驱动不保证，导入字段排序必须稳定故显式排一次
        columns.sort(Comparator.comparingInt(PhysicalTableColumn::ordinal));
        return columns;
    }

    /**
     * 读取表结构规格（列语义类型 + 非主键索引，自动建表继承上游选表用）
     *
     * @param dsName  数据源名称，可为空（空=默认数据源）
     * @param catalog 目录名，可为空
     * @param schema  模式名，可为空
     * @param table   物理表名
     * @return 表结构规格（语义列类型 + 索引定义）
     * @throws ArgumentException 数据源不可用、读取失败或存在不支持映射的列类型时抛出
     */
    public static TableSpec importTableSpec(@Nullable String dsName, @Nullable String catalog,
                                            @Nullable String schema, String table) {
        var dataSource = resolveDataSource(dsName);
        var dialect = resolveDialect(dsName);
        try (var conn = dataSource.getConnection()) {
            var columns = importColumns(conn, dialect, catalog, schema, table);
            var indexes = importIndexes(conn, catalog, schema, table);
            var specs = new ArrayList<TableColumnSpec>(columns.size());
            for (var column : columns) {
                var mapping = PhysicalTypeMapper.map(dialect, column.typeName(), column.size(), column.scale());
                if (mapping == null) {
                    throw new ArgumentException("表[" + table + "]列[" + column.name() + "]类型[" + column.typeName()
                            + "]不支持自动建表继承");
                }
                specs.add(new TableColumnSpec(column.name(), mapping.kind(), mapping.length(), mapping.scale(),
                        !column.nullable() || column.primaryKey(), column.remarks(), column.primaryKey()));
            }
            return new TableSpec(specs, indexes);
        } catch (SQLException e) {
            throw new ArgumentException("读取表[" + table + "]结构失败：" + e.getMessage());
        }
    }

    /**
     * 读取物理表的非主键索引（自动建表继承源表索引用；主键背后的索引统一剔除）
     *
     * @param dsName  数据源名称，可为空（空=默认数据源）
     * @param catalog 目录名，可为空
     * @param schema  模式名，可为空
     * @param table   物理表名
     * @return 索引定义清单（真实索引名、唯一性、列顺序）
     * @throws ArgumentException 数据源不可用或读取失败时抛出
     */
    public static List<TableIndexSpec> importIndexes(@Nullable String dsName, @Nullable String catalog,
                                                     @Nullable String schema, String table) {
        var dataSource = resolveDataSource(dsName);
        try (var conn = dataSource.getConnection()) {
            return importIndexes(conn, catalog, schema, table);
        } catch (SQLException e) {
            throw new ArgumentException("读取表[" + table + "]索引元数据失败：" + e.getMessage());
        }
    }

    /**
     * 读取物理表的非主键索引（显式连接，供同进程组合读取与测试复用）
     *
     * @param conn    数据库连接
     * @param catalog 目录名，可为空（空=连接默认目录）
     * @param schema  模式名，可为空（空=连接默认模式）
     * @param table   物理表名
     * @return 索引定义清单
     * @throws SQLException 读取元数据失败时抛出
     */
    static List<TableIndexSpec> importIndexes(Connection conn, @Nullable String catalog, @Nullable String schema,
                                              String table) throws SQLException {
        var metaData = conn.getMetaData();
        var catalogName = StringUtils.isEmpty(catalog) ? conn.getCatalog() : catalog;
        var schemaName = StringUtils.isEmpty(schema) ? conn.getSchema() : schema;
        var names = new LinkedHashMap<String, String>();
        var uniques = new LinkedHashMap<String, Boolean>();
        var columns = new LinkedHashMap<String, List<IndexColumn>>();
        try (var rs = metaData.getIndexInfo(catalogName, schemaName, table, false, false)) {
            while (rs.next()) {
                var name = rs.getString("INDEX_NAME");
                var column = rs.getString("COLUMN_NAME");
                //tableIndexStatistic 是表统计伪索引；无列名/无索引名的行不构成可复制索引
                if (StringUtils.isEmpty(name) || StringUtils.isEmpty(column)
                        || rs.getShort("TYPE") == DatabaseMetaData.tableIndexStatistic) {
                    continue;
                }
                var key = name.toLowerCase();
                names.putIfAbsent(key, name);
                uniques.merge(key, !rs.getBoolean("NON_UNIQUE"), (left, right) -> left && right);
                columns.computeIfAbsent(key, k -> new ArrayList<>())
                        .add(new IndexColumn(rs.getShort("ORDINAL_POSITION"), column));
            }
        }
        var primary = readPrimaryKeyInfo(metaData, catalogName, schemaName, table);
        var result = new ArrayList<TableIndexSpec>();
        for (var entry : names.entrySet()) {
            var key = entry.getKey();
            var indexColumns = columns.getOrDefault(key, List.of()).stream()
                    .sorted(Comparator.comparingInt(IndexColumn::ordinal))
                    .map(IndexColumn::name).toList();
            if (indexColumns.isEmpty()) {
                continue;
            }
            var unique = Boolean.TRUE.equals(uniques.get(key));
            if (isPrimaryIndex(key, unique, indexColumns, primary)) {
                continue;
            }
            result.add(new TableIndexSpec(entry.getValue(), unique, indexColumns));
        }
        return result;
    }

    /**
     * 判断默认数据源中指定物理表是否已有数据（导入风险预检：有数据的表缺非空平台列时补列会失败）
     * <p>存在性探测：取一行常量即停（{@link DynamicTablePhysical#existsRowSql}），不做 count 全表扫描</p>
     * <p>表名直接拼进 SQL（表名无法参数化），调用方必须先用 {@link #userTables()} 白名单校验表名</p>
     *
     * @param table 物理表名
     * @return true=表内至少有一行数据
     * @throws ArgumentException 表不存在或查询失败时抛出
     */
    public static boolean hasRows(String table) {
        var db = DbUtils.getEasyEntityQuery();
        var dialect = resolveDialect(db);
        try {
            return selectOne(db, existsRowSql(dialect, table, null)) != null;
        } catch (RuntimeException e) {
            throw new ArgumentException("判断表[" + table + "]是否有数据失败：" + e.getMessage());
        }
    }

    /**
     * 解析实体（含父类链）的 @Table 物理表名；未标注 @Table 或表名为空时返回 null（遍历聚合场景跳过非实体类用）
     *
     * @param entityType 实体类
     * @return 物理表名；非 @Table 实体或表名为空返回 null
     */
    public static String tableNameOrNull(Class<?> entityType) {
        for (var c = entityType; c != null && c != Object.class; c = c.getSuperclass()) {
            var table = c.getAnnotation(Table.class);
            if (table != null) {
                return StringUtils.isEmpty(table.value()) ? null : table.value();
            }
        }
        return null;
    }

    /**
     * 解析实体（含父类链）上全部平台加密列：仅取标注 @Encryption 且策略可映射为 AES/TOKEN 的字段
     * 供系统平台加密列白名单（系统表/视图模型放行与实体同源的加密方式）使用
     *
     * @param entityType 实体类
     * @return 加密列清单（列名小写去重、子类字段覆盖父类）；无加密列时为空列表
     */
    public static List<PlatformEncryptedColumn> platformEncryptedColumns(Class<?> entityType) {
        return platformEncryptedColumns(resolveNameConversion(resolveEasyEntityQuery(null)), entityType);
    }

    /**
     * 解析实体（含父类链）上全部平台加密列（NameConversion 显式传入，供启动期聚合与单测使用）
     *
     * @param nameConversion 数据源 easy-query 配置的命名转换实现，可为 null（null 时默认列名与字段名一致）
     * @param entityType     实体类
     * @return 加密列清单（列名小写去重、子类字段覆盖父类）；无加密列时为空列表
     */
    public static List<PlatformEncryptedColumn> platformEncryptedColumns(@Nullable NameConversion nameConversion, Class<?> entityType) {
        var fieldByName = new LinkedHashMap<String, Field>();
        for (var c = entityType; c != null && c != Object.class; c = c.getSuperclass()) {
            for (var f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.isSynthetic()) {
                    continue;
                }
                fieldByName.putIfAbsent(f.getName(), f);
            }
        }
        var seen = new LinkedHashSet<String>();
        var columns = new ArrayList<PlatformEncryptedColumn>();
        for (var field : fieldByName.values()) {
            var encryptType = encryptTypeOf(field.getAnnotation(Encryption.class));
            if (!encryptType.encrypted()) {
                continue;
            }
            var ann = field.getAnnotation(TableColumn.class);
            var eqColumn = field.getAnnotation(Column.class);
            var columnName = ann != null && StringUtils.isNotEmpty(ann.name()) ? ann.name()
                    : defaultColumnName(field, eqColumn, nameConversion);
            if (seen.add(columnName.toLowerCase())) {
                //明文长度与实体建表回落同源（@TableColumn.length ≥ 0 优先，其次 @Column.length），未声明为 null
                var rawLength = ann != null && ann.length() >= 0 ? ann.length() : eqColumn != null ? eqColumn.length() : -1;
                columns.add(new PlatformEncryptedColumn(columnName, encryptType, rawLength >= 0 ? rawLength : null));
            }
        }
        return columns;
    }
}

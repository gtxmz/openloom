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
import com.openloom.core.kernel.dynamicTable.dialect.PagingStyle;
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
class DynamicTablePhysical {

    /**
     * 索引是否为主键背后的索引（名字命中，或唯一且列序列与主键完全一致）
     *
     * @param name    索引名（小写）
     * @param unique  是否唯一
     * @param columns 索引列（按列序）
     * @param primary 主键信息
     * @return true=主键索引
     */
    static boolean isPrimaryIndex(String name, boolean unique, List<String> columns, PrimaryKeyInfo primary) {
        if (primary.names().contains(name)) {
            return true;
        }
        if (!unique || primary.columns().isEmpty() || columns.size() != primary.columns().size()) {
            return false;
        }
        for (var i = 0; i < columns.size(); i++) {
            if (!columns.get(i).equalsIgnoreCase(primary.columns().get(i))) {
                return false;
            }
        }
        return true;
    }

    /**
     * 由元数据读取主键信息（索引名与主键列序列）
     *
     * @param metaData 元数据
     * @param catalog  目录名
     * @param schema   模式名
     * @param table    物理表名
     * @return 主键信息
     * @throws SQLException 读取失败时抛出
     */
    static PrimaryKeyInfo readPrimaryKeyInfo(DatabaseMetaData metaData, String catalog, String schema,
                                                     String table) throws SQLException {
        var names = new HashSet<String>();
        names.add("primary");
        var ordered = new ArrayList<PrimaryKeyColumn>();
        try (var rs = metaData.getPrimaryKeys(catalog, schema, table)) {
            while (rs.next()) {
                var name = rs.getString("PK_NAME");
                if (StringUtils.isNotEmpty(name)) {
                    names.add(name.toLowerCase());
                }
                var column = rs.getString("COLUMN_NAME");
                if (StringUtils.isNotEmpty(column)) {
                    ordered.add(new PrimaryKeyColumn(rs.getShort("KEY_SEQ"), column));
                }
            }
        }
        ordered.sort(Comparator.comparingInt(PrimaryKeyColumn::seq));
        return new PrimaryKeyInfo(names, ordered.stream().map(row -> row.column().toLowerCase()).toList());
    }

    /**
     * 索引列（元数据读取中间结构）
     *
     * @param ordinal 索引内列序
     * @param name    列名
     */
    record IndexColumn(short ordinal, String name) {
    }

    /**
     * 从结果集中读取整型列值，SQL NULL 或超出 int 表示范围（大文本容量如 longtext 的 2^32-1）返回 null
     *
     * @param rs     结果集，游标已定位到有效行
     * @param column 列名
     * @return 整型值；SQL NULL 或超范围为 null
     * @throws SQLException 读取失败时抛出
     */
    static Integer intOrNull(ResultSet rs, String column) throws SQLException {
        var value = rs.getLong(column);
        return rs.wasNull() || value < 0 || value > Integer.MAX_VALUE ? null : (int) value;
    }

    /**
     * 表是否存在
     *
     * @param db      执行查询的数据源
     * @param dialect 数据库方言
     * @param table   物理表名
     * @return true=表已存在
     */
    static boolean doExists(EasyEntityQuery db, DynamicDatabase dialect, String table) {
        return existsByCount(db, dialect.existsSql(), table);
    }

    /**
     * 按 count 行模型判定对象（表/视图）存在，对象名以 ? 参数传入；表与视图存在性查询共用的解析尾部
     *
     * @param db   执行查询的数据源
     * @param sql  存在性查询 SQL
     * @param name 表名/视图名
     * @return true=存在
     */
    static boolean existsByCount(EasyEntityQuery db, String sql, String name) {
        var row = selectOne(db, sql, name);
        if (row == null || row.isEmpty()) {
            return false;
        }
        var value = row.values().iterator().next();
        try {
            return value != null && Long.parseLong(String.valueOf(value)) > 0;
        } catch (NumberFormatException e) {
            return true;//非空非数字（如布尔形态）视为存在
        }
    }

    /**
     * 建表（表已存在时报错；注释语句随主语句一并执行；索引语句随建表一并执行）
     * 单个索引创建失败不回滚已建好的表，失败原因与 SQL 记入返回值，由调用方决定如何呈现
     *
     * @param db           执行 DDL 的数据源
     * @param dialect      数据库方言
     * @param table        物理表名
     * @param tableComment 表注释，可为空
     * @param columns      列定义全集
     * @param indexes      索引定义全集，可为空列表
     * @return 索引未能创建时的提示清单，全部成功时为空列表
     */
    static List<String> doCreateTable(EasyEntityQuery db, DynamicDatabase dialect, String table, String tableComment, List<DynamicColumn> columns, List<DynamicIndex> indexes) {
        AssertUtils.isFalse(doExists(db, dialect, table), "表[" + table + "]已存在");
        var plan = planCreateTable(dialect, table, tableComment, columns, indexes);
        try {
            for (var sql : plan.tableStatements()) {
                log.info("[dynamicTable][{}]执行DDL: {}", dialect, sql);
                execute(db, sql);
            }
        } catch (RuntimeException e) {
            //幂等建表：多实例同时启动时两个实例都能通过前置 exists 检查，后到者会撞上"表已存在"等 DDL 冲突；
            //建表失败后回查存在性，确认表已存在即视为成功并继续补索引，避免并发 DDL 冲突导致启动失败/表缺失
            if (doExists(db, dialect, table)) {
                log.warn("[dynamicTable][{}]表[{}]建表语句执行失败但表已存在（并发/多实例建表），按幂等成功继续建索引：{}",
                        dialect, table, e.getMessage());
            } else {
                throw e;
            }
        }
        var hints = new ArrayList<String>();
        for (var indexPlan : plan.indexPlans()) {
            if (indexPlan.statements().isEmpty()) {
                var hint = "表[" + table + "]的索引[" + indexPlan.indexName() + "]未创建：方言[" + dialect + "]不支持建索引";
                log.warn("[dynamicTable][{}]{}", dialect, hint);
                hints.add(hint);
                continue;
            }
            for (var sql : indexPlan.statements()) {
                try {
                    log.info("[dynamicTable][{}]执行DDL: {}", dialect, sql);
                    execute(db, sql);
                } catch (Exception e) {
                    //表已建好，索引失败只影响该索引：留下 SQL 让管理员修正配置后重新同步或手工执行；
                    //缺索引会直接放大查询开销，升级为 error 级别以便告警采集（不再只是 hint 文本）
                    var hint = "表[" + table + "]的索引[" + indexPlan.indexName() + "]创建失败：" + e.getMessage()
                            + "，可手工执行：" + sql;
                    log.error("[dynamicTable][{}]{}", dialect, hint, e);
                    hints.add(hint);
                    break;
                }
            }
        }
        return hints;
    }

    /**
     * 规划建表语句（纯函数：建表/注释语句与各索引 DDL 分组，供执行与测试共用）
     *
     * @param dialect      数据库方言
     * @param table        物理表名
     * @param tableComment 表注释，可为空
     * @param columns      列定义全集
     * @param indexes      索引定义全集，可为空
     * @return 语句计划
     */
    static CreatePlan planCreateTable(DynamicDatabase dialect, String table, String tableComment,
                                      List<DynamicColumn> columns, @Nullable List<DynamicIndex> indexes) {
        var indexPlans = new ArrayList<IndexPlan>();
        if (indexes != null) {
            for (var index : indexes) {
                indexPlans.add(new IndexPlan(index.getName(), dialect.createIndexDdl(table, index)));
            }
        }
        return new CreatePlan(dialect.createTableSql(table, tableComment, columns), indexPlans);
    }

    /**
     * 补列（只增补表中缺失的列，不修改/删除已有列；列注释随补列落地：内联方言在补列语句内，
     * COMMENT ON 方言在补列后追加独立注释语句）
     *
     * @param db      执行 DDL 的数据源
     * @param dialect 数据库方言
     * @param table   物理表名
     * @param columns 列定义全集，与物理表逐列比对
     * @return 本次实际新增的列名清单，无新增时为空列表
     */
    static List<String> doSyncColumns(EasyEntityQuery db, DynamicDatabase dialect, String table, List<DynamicColumn> columns) {
        var added = new ArrayList<String>();
        for (var col : missingOf(listColumns(db, dialect, table), columns)) {
            var sql = dialect.addColumnSql(table, col);
            log.info("[dynamicTable][{}]执行DDL: {}", dialect, sql);
            execute(db, sql);
            var commentSql = dialect.columnCommentSql(table, col);
            if (commentSql != null) {
                log.info("[dynamicTable][{}]执行DDL: {}", dialect, commentSql);
                execute(db, commentSql);
            }
            added.add(col.getName());
        }
        return added;
    }

    /**
     * 实体列同步（启动同步等实体注解路径用）：补缺列 + 对声明容量大于物理容量的字符串列自动扩容（口径同「同步到数据库」，缩减与类型变更仍不变更）
     *
     * @param db      执行 DDL 的数据源
     * @param dialect 数据库方言
     * @param table   物理表名
     * @param columns 实体列定义全集（toColumn 已按加密策略放大加密列长度为物理列长）
     * @return 本次实际新增的列名清单，无新增时为空列表
     */
    static List<String> doSyncEntityColumns(EasyEntityQuery db, DynamicDatabase dialect, String table, List<DynamicColumn> columns) {
        var added = doSyncColumns(db, dialect, table, columns);
        var expansion = doExpandColumns(db, dialect, table, columns);
        //实体路径没有返回值消费方，扩容说明落日志供启动观察（失败原因已在 doExpandColumns 内按列 warn）
        expansion.messages().forEach(message -> log.info("[dynamicTable][{}]{}", dialect, message));
        return added;
    }

    /**
     * 主键同步：实体声明了主键而物理表没有主键时补建（已存在即跳过）
     *
     * @param db      执行查询与 DDL 的数据源
     * @param dialect 数据库方言
     * @param table   物理表名
     * @param columns 实体列定义全集
     * @return 实际执行的 DDL；无需补建、读取失败或方言不支持时返回 null
     */
    static String doSyncPrimaryKey(EasyEntityQuery db, DynamicDatabase dialect, String table, List<DynamicColumn> columns) {
        var keyColumns = columns.stream().filter(DynamicColumn::isPrimaryKey).map(DynamicColumn::getName).toList();
        if (keyColumns.isEmpty()) {
            return null;
        }
        var actual = readPrimaryKeyColumns(db, table);
        if (actual == null) {
            log.warn("[dynamicTable][{}]表[{}]主键读取失败，跳过主键同步", dialect, table);
            return null;
        }
        if (!actual.isEmpty()) {
            return null;
        }
        var sql = dialect.addPrimaryKeySql(table, keyColumns);
        if (sql == null) {
            log.warn("[dynamicTable][{}]表[{}]缺少主键，当前方言不支持在线补建，请人工迁移（主键列：{}）", dialect, table, keyColumns);
            return null;
        }
        try {
            log.info("[dynamicTable][{}]执行DDL: {}", dialect, sql);
            execute(db, sql);
            return sql;
        } catch (Exception e) {
            //表已有主键但元数据读不到时会走到这里：只告警，不阻断启动
            log.warn("[dynamicTable][{}]表[{}]补建主键失败：{}，可手工执行：{}", dialect, table, e.getMessage(), sql);
            return null;
        }
    }

    /**
     * 读取物理表主键列（按 KEY_SEQ 排序）
     * <p>部分驱动（如 H2）对 catalog/schema 大小写敏感，目录不匹配时静默返回空，
     * 因此逐级放宽 catalog/schema 后重试；全部读取失败时返回 null，与"确实没有主键"的空列表区分</p>
     *
     * @param db    执行查询的数据源
     * @param table 物理表名
     * @return 主键列名；读取失败返回 null
     */
    @Nullable
    static List<String> readPrimaryKeyColumns(EasyEntityQuery db, String table) {
        var dataSource = db.getRuntimeContext().getEasyQueryDataSource().getDefaultDataSource();
        if (dataSource == null) {
            return null;
        }
        try (var conn = dataSource.getConnection()) {
            var metaData = conn.getMetaData();
            var catalog = conn.getCatalog();
            var schema = conn.getSchema();
            var columns = readPrimaryKeyColumns(metaData, catalog, schema, table);
            if (columns.isEmpty() && catalog != null) {
                columns = readPrimaryKeyColumns(metaData, null, schema, table);
            }
            if (columns.isEmpty() && schema != null) {
                columns = readPrimaryKeyColumns(metaData, null, null, table);
            }
            return columns;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 读取指定 catalog/schema 下的主键列
     *
     * @param metaData 数据库元数据
     * @param catalog  目录名，可为空
     * @param schema   模式名，可为空
     * @param table    物理表名
     * @return 主键列名（按 KEY_SEQ 排序），无主键时为空列表
     * @throws SQLException 读取元数据失败
     */
    static List<String> readPrimaryKeyColumns(DatabaseMetaData metaData, String catalog, String schema, String table) throws SQLException {
        var ordered = new ArrayList<PrimaryKeyColumn>();
        try (var rs = metaData.getPrimaryKeys(catalog, schema, table)) {
            while (rs.next()) {
                var column = rs.getString("COLUMN_NAME");
                if (StringUtils.isNotEmpty(column)) {
                    ordered.add(new PrimaryKeyColumn(rs.getShort("KEY_SEQ"), column));
                }
            }
        }
        ordered.sort(Comparator.comparingInt(PrimaryKeyColumn::seq));
        return ordered.stream().map(PrimaryKeyColumn::column).toList();
    }

    /**
     * 表注释同步（方言不支持表注释更新或注释为空时跳过）
     *
     * @param db      执行 DDL 的数据源
     * @param dialect 数据库方言
     * @param table   物理表名
     * @param comment 表注释
     */
    static void doSyncTableComment(EasyEntityQuery db, DynamicDatabase dialect, String table, String comment) {
        var sql = dialect.alterTableCommentSql(table, comment);
        if (sql == null) {
            return;
        }
        log.info("[dynamicTable][{}]执行DDL: {}", dialect, sql);
        execute(db, sql);
    }

    /**
     * 删表（不存在则忽略）
     *
     * @param db      执行 DDL 的数据源
     * @param dialect 数据库方言
     * @param table   物理表名
     */
    static void doDropTableIfExists(EasyEntityQuery db, DynamicDatabase dialect, String table) {
        if (doExists(db, dialect, table)) {
            var sql = dialect.dropTableSql(table);
            log.info("[dynamicTable][{}]执行DDL: {}", dialect, sql);
            execute(db, sql);
        }
    }

    /**
     * 索引比对同步（实体未声明索引或表不存在时静默跳过；读不到数据库索引现状时告警跳过）
     * 只比对打印，不执行任何索引变更
     *
     * @param db      执行查询的数据源
     * @param dialect 数据库方言
     * @param table   物理表名
     * @param indexes 实体声明的索引定义全集
     */
    static void doSyncIndexes(EasyEntityQuery db, DynamicDatabase dialect, String table, List<DynamicIndex> indexes) {
        if (indexes.isEmpty()) {
            return;
        }
        var diff = doDiffIndexes(db, dialect, table, indexes);
        //未核对的 SQL 只在本方法里可见（比对结论不带 SQL），不落日志就等于彻底丢失，管理员无从知道索引没建成
        diff.unverifiedSqls().forEach(sql -> log.warn("[dynamicTable][{}]表[{}]索引未核对，请人工确认后执行: {}", dialect, table, sql));
        diff.messages().forEach(message -> log.warn("[dynamicTable][{}]{}", dialect, message));
    }

    /**
     * 查询物理表当前实际存在的索引（三级降级：方言手写 SQL → JDBC 元数据 → 无法核对）
     * <p>手写 SQL 只覆盖 8 个方言，且各库的系统视图随版本变动（H2 2.x 重构过 INFORMATION_SCHEMA、
     * DuckDB 的 duckdb_indexes() 不返回列清单），故补一层 JDBC {@link DatabaseMetaData#getIndexInfo} 兜底，
     * 同时给已覆盖的方言当安全网。两级都拿不到现状时返回 null，由调用方转入「未核对」分支</p>
     * <p>两级各自 try/catch：本方法只服务于索引比对，异常穿透会让整个「同步到数据库」失败，
     * 而读取现状失败的正确后果只是「结论降级为无法核对」</p>
     *
     * @param db         执行查询的数据源
     * @param dialect    数据库方言
     * @param listSql    方言索引清单查询，方言未实现时为 null
     * @param table      物理表名
     * @param configured 实体声明的索引定义（声明了的索引不参与主键剔除）
     * @return 索引名（小写）→ 实际索引定义；无法读取数据库现状时为 null
     */
    @Nullable
    static Map<String, ActualIndex> actualIndexes(EasyEntityQuery db, DynamicDatabase dialect,
                                                          @Nullable String listSql, String table,
                                                          List<DynamicIndex> configured) {
        Map<String, ActualIndex> actual = null;
        if (listSql != null) {
            try {
                actual = parseIndexRows(selectList(db, listSql, table));
            } catch (RuntimeException e) {
                log.warn("[dynamicTable][{}]表[{}]按方言SQL读取索引清单失败，改用JDBC元数据: {}", dialect, table, e.getMessage());
            }
        }
        if (actual == null) {
            //ClickHouse/TDengine 既无手写 SQL 也读不到索引元数据，直接判定为无法核对，不去试必然失败的 JDBC 调用
            if (!dialect.indexCapability().metadataQueryable()) {
                return null;
            }
            try {
                actual = parseIndexRows(jdbcIndexRows(db, table));
            } catch (Exception e) {
                log.warn("[dynamicTable][{}]表[{}]按JDBC元数据读取索引清单失败，索引比对降级为无法核对: {}", dialect, table, e.getMessage());
                return null;
            }
        }
        dropPrimaryIndexes(actual, configured, primaryKeyInfo(db, table));
        return actual;
    }

    /**
     * 解析索引清单查询结果为索引定义映射（键为索引名小写；行已按索引名+列序号排序，列按行序追加）
     *
     * @param rows 索引清单行（取 index_name/non_unique/column_name 三列）
     * @return 索引名（小写）→ 实际索引定义
     */
    static Map<String, ActualIndex> parseIndexRows(List<Map<String, Object>> rows) {
        var byName = new LinkedHashMap<String, ActualIndex>();
        for (var row : rows) {
            var name = rowValue(row, "index_name");
            var column = rowValue(row, "column_name");
            if (StringUtils.isEmpty(name) || StringUtils.isEmpty(column)) {
                continue;
            }
            var actual = byName.computeIfAbsent(name.toLowerCase(),
                    k -> new ActualIndex(name, !"1".equals(rowValue(row, "non_unique")), new ArrayList<>()));
            actual.columns().add(column);
        }
        return byName;
    }

    /**
     * 用 JDBC 元数据读取索引清单，转成与方言手写 SQL 相同的四列行模型（index_name/non_unique/column_name/seq）
     *
     * @param db    执行查询的数据源
     * @param table 物理表名
     * @return 索引清单行，按索引名+列序排序
     * @throws SQLException 取连接或读元数据失败时抛出，由调用方降级
     */
    static List<Map<String, Object>> jdbcIndexRows(EasyEntityQuery db, String table) throws SQLException {
        var dataSource = db.getRuntimeContext().getEasyQueryDataSource().getDefaultDataSource();
        if (dataSource == null) {
            throw new SQLException("默认数据源不可用");
        }
        var rows = new ArrayList<Map<String, Object>>();
        try (var conn = dataSource.getConnection()) {
            var metaData = conn.getMetaData();
            var catalog = conn.getCatalog();
            //schema 为 null 时由驱动按连接默认模式处理，MySQL 等无模式概念的库本就返回 null
            var schema = conn.getSchema();
            //unique=false 取全部索引（唯一性由 NON_UNIQUE 列给出）；approximate=false 要求准确的列序而非近似统计
            try (var rs = metaData.getIndexInfo(catalog, schema, table, false, false)) {
                while (rs.next()) {
                    var name = rs.getString("INDEX_NAME");
                    var column = rs.getString("COLUMN_NAME");
                    //TYPE=tableIndexStatistic 的行是表统计伪索引而非真实索引；主键背后的索引由 actualIndexes 统一剔除
                    if (StringUtils.isEmpty(name) || StringUtils.isEmpty(column)
                            || rs.getShort("TYPE") == DatabaseMetaData.tableIndexStatistic) {
                        continue;
                    }
                    var row = new LinkedHashMap<String, Object>();
                    row.put("index_name", name);
                    row.put("non_unique", rs.getBoolean("NON_UNIQUE") ? "1" : "0");
                    row.put("column_name", column);
                    row.put("seq", rs.getShort("ORDINAL_POSITION"));
                    rows.add(row);
                }
            }
        }
        rows.sort(Comparator.comparing((Map<String, Object> row) -> String.valueOf(row.get("index_name")))
                .thenComparingInt(row -> (Short) row.get("seq")));
        return rows;
    }

    /**
     * 读取物理表主键信息（索引名与主键列序列）
     * <p>各库主键索引命名不统一（MySQL=PRIMARY、H2=PRIMARY_KEY_*、PostgreSQL=&lt;表&gt;_pkey），
     * 而 JDBC {@code getPrimaryKeys} 的 PK_NAME 在部分库返回的是约束名（如 H2 的 CONSTRAINT_*），
     * 只靠名字剔除会在这些库上把主键索引误判成「配置外的索引」，故连主键列一并读出，
     * 由 {@link #dropPrimaryIndexes} 按「唯一 + 列序列」兜底识别</p>
     *
     * @param db    执行查询的数据源
     * @param table 物理表名
     * @return 主键信息；数据源不可用或读取失败时返回 null（调用方退化为只按名字剔除）
     */
    @Nullable
    static PrimaryKeyInfo primaryKeyInfo(EasyEntityQuery db, String table) {
        var dataSource = db.getRuntimeContext().getEasyQueryDataSource().getDefaultDataSource();
        if (dataSource == null) {
            return null;
        }
        try (var conn = dataSource.getConnection()) {
            var metaData = conn.getMetaData();
            var names = new HashSet<String>();
            names.add("primary");
            var ordered = new ArrayList<PrimaryKeyColumn>();
            try (var rs = metaData.getPrimaryKeys(conn.getCatalog(), conn.getSchema(), table)) {
                while (rs.next()) {
                    var name = rs.getString("PK_NAME");
                    if (StringUtils.isNotEmpty(name)) {
                        names.add(name.toLowerCase());
                    }
                    var column = rs.getString("COLUMN_NAME");
                    if (StringUtils.isNotEmpty(column)) {
                        ordered.add(new PrimaryKeyColumn(rs.getShort("KEY_SEQ"), column));
                    }
                }
            }
            ordered.sort(Comparator.comparingInt(PrimaryKeyColumn::seq));
            var columns = ordered.stream().map(row -> row.column().toLowerCase()).toList();
            return new PrimaryKeyInfo(names, columns);
        } catch (Exception e) {
            //读不到主键只影响噪音剔除，不影响索引增删判定，不打断比对
            return null;
        }
    }

    /**
     * 剔除主键背后的索引：JDBC 元数据与手写 SQL 都会把主键索引一并返回，不剔除就会在比对结论里
     * 多出一条「存在配置外的索引」噪音，并给出会删掉主键索引的错误建议
     * <p>识别口径跨库一致：索引名已被识别为主键名，或「唯一索引且列序列与主键列完全一致」；
     * 实体显式声明了该索引名时保留，避免把配置中的索引误当成主键吞掉</p>
     *
     * @param actual     数据库实际索引（键为小写索引名），原地剔除
     * @param configured 实体声明的索引定义
     * @param primaryKey 主键信息，null 时只按名字剔除（读不到主键元数据的降级路径）
     */
    static void dropPrimaryIndexes(Map<String, ActualIndex> actual, List<DynamicIndex> configured,
                                   @Nullable PrimaryKeyInfo primaryKey) {
        var configuredNames = new HashSet<String>();
        for (var index : configured) {
            configuredNames.add(index.getName().toLowerCase());
        }
        var keyColumns = primaryKey == null ? List.<String>of() : primaryKey.columns();
        var keyNames = primaryKey == null ? Set.of("primary") : primaryKey.names();
        actual.entrySet().removeIf(entry -> {
            var index = entry.getValue();
            if (keyNames.contains(entry.getKey())) {
                return true;
            }
            if (!index.unique() || configuredNames.contains(entry.getKey())
                    || keyColumns.isEmpty() || index.columns().size() != keyColumns.size()) {
                return false;
            }
            for (var i = 0; i < keyColumns.size(); i++) {
                if (!index.columns().get(i).equalsIgnoreCase(keyColumns.get(i))) {
                    return false;
                }
            }
            return true;
        });
    }

    /**
     * 从查询结果行中按列名取值（列名忽略大小写）
     *
     * @param row 查询结果行
     * @param key 列名
     * @return 列值字符串，行为空、列不存在或值为 null 返回 null
     */
    static String rowValue(Map<String, Object> row, String key) {
        if (row == null) {
            return null;
        }
        for (var entry : row.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(key) && entry.getValue() != null) {
                return String.valueOf(entry.getValue());
            }
        }
        return null;
    }

    /**
     * 主键列行
     *
     * @param seq    主键内列序（KEY_SEQ）
     * @param column 列名（数据库原始大小写）
     */
    record PrimaryKeyColumn(short seq, String column) {
    }

    /**
     * 查询物理表当前实际的列类型
     * <p>优先走 {@link DynamicDatabase#listColumnTypesSql()} 的方言系统目录查询（返回库的真实类型定义，
     * 不经 JDBC 驱动翻译——驱动元数据是翻译后的视角，MySQL 默认 tinyInt1isBit 会把 tinyint(1) 报成 BIT(1) 造成比对误报）；
     * 未实现手写查询的方言回退 {@link DatabaseMetaData#getColumns}。
     * 失败只降级不出错：读取现状失败的正确后果是「列类型比对跳过」，异常穿透会让整个「同步到数据库」失败</p>
     *
     * @param db      执行查询的数据源
     * @param dialect 数据库方言
     * @param table   物理表名
     * @return 列名（小写）→ 实际列元数据；读取失败时为 null
     */
    @Nullable
    static Map<String, PhysicalColumn> actualColumns(EasyEntityQuery db, DynamicDatabase dialect, String table) {
        try {
            var dataSource = db.getRuntimeContext().getEasyQueryDataSource().getDefaultDataSource();
            if (dataSource == null) {
                throw new SQLException("默认数据源不可用");
            }
            try (var conn = dataSource.getConnection()) {
                var sql = dialect.listColumnTypesSql();
                return sql == null ? metadataColumns(conn, table) : catalogColumns(conn, sql, table);
            }
        } catch (Exception e) {
            log.warn("[dynamicTable][{}]表[{}]读取列元数据失败，列类型比对降级为跳过: {}", dialect, table, e.getMessage());
            return null;
        }
    }

    /**
     * 方言系统目录查询读取实际列（手写 SQL 返回 column_name/type_name/size/scale，第五列可选为可空性，按列序号取值）
     * <p>size 读到超出 int 表示范围的值（大文本类型的容量，如 MySQL longtext 的 2^32-1）时置 null，不参与精度比对</p>
     *
     * @param conn  数据库连接
     * @param sql   方言列类型清单查询（{@link DynamicDatabase#listColumnTypesSql()}）
     * @param table 物理表名
     * @return 列名（小写）→ 实际列元数据
     * @throws SQLException 查询执行失败时抛出
     */
    static Map<String, PhysicalColumn> catalogColumns(Connection conn, String sql, String table) throws SQLException {
        var byName = new LinkedHashMap<String, PhysicalColumn>();
        try (var ps = conn.prepareStatement(sql)) {
            ps.setString(1, table);
            try (var rs = ps.executeQuery()) {
                var hasNullable = rs.getMetaData().getColumnCount() >= 5;
                while (rs.next()) {
                    var name = rs.getString(1);
                    if (StringUtils.isEmpty(name)) {
                        continue;
                    }
                    var typeName = rs.getString(2);
                    //size 用 long 读：大文本类型的容量超出 int 范围，驱动对 getInt 直接抛 outside of valid range
                    var size = rs.getLong(3);
                    var sizeNull = rs.wasNull() || size < 0 || size > Integer.MAX_VALUE;
                    var scale = rs.getInt(4);
                    var scaleNull = rs.wasNull();
                    var nullable = hasNullable ? parseNullable(rs.getString(5)) : null;
                    byName.put(name.toLowerCase(), new PhysicalColumn(name, typeName == null ? "" : typeName,
                            sizeNull ? null : (int) size, scaleNull ? null : scale, nullable));
                }
            }
        }
        return byName;
    }

    /**
     * 解析各方言目录返回的可空性文本（IS_NULLABLE/YES-NO、SQLite notnull 的 0-1）
     *
     * @param value 目录原值
     * @return true=可空；false=不可空；null=读不到或无法识别
     */
    @Nullable
    static Boolean parseNullable(@Nullable String value) {
        if (StringUtils.isEmpty(value)) {
            return null;
        }
        return switch (value.trim().toUpperCase()) {
            case "YES", "Y", "TRUE", "1" -> true;
            case "NO", "N", "FALSE", "0" -> false;
            default -> null;
        };
    }

    /**
     * 方言系统目录查询读取全库表注释（手写 SQL 固定返回 table_name/table_comment 两列，按列序号取值）
     * <p>失败只降级不出错：注释读不到的正当代价是沿用驱动元数据值，异常穿透会让整个读表清单流程失败；
     * 目录值为 NULL 的表按无注释记空串（目录是注释的权威来源，目录说没有就是没有）</p>
     *
     * @param conn    数据库连接
     * @param dialect 数据库方言
     * @return 表名（小写）→ 表注释；方言无注释机制（查询 SQL 为 null）或读取失败时为 null
     */
    @Nullable
    static Map<String, String> catalogTableComments(Connection conn, DynamicDatabase dialect) {
        var sql = dialect.tableCommentsSql();
        if (sql == null) {
            return null;
        }
        try (var ps = conn.prepareStatement(sql); var rs = ps.executeQuery()) {
            var byName = new HashMap<String, String>();
            while (rs.next()) {
                var name = rs.getString(1);
                if (StringUtils.isEmpty(name)) {
                    continue;
                }
                var comment = rs.getString(2);
                byName.put(name.toLowerCase(), comment == null ? "" : comment);
            }
            return byName;
        } catch (SQLException e) {
            log.warn("[dynamicTable][{}]读取表注释目录失败，表注释回退驱动元数据: {}", dialect, e.getMessage());
            return null;
        }
    }

    /**
     * 解析表注释：系统目录命中（按表名忽略大小写）时以目录值为准，未命中回退驱动元数据值
     *
     * @param driven   驱动元数据读到的注释值，可为 null
     * @param comments 系统目录注释（表名小写 → 注释），可为 null（方言无目录查询或读取失败）
     * @param name     表名
     * @return 表注释，无注释为空串
     */
    static String resolveComment(@Nullable String driven, @Nullable Map<String, String> comments, String name) {
        var fromCatalog = comments == null ? null : comments.get(name.toLowerCase());
        var value = fromCatalog != null ? fromCatalog : driven;
        return StringUtils.isNotEmpty(value) ? value : "";
    }

    /**
     * JDBC 元数据兜底读取实际列（未实现系统目录查询的方言：H2/DuckDB/ClickHouse/TDengine/SQL92）
     *
     * @param conn  数据库连接
     * @param table 物理表名
     * @return 列名（小写）→ 实际列元数据
     * @throws SQLException 元数据读取失败时抛出
     */
    static Map<String, PhysicalColumn> metadataColumns(Connection conn, String table) throws SQLException {
        var byName = new LinkedHashMap<String, PhysicalColumn>();
        var metaData = conn.getMetaData();
        var catalog = conn.getCatalog();
        //schema 为 null 时由驱动按连接默认模式处理，MySQL 等无模式概念的库本就返回 null
        var schema = conn.getSchema();
        try (var rs = metaData.getColumns(catalog, schema, table, "%")) {
            while (rs.next()) {
                var name = rs.getString("COLUMN_NAME");
                if (StringUtils.isEmpty(name)) {
                    continue;
                }
                var typeName = rs.getString("TYPE_NAME");
                var size = rs.getInt("COLUMN_SIZE");
                var sizeNull = rs.wasNull();
                var scale = rs.getInt("DECIMAL_DIGITS");
                var scaleNull = rs.wasNull();
                var nullable = parseNullable(rs.getString("IS_NULLABLE"));
                byName.put(name.toLowerCase(), new PhysicalColumn(name, typeName == null ? "" : typeName,
                        sizeNull ? null : size, scaleNull ? null : scale, nullable));
            }
        }
        return byName;
    }

    /**
     * 查询物理表的列名清单
     *
     * @param db      执行查询的数据源
     * @param dialect 数据库方言
     * @param table   物理表名
     * @return 列名集合（保留原大小写，比对时调用方自行忽略大小写）
     */
    static Set<String> listColumns(EasyEntityQuery db, DynamicDatabase dialect, String table) {
        var names = new HashSet<String>();
        for (var row : selectList(db, dialect.listColumnsSql(), table)) {
            if (row != null && !row.isEmpty()) {
                var value = row.values().iterator().next();
                if (value != null) {
                    names.add(String.valueOf(value));
                }
            }
        }
        return names;
    }

    /**
     * 存在性探测 SQL：取一行常量即停，不做 count 全表扫描
     * <p>行数上限子句按方言生成：SQL Server 走前置 {@code top 1}（{@link DynamicDatabase#topRowLimitSupported()}）；
     * Oracle/达梦走 {@code where rownum <= 1}（{@link PagingStyle#ROWNUM}，11g 也支持）；
     * 其余方言用 {@link DynamicDatabase#rowLimitSuffix(int)}（{@code limit 1} / {@code fetch first 1 rows only}）</p>
     *
     * @param dialect 数据库方言
     * @param table   物理表名（此处按方言加引用；调用方仍须先做表名白名单校验）
     * @param where   附加过滤条件（已含列引用，可空）
     * @return 存在性探测 SQL
     */
    static String existsRowSql(DynamicDatabase dialect, String table, @Nullable String where) {
        var quoteTable = dialect.quote(table);
        var hasWhere = StringUtils.isNotEmpty(where);
        //SQL Server：行数上限是前置 top 子句
        if (dialect.topRowLimitSupported()) {
            return "select top 1 1 from " + quoteTable + (hasWhere ? " where " + where : "");
        }
        var query = "select 1 from " + quoteTable + (hasWhere ? " where " + where : "");
        //Oracle/达梦：rownum 与过滤条件同层（rownum 不能出现在 having/order by 之后）
        if (dialect.pagingStyle() == PagingStyle.ROWNUM) {
            return query + (hasWhere ? " and rownum <= 1" : " where rownum <= 1");
        }
        return query + dialect.rowLimitSuffix(1);
    }

    /**
     * 单行带参查询
     *
     * @param db   执行查询的数据源
     * @param sql  SQL 语句，占位符使用 ?
     * @param args 与占位符一一对应的参数
     * @return 首行结果，无结果返回 null
     */
    static Map<String, Object> selectOne(EasyEntityQuery db, String sql, Object... args) {
        var rows = db.sqlQueryMap(sql, Arrays.asList(args));
        return rows == null || rows.isEmpty() ? null : rows.getFirst();
    }

    /**
     * 多行带参查询
     *
     * @param db   执行查询的数据源
     * @param sql  SQL 语句，占位符使用 ?
     * @param args 与占位符一一对应的参数
     * @return 结果行列表，无结果返回空列表
     */
    static List<Map<String, Object>> selectList(EasyEntityQuery db, String sql, Object... args) {
        var rows = db.sqlQueryMap(sql, Arrays.asList(args));
        return rows == null ? List.of() : rows;
    }

    /**
     * 执行 DDL/写入语句
     *
     * @param db  执行语句的数据源
     * @param sql SQL 语句，占位符使用 ?
     */
    static void execute(EasyEntityQuery db, String sql) {
        db.sqlExecute(sql, new ArrayList<>());
    }
}

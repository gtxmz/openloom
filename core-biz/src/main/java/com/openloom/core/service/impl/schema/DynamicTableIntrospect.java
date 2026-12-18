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
class DynamicTableIntrospect {

    /**
     * 索引比对结果聚合（同步/启动检查路径专用）
     *
     * @param db      执行查询的数据源
     * @param dialect 数据库方言
     * @param table   物理表名
     * @param indexes 期望的索引定义全集
     * @return 已核对/未核对的待手工执行 SQL 与比对结论
     */
    static IndexDiff doDiffIndexes(EasyEntityQuery db, DynamicDatabase dialect, String table, List<DynamicIndex> indexes) {
        return indexDiffOf(doInspectIndexes(db, dialect, table, indexes));
    }

    /**
     * 索引结构检查（表不存在时返回空结果；只检查不执行任何索引变更）
     *
     * @param db      执行查询的数据源
     * @param dialect 数据库方言
     * @param table   物理表名
     * @param indexes 期望的索引定义全集
     * @return 逐索引差异项与降级说明
     */
    static IndexInspection doInspectIndexes(EasyEntityQuery db, DynamicDatabase dialect, String table, List<DynamicIndex> indexes) {
        if (!doExists(db, dialect, table)) {
            return IndexInspection.missingTable();
        }
        var actual = actualIndexes(db, dialect, dialect.listIndexesSql(), table, indexes);
        if (actual == null) {
            //读不到数据库现状就无从比对：仍把配置翻译成建索引 SQL，但必须走未核对清单，
            //否则「可能早就存在的索引」会被当成「确认缺少的索引」交回管理员一键执行
            var notice = "表[" + table + "]索引比对跳过：无法从数据库[" + dialect.displayName() + "]读取索引清单，以下 SQL 未经核对，请人工确认后再执行";
            var issues = new ArrayList<IndexIssue>();
            for (var index : indexes) {
                var sqls = dialect.createIndexDdl(table, index);
                var messages = new ArrayList<String>();
                if (sqls.isEmpty()) {
                    messages.add("表[" + table + "]索引[" + index.getName() + "]无法生成 SQL：方言[" + dialect + "]不支持建索引");
                }
                issues.add(new IndexIssue(IndexIssue.Kind.UNVERIFIED, index.getName(), indexDetail(index), null,
                        messages, List.of(), sqls, null, false));
            }
            return new IndexInspection(true, false, notice, issues);
        }
        var issues = new ArrayList<IndexIssue>();
        for (var index : indexes) {
            var kind = index.isUnique() ? "唯一" : "普通";
            var columns = String.join(", ", index.getColumns());
            var createSqls = dialect.createIndexDdl(table, index);
            var dbIndex = actual.get(index.getName().toLowerCase());
            if (dbIndex == null) {
                var messages = new ArrayList<String>();
                messages.add("表[" + table + "]缺少" + kind + "索引[" + index.getName() + "]（列：" + columns + "）");
                issues.add(new IndexIssue(IndexIssue.Kind.MISSING, index.getName(), indexDetail(index), null, messages,
                        createSqls, List.of(), null, false));
            } else if (!dbIndex.matches(index)) {
                var messages = new ArrayList<String>();
                messages.add("表[" + table + "]索引[" + index.getName() + "]与配置不一致（配置列：" + columns
                        + "；数据库列：" + String.join(", ", dbIndex.columns()) + "）");
                var sqls = new ArrayList<String>();
                var dropSql = dialect.dropIndexSql(table, dbIndex.name());
                if (dropSql != null) {
                    sqls.add(dropSql);
                }
                sqls.addAll(createSqls);
                issues.add(new IndexIssue(IndexIssue.Kind.MISMATCH, index.getName(), indexDetail(index), indexDetail(dbIndex),
                        messages, sqls, List.of(), null, false));
            }
        }
        for (var dbIndex : actual.values()) {
            if (indexes.stream().noneMatch(i -> i.getName().equalsIgnoreCase(dbIndex.name()))) {
                //删除语句只写进结论不进待执行清单：多出的索引可能是管理员为别的用途手工建的，一并执行会误删
                var dropSql = dialect.dropIndexSql(table, dbIndex.name());
                var messages = new ArrayList<String>();
                messages.add("表[" + table + "]存在配置外的索引[" + dbIndex.name() + "]（列：" + String.join(", ", dbIndex.columns())
                        + "），若非手工创建可考虑删除：" + dropSql);
                issues.add(new IndexIssue(IndexIssue.Kind.EXTRA, dbIndex.name(), null, indexDetail(dbIndex),
                        messages, List.of(), List.of(), dropSql, false));
            }
        }
        return new IndexInspection(true, true, null, issues);
    }

    /**
     * 索引结构检查结果 → 同步路径的比对结果（结论文本与改造前逐字一致）
     *
     * @param inspection 索引结构检查结果
     * @return 比对结果；表不存在时为空结果
     */
    static IndexDiff indexDiffOf(IndexInspection inspection) {
        if (!inspection.tableExists()) {
            return IndexDiff.empty();
        }
        var sqls = new ArrayList<String>();
        var unverifiedSqls = new ArrayList<String>();
        var messages = new ArrayList<String>();
        if (inspection.notice() != null) {
            messages.add(inspection.notice());
        }
        for (var issue : inspection.issues()) {
            messages.addAll(issue.messages());
            sqls.addAll(issue.sqls());
            unverifiedSqls.addAll(issue.unverifiedSqls());
        }
        return new IndexDiff(sqls, unverifiedSqls, messages);
    }

    /**
     * 索引定义展示文本（配置侧）
     *
     * @param index 配置的索引定义
     * @return 展示文本，如「唯一索引[uk_a](列：a, b)」
     */
    static String indexDetail(DynamicIndex index) {
        return (index.isUnique() ? "唯一索引" : "普通索引") + "[" + index.getName() + "](列："
                + String.join(", ", index.getColumns()) + ")";
    }

    /**
     * 索引定义展示文本（数据库实际）
     *
     * @param index 数据库实际索引
     * @return 展示文本，如「唯一索引[uk_a](列：a, b)」
     */
    static String indexDetail(ActualIndex index) {
        return (index.unique() ? "唯一索引" : "普通索引") + "[" + index.name() + "](列："
                + String.join(", ", index.columns()) + ")";
    }

    /**
     * 列比对结果聚合（同步路径专用）：把结构检查结果拼成待执行 SQL、结论文本与孤儿列清单
     *
     * @param db      执行查询的数据源
     * @param dialect 数据库方言
     * @param table   物理表名
     * @param columns 期望的列定义全集
     * @return 比对结果；表不存在时为空结果
     */
    static ColumnDiff doDiffColumns(EasyEntityQuery db, DynamicDatabase dialect, String table, List<DynamicColumn> columns) {
        return columnDiffOf(doInspectColumns(db, dialect, table, columns));
    }

    /**
     * 列结构检查（表不存在时返回空结果；只检查不执行任何变更）
     * <p>比对口径：双方物理类型先归入同义词组再比对（varchar(255)/nvarchar2(255) 视为同组），
     * 组内再核对精度——仅 varchar 比长度、decimal 比精度与标度；datetime 组的时间精度各库 JDBC 口径不一、
     * LOB 组的容量单位是字节还是字符也无统一口径，均不参与比对。
     * 无法归组的类型（dbType 写死的方言私有类型）不判为差异，只出「无法自动比对」提示交人工确认</p>
     * <p>缺列与类型/孤儿列的元数据来源不同（前者读列名清单、后者读列类型元数据），两侧各读各的：
     * 读不到类型元数据时缺列仍然可比，红点不会因为降级而漏报</p>
     *
     * @param db      执行查询的数据源
     * @param dialect 数据库方言
     * @param table   物理表名
     * @param columns 期望的列定义全集
     * @return 列结构检查结果
     */
    static ColumnInspection doInspectColumns(EasyEntityQuery db, DynamicDatabase dialect, String table, List<DynamicColumn> columns) {
        if (!doExists(db, dialect, table)) {
            return ColumnInspection.missingTable();
        }
        var issues = new ArrayList<ColumnIssue>();
        for (var col : missingOf(listColumns(db, dialect, table), columns)) {
            issues.add(new ColumnIssue(ColumnIssue.Kind.MISSING, col.getName(), dialect.columnType(col), null,
                    List.of("模型定义的列[" + col.getName() + "]在数据库表中不存在"), null, true));
        }
        var actual = actualColumns(db, dialect, table);
        if (actual == null) {
            return new ColumnInspection(true, false, List.of(
                    "表[" + table + "]列类型比对跳过：无法从数据库[" + dialect.displayName() + "]读取列元数据，请人工核对列类型"), issues);
        }
        for (var col : columns) {
            var physical = actual.get(col.getName().toLowerCase());
            if (physical == null) {
                //缺失列已在上方按列名清单识别，这里不重复出结论
                continue;
            }
            var problem = columnTypeProblem(dialect, col, physical);
            if (problem == null) {
                //类型一致时单独核对可空性：模型必填而物理可空，需提示并由同步收紧（存量空值则降级）
                var nullable = nullableIssueOf(dialect, table, col, physical);
                if (nullable != null) {
                    issues.add(nullable);
                }
                continue;
            }
            //无法自动比对的列只出提示不出 SQL：比对依据都不成立，生成的改型语句算不上「已核对」
            var sql = problem.actionable() ? dialect.modifyColumnSql(table, col) : null;
            var messages = new ArrayList<String>();
            if (sql == null) {
                messages.add("表[" + table + "]列[" + col.getName() + "]" + problem.message()
                        + (problem.actionable() ? "，方言[" + dialect.displayName() + "]不支持在线改型，请人工迁移（重建表搬数据）" : ""));
            } else {
                messages.add("表[" + table + "]列[" + col.getName() + "]" + problem.message());
                if (dialect.modifyColumnRequiresDefaultDrop() && StringUtils.isNotEmpty(col.getDefaultValue())) {
                    messages.add("表[" + table + "]列[" + col.getName() + "]带默认值：SQL Server 不能直接改带默认约束的列，"
                            + "需先删除该默认约束，改型后再按需重建");
                }
            }
            var kind = problem.actionable() ? ColumnIssue.Kind.TYPE_MISMATCH : ColumnIssue.Kind.UNVERIFIABLE;
            issues.add(new ColumnIssue(kind, col.getName(), dialect.columnType(col), physicalDetail(physical), messages, sql,
                    kind == ColumnIssue.Kind.TYPE_MISMATCH && sql != null));
        }
        //孤儿列检测：数据库存在而模型已删除的列，只提示不自动删列（删列可能丢数据，与只比对不变更的保守口径一致）
        var modelNames = new HashSet<String>();
        for (var col : columns) {
            modelNames.add(col.getName().toLowerCase());
        }
        var orphans = new ArrayList<PhysicalColumn>();
        for (var entry : actual.entrySet()) {
            if (!modelNames.contains(entry.getKey())) {
                orphans.add(entry.getValue());
            }
        }
        orphans.sort(Comparator.comparing(PhysicalColumn::name, String.CASE_INSENSITIVE_ORDER));
        for (var physical : orphans) {
            issues.add(new ColumnIssue(ColumnIssue.Kind.ORPHAN, physical.name(), null, physicalDetail(physical),
                    List.of("数据库表中存在模型已删除的列[" + physical.name() + "]，本系统不自动删列"), null, true));
        }
        return new ColumnInspection(true, true, List.of(), issues);
    }

    /**
     * 列结构检查结果 → 同步路径的比对结果（结论文本与改造前逐字一致）
     *
     * @param inspection 列结构检查结果
     * @return 比对结果；表不存在时为空结果
     */
    static ColumnDiff columnDiffOf(ColumnInspection inspection) {
        if (!inspection.tableExists()) {
            return ColumnDiff.empty();
        }
        var sqls = new ArrayList<String>();
        var messages = new ArrayList<>(inspection.notices());
        var orphans = new ArrayList<String>();
        for (var issue : inspection.issues()) {
            if (issue.kind() == ColumnIssue.Kind.ORPHAN) {
                orphans.add(issue.columnName());
                continue;
            }
            if (issue.kind() == ColumnIssue.Kind.MISSING) {
                continue;
            }
            messages.addAll(issue.messages());
            if (issue.sql() != null) {
                sqls.add(issue.sql());
            }
        }
        orphans.sort(String::compareToIgnoreCase);
        return new ColumnDiff(sqls, messages, orphans);
    }

    /**
     * 实体表结构差异聚合（实现）：表不存在时只给建表 + 索引 SQL；表存在时依次检查列、索引、主键、表注释
     *
     * @param db            目标数据源对应的 EasyEntityQuery
     * @param dialect       数据库方言
     * @param entityType    实体类
     * @param tableComments 全库表注释快照，可为 null（不核对表注释）
     * @return 差异聚合结果
     */
    static EntityDiff doInspectEntity(EasyEntityQuery db, DynamicDatabase dialect, Class<?> entityType,
                                             @Nullable Map<String, String> tableComments) {
        var nameConversion = resolveNameConversion(db);
        var table = resolveTableName(entityType);
        var tableComment = resolveTable(entityType).comment();
        var columns = entityColumns(nameConversion, entityType);
        var indexes = entityIndexes(table, nameConversion, entityType, columns);
        var notices = new ArrayList<String>();
        var items = new ArrayList<EntityDiffItem>();
        if (!doExists(db, dialect, table)) {
            var createSqls = new ArrayList<>(dialect.createTableSql(table, tableComment, columns));
            for (var index : indexes) {
                var indexSqls = dialect.createIndexDdl(table, index);
                if (indexSqls.isEmpty()) {
                    notices.add("表[" + table + "]的索引[" + index.getName() + "]无法随建表创建：方言["
                            + dialect.displayName() + "]不支持建索引");
                }
                createSqls.addAll(indexSqls);
            }
            items.add(new EntityDiffItem(
                    itemKey(EntityDiffItem.Category.TABLE, EntityDiffItem.Kind.MISSING, table, null, null),
                    EntityDiffItem.Category.TABLE, EntityDiffItem.Kind.MISSING, table, null, null,
                    List.of("表[" + table + "]在数据库中不存在"), createSqls, List.of(), false,
                    "建表语句含列定义与实体声明的索引，执行后建议重新扫描核对结果"));
            return new EntityDiff(table, false, notices, items, createSqls);
        }
        var declaredByName = new HashMap<String, DynamicColumn>();
        for (var col : columns) {
            declaredByName.put(col.getName().toLowerCase(), col);
        }
        var columnInspection = doInspectColumns(db, dialect, table, columns);
        notices.addAll(columnInspection.notices());
        for (var issue : columnInspection.issues()) {
            items.add(columnDiffItem(dialect, table, issue, declaredByName));
        }
        var indexInspection = doInspectIndexes(db, dialect, table, indexes);
        if (indexInspection.notice() != null) {
            notices.add(indexInspection.notice());
        }
        for (var issue : indexInspection.issues()) {
            items.add(indexDiffItem(table, issue));
        }
        var primaryKeyItem = primaryKeyDiffItem(db, dialect, table, columns);
        if (primaryKeyItem != null) {
            items.add(primaryKeyItem);
        }
        var commentItem = tableCommentDiffItem(dialect, table, tableComment, tableComments);
        if (commentItem != null) {
            items.add(commentItem);
        }
        return new EntityDiff(table, true, notices, items, List.of());
    }

    /**
     * 列差异项 → 统一差异项（缺失列补列 + 列注释；孤儿列生成删列语句并标记破坏性）
     *
     * @param dialect        数据库方言
     * @param table          物理表名
     * @param issue          列差异项
     * @param declaredByName 实体声明列（列名小写 → 列定义），用于生成缺失列的补列 SQL
     * @return 统一差异项
     */
    static EntityDiffItem columnDiffItem(DynamicDatabase dialect, String table, ColumnIssue issue,
                                        Map<String, DynamicColumn> declaredByName) {
        var category = EntityDiffItem.Category.COLUMN;
        var kind = EntityDiffItem.Kind.valueOf(issue.kind().name());
        var key = itemKey(category, kind, issue.columnName(), issue.declared(), issue.actual());
        return switch (issue.kind()) {
            case MISSING -> {
                var sqls = new ArrayList<String>();
                var hint = "补列按实体声明写入默认值；存量行取默认值，不改动已有数据";
                var col = declaredByName.get(issue.columnName().toLowerCase());
                if (col == null) {
                    hint = "无法定位实体列定义，未生成 SQL，请人工处理";
                } else {
                    sqls.add(dialect.addColumnSql(table, col));
                    var commentSql = dialect.columnCommentSql(table, col);
                    if (commentSql != null) {
                        sqls.add(commentSql);
                    }
                }
                yield new EntityDiffItem(key, category, kind, issue.columnName(), issue.declared(), null,
                        issue.messages(), sqls, List.of(), false, hint);
            }
            case ORPHAN -> {
                var sql = dialect.dropColumnSql(table, issue.columnName());
                yield new EntityDiffItem(key, category, kind, issue.columnName(), null, issue.actual(),
                        issue.messages(), sql == null ? List.of() : List.of(sql), List.of(), true,
                        sql == null
                                ? "方言[" + dialect.displayName() + "]不支持在线删列，请人工迁移"
                                : "删列会永久丢弃该列数据，执行前请确认无需保留");
            }
            default -> {
                var sqls = issue.sql() == null ? List.<String>of() : List.of(issue.sql());
                var hint = switch (kind) {
                    case TYPE_MISMATCH -> "改型可能长时间锁表，缩减类改型可能丢数据，请在低峰期执行";
                    case NULLABLE_MISMATCH -> "执行前请确认该列无空值，否则收紧 NOT NULL 会失败";
                    default -> "类型无法自动比对，需人工核对后再迁移";
                };
                yield new EntityDiffItem(key, category, kind, issue.columnName(), issue.declared(), issue.actual(),
                        issue.messages(), sqls, List.of(), false, hint);
            }
        };
    }

    /**
     * 索引差异项 → 统一差异项（缺失=建；不一致=先删后建并标记破坏性；多出=删并标记破坏性；未核对=不可执行）
     *
     * @param table 物理表名
     * @param issue 索引差异项
     * @return 统一差异项
     */
    static EntityDiffItem indexDiffItem(String table, IndexIssue issue) {
        var category = EntityDiffItem.Category.INDEX;
        //索引层的「无法核对」叫 UNVERIFIED，统一差异项里叫 UNVERIFIABLE，不能按枚举名直转
        var kind = issue.kind() == IndexIssue.Kind.UNVERIFIED
                ? EntityDiffItem.Kind.UNVERIFIABLE
                : EntityDiffItem.Kind.valueOf(issue.kind().name());
        var key = itemKey(category, kind, issue.indexName(), issue.declared(), issue.actual());
        return switch (issue.kind()) {
            case UNVERIFIED -> new EntityDiffItem(key, category, kind, issue.indexName(), issue.declared(), issue.actual(),
                    issue.messages(), List.of(), issue.unverifiedSqls(), false,
                    "读不到数据库索引现状，SQL 未经核对，请人工确认后手工执行");
            case EXTRA -> new EntityDiffItem(key, category, kind, issue.indexName(), issue.declared(), issue.actual(),
                    issue.messages(), issue.suggestedSql() == null ? List.of() : List.of(issue.suggestedSql()),
                    issue.unverifiedSqls(), true,
                    "该索引不在实体声明中，可能是手工创建，删除前请确认没有其他用途");
            case MISMATCH -> new EntityDiffItem(key, category, kind, issue.indexName(), issue.declared(), issue.actual(),
                    issue.messages(), issue.sqls(), issue.unverifiedSqls(), true,
                    "重建索引会先删除原索引，期间查询失去该索引");
            case MISSING -> new EntityDiffItem(key, category, kind, issue.indexName(), issue.declared(), issue.actual(),
                    issue.messages(), issue.sqls(), issue.unverifiedSqls(), false,
                    "大表建索引可能长时间锁表，请在低峰期执行");
        };
    }

    /**
     * 主键差异项（实体未声明主键时不检查；读取失败与「确实无主键但方言不支持」均归为不可执行）
     *
     * @param db      执行元数据查询的数据源
     * @param dialect 数据库方言
     * @param table   物理表名
     * @param columns 实体列定义全集
     * @return 差异项；主键已存在或实体未声明主键时返回 null
     */
    @Nullable
    static EntityDiffItem primaryKeyDiffItem(EasyEntityQuery db, DynamicDatabase dialect, String table,
                                                     List<DynamicColumn> columns) {
        var keyColumns = columns.stream().filter(DynamicColumn::isPrimaryKey).map(DynamicColumn::getName).toList();
        if (keyColumns.isEmpty()) {
            return null;
        }
        var category = EntityDiffItem.Category.PRIMARY_KEY;
        var objectName = String.join(", ", keyColumns);
        var actual = readPrimaryKeyColumns(db, table);
        if (actual == null) {
            return new EntityDiffItem(itemKey(category, EntityDiffItem.Kind.UNVERIFIABLE, objectName, objectName, null),
                    category, EntityDiffItem.Kind.UNVERIFIABLE, objectName, objectName, null,
                    List.of("表[" + table + "]主键读取失败，无法核对（实体声明主键列：" + objectName + "）"),
                    List.of(), List.of(), false, "请人工核对数据库主键定义");
        }
        if (!actual.isEmpty()) {
            return null;
        }
        var sql = dialect.addPrimaryKeySql(table, keyColumns);
        if (sql == null) {
            return new EntityDiffItem(itemKey(category, EntityDiffItem.Kind.UNVERIFIABLE, objectName, objectName, null),
                    category, EntityDiffItem.Kind.UNVERIFIABLE, objectName, objectName, null,
                    List.of("表[" + table + "]缺少主键（列：" + objectName + "），方言[" + dialect.displayName()
                            + "]不支持在线补建，请人工迁移"),
                    List.of(), List.of(), false, "需重建表迁移主键");
        }
        return new EntityDiffItem(itemKey(category, EntityDiffItem.Kind.MISSING, objectName, objectName, null),
                category, EntityDiffItem.Kind.MISSING, objectName, objectName, null,
                List.of("表[" + table + "]缺少主键（列：" + objectName + "）"),
                List.of(sql), List.of(), false, "补建前请确认主键列无重复值与空值");
    }

    /**
     * 表注释差异项（实体未声明注释或表注释快照不可用时跳过，避免读不到现状时误报）
     *
     * @param dialect       数据库方言
     * @param table         物理表名
     * @param declared      实体声明的表注释
     * @param tableComments 全库表注释快照（表名小写 → 注释），可为 null
     * @return 差异项；注释一致、实体无注释或快照不可用时返回 null
     */
    @Nullable
    static EntityDiffItem tableCommentDiffItem(DynamicDatabase dialect, String table, @Nullable String declared,
                                               @Nullable Map<String, String> tableComments) {
        if (StringUtils.isEmpty(declared) || tableComments == null) {
            return null;
        }
        var actual = tableComments.getOrDefault(table.toLowerCase(), "");
        if (declared.equals(actual)) {
            return null;
        }
        var category = EntityDiffItem.Category.TABLE_COMMENT;
        var sql = dialect.alterTableCommentSql(table, declared);
        var kind = sql == null ? EntityDiffItem.Kind.UNVERIFIABLE : EntityDiffItem.Kind.MISMATCH;
        return new EntityDiffItem(itemKey(category, kind, table, declared, actual), category, kind, table,
                declared, actual, List.of("表[" + table + "]注释与实体声明不一致"),
                sql == null ? List.of() : List.of(sql), List.of(), false,
                sql == null ? "方言[" + dialect.displayName() + "]不支持在线修改表注释" : null);
    }

    /**
     * 差异项结构指纹（类别|差异类型|对象名|声明值|实际值），结构未变时稳定，供前端勾选后回传匹配
     *
     * @param category   差异对象类别
     * @param kind       差异类型
     * @param objectName 对象名
     * @param declared   实体声明值，可为 null
     * @param actual     数据库实际值，可为 null
     * @return 结构指纹
     */
    static String itemKey(EntityDiffItem.Category category, EntityDiffItem.Kind kind, String objectName,
                                  @Nullable String declared, @Nullable String actual) {
        return category + "|" + kind + "|" + objectName + "|" + (declared == null ? "" : declared)
                + "|" + (actual == null ? "" : actual);
    }

    /**
     * 列扩容同步（表不存在或列元数据读取失败时不执行任何变更）
     *
     * @param db      执行 DDL 的数据源
     * @param dialect 数据库方言
     * @param table   物理表名
     * @param columns 期望的列定义全集
     * @return 扩容结果；表不存在或元数据不可读时为空结果
     */
    static ColumnExpansion doExpandColumns(EasyEntityQuery db, DynamicDatabase dialect, String table, List<DynamicColumn> columns) {
        if (!doExists(db, dialect, table)) {
            return ColumnExpansion.empty();
        }
        var actual = actualColumns(db, dialect, table);
        if (actual == null) {
            return ColumnExpansion.empty();
        }
        var expanded = new ArrayList<String>();
        var messages = new ArrayList<String>();
        for (var col : columns) {
            var physical = actual.get(col.getName().toLowerCase());
            if (physical == null) {
                //缺失列由补列逻辑负责（syncColumns 会补上并回填 addedColumns），这里不重复处理
                continue;
            }
            var problem = columnTypeProblem(dialect, col, physical);
            if (problem == null || !problem.actionable() || !capacityGrows(dialect, col, physical)) {
                continue;
            }
            var sql = dialect.modifyColumnSql(table, col);
            if (sql == null) {
                continue;
            }
            try {
                log.info("[dynamicTable][{}]执行DDL: {}", dialect, sql);
                execute(db, sql);
            } catch (RuntimeException e) {
                //单列失败只降级该列：改型 SQL 仍由后续 diffColumns 输出到待执行清单，此处补上失败原因
                log.warn("[dynamicTable][{}]列[{}]自动扩容失败：{}", dialect, col.getName(), e.getMessage());
                messages.add("表[" + table + "]列[" + col.getName() + "]自动扩容失败（" + e.getMessage()
                        + "），已转入待执行 SQL，请人工执行");
                continue;
            }
            expanded.add(col.getName());
            messages.add("表[" + table + "]列[" + col.getName() + "]已自动扩容：" + physicalDetail(physical)
                    + " → " + dialect.columnType(col));
        }
        return new ColumnExpansion(expanded, messages);
    }

    /**
     * 必填列 NOT NULL 收紧（实现）
     *
     * @param db      执行 DDL 的数据源
     * @param dialect 数据库方言
     * @param table   物理表名
     * @param columns 期望的列定义全集
     * @return 收紧结果
     */
    static ColumnNotNullEnforcement doEnforceNotNull(EasyEntityQuery db, DynamicDatabase dialect, String table,
                                                             List<DynamicColumn> columns) {
        if (!doExists(db, dialect, table)) {
            return ColumnNotNullEnforcement.empty();
        }
        var actual = actualColumns(db, dialect, table);
        if (actual == null) {
            return ColumnNotNullEnforcement.empty();
        }
        var enforced = new ArrayList<String>();
        var messages = new ArrayList<String>();
        for (var col : columns) {
            if (!col.isNotNull()) {
                continue;
            }
            var physical = actual.get(col.getName().toLowerCase());
            //缺列由补列逻辑负责（addColumnSql 已带 not null），可空性未知的不做改动
            if (physical == null || physical.nullable() == null || !physical.nullable()) {
                continue;
            }
            var sql = dialect.setNotNullSql(table, col);
            if (sql == null) {
                messages.add("表[" + table + "]列[" + col.getName() + "]模型要求必填，但方言[" + dialect.displayName()
                        + "]不支持在线收紧 NOT NULL，请人工迁移");
                continue;
            }
            try {
                if (hasNullValues(db, dialect, table, col.getName())) {
                    messages.add("表[" + table + "]列[" + col.getName()
                            + "]存在空值，已跳过收紧 NOT NULL；请先补齐数据后重新同步");
                    continue;
                }
                log.info("[dynamicTable][{}]执行DDL: {}", dialect, sql);
                execute(db, sql);
                enforced.add(col.getName());
                messages.add("表[" + table + "]列[" + col.getName() + "]已自动收紧为 NOT NULL");
            } catch (RuntimeException e) {
                log.warn("[dynamicTable][{}]列[{}]自动收紧 NOT NULL 失败：{}", dialect, col.getName(), e.getMessage());
                messages.add("表[" + table + "]列[" + col.getName() + "]自动收紧 NOT NULL 失败（" + e.getMessage()
                        + "），请人工执行：" + sql);
            }
        }
        return new ColumnNotNullEnforcement(enforced, messages);
    }

    /**
     * 探测物理列是否存在空值（收紧 NOT NULL 前置检查）
     * <p>只做存在性探测：命中一行即停（{@link DynamicTablePhysical#existsRowSql}），不做 count 全表扫描</p>
     *
     * @param db      执行查询的数据源
     * @param dialect 数据库方言（标识符引用规则）
     * @param table   物理表名
     * @param column  物理列名
     * @return true=存在空值行
     */
    static boolean hasNullValues(EasyEntityQuery db, DynamicDatabase dialect, String table, String column) {
        var where = dialect.quote(column) + " is null";
        return selectOne(db, existsRowSql(dialect, table, where)) != null;
    }
}

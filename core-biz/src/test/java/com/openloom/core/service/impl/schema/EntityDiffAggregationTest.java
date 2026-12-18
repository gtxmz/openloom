package com.openloom.core.service.impl.schema;

import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.service.impl.schema.DynamicTableFacade.ColumnIssue;
import com.openloom.core.service.impl.schema.DynamicTableFacade.EntityDiffItem;
import com.openloom.core.service.impl.schema.DynamicTableFacade.IndexIssue;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.schema.DynamicTableFacade;

/**
 * 表结构差异页的归类口径测试（差异项 → 可展示/可执行单元，纯计算，不连库）。
 *
 * <p>钉住三条与「确认后执行」直接相关的约定：① 只有已核对且有 SQL 的项才能进待执行清单，
 * 未核对的语句必须留在 {@code unverifiedSqls} 里；② 删列、删索引、索引重建必须标 {@code destructive}，
 * 由前端默认不勾选 + 提交确认拦截；③ 结构指纹 key 在结构未变时稳定、结构一旦变化即变化，
 * 否则前端勾选的 key 会在后端重扫后误匹配到另一处差异。</p>
 */
class EntityDiffAggregationTest {

    /**
     * 缺列：按实体声明生成补列与列注释两条语句，非破坏性
     */
    @Test
    void missingColumnGeneratesAddColumnAndComment() {
        var declared = DynamicColumn.of("age", DynamicColumnKind.INT).comment("年龄");
        var issue = new ColumnIssue(ColumnIssue.Kind.MISSING, "age", "int", null,
                List.of("模型定义的列[age]在数据库表中不存在"), null, true);

        var item = DynamicTableFacade.columnDiffItem(DynamicDatabase.ORACLE, "t_demo", issue, Map.of("age", declared));

        assertEquals(EntityDiffItem.Category.COLUMN, item.category());
        assertEquals(EntityDiffItem.Kind.MISSING, item.kind());
        assertEquals(2, item.sqls().size(), "Oracle 补列应与列注释一起下发");
        assertTrue(item.sqls().get(0).contains("age"), "补列语句应含列名：" + item.sqls().get(0));
        assertTrue(item.sqls().get(1).startsWith("comment on column"), "第二条应是列注释：" + item.sqls().get(1));
        assertFalse(item.destructive(), "补列不丢数据，不是破坏性变更");
    }

    /**
     * 缺列但定位不到实体列定义时不下发 SQL（宁可不可执行，也不生成猜的语句）
     */
    @Test
    void missingColumnWithoutDeclaredDefinitionHasNoSql() {
        var issue = new ColumnIssue(ColumnIssue.Kind.MISSING, "age", "int", null,
                List.of("模型定义的列[age]在数据库表中不存在"), null, true);

        var item = DynamicTableFacade.columnDiffItem(DynamicDatabase.MYSQL, "t_demo", issue, Map.of());

        assertTrue(item.sqls().isEmpty(), "无列定义时不得生成补列语句");
        assertNotNull(item.hint());
        assertTrue(item.hint().contains("人工"), "应提示人工处理：" + item.hint());
    }

    /**
     * 孤儿列：生成删列语句并标记破坏性
     */
    @Test
    void orphanColumnIsDestructive() {
        var issue = new ColumnIssue(ColumnIssue.Kind.ORPHAN, "old_col", null, "varchar(10)",
                List.of("数据库表中存在模型已删除的列[old_col]"), null, true);

        var item = DynamicTableFacade.columnDiffItem(DynamicDatabase.MYSQL, "t_demo", issue, Map.of());

        assertEquals(EntityDiffItem.Kind.ORPHAN, item.kind());
        assertEquals(1, item.sqls().size());
        assertTrue(item.sqls().get(0).contains("drop column"), "孤儿列应生成删列语句：" + item.sqls().get(0));
        assertTrue(item.destructive(), "删列会丢数据，必须标记破坏性");
        assertTrue(item.hint().contains("永久丢弃"), "破坏性项必须提示数据丢失风险：" + item.hint());
    }

    /**
     * 方言不支持删列：无 SQL、仍标记破坏性（前端置灰并展示人工迁移提示）
     */
    @Test
    void orphanColumnOnUnsupportedDialectHasNoSql() {
        var issue = new ColumnIssue(ColumnIssue.Kind.ORPHAN, "old_col", null, "int",
                List.of("数据库表中存在模型已删除的列[old_col]"), null, true);

        var item = DynamicTableFacade.columnDiffItem(DynamicDatabase.TDENGINE, "t_demo", issue, Map.of());

        assertTrue(item.sqls().isEmpty(), "TDengine 不支持删列，不得下发 SQL");
        assertTrue(item.hint().contains("人工迁移"), "应提示人工迁移：" + item.hint());
    }

    /**
     * 列改型/可空不一致：沿用检查阶段已核对的 SQL；无 SQL 时不可执行
     */
    @Test
    void columnTypeMismatchUsesVerifiedSqlOnly() {
        var withSql = new ColumnIssue(ColumnIssue.Kind.TYPE_MISMATCH, "name", "varchar(50)", "varchar(20)",
                List.of("表[t_demo]列[name]长度不一致"), "alter table t_demo modify name varchar(50)", true);
        var item = DynamicTableFacade.columnDiffItem(DynamicDatabase.MYSQL, "t_demo", withSql, Map.of());

        assertEquals(List.of("alter table t_demo modify name varchar(50)"), item.sqls());
        assertFalse(item.destructive(), "改型默认不标破坏性，靠 hint 提示锁表与丢数据风险");

        var withoutSql = new ColumnIssue(ColumnIssue.Kind.NULLABLE_MISMATCH, "name", "not null", "null",
                List.of("表[t_demo]列[name]可空性不一致"), null, false);
        var notExecutable = DynamicTableFacade.columnDiffItem(DynamicDatabase.MYSQL, "t_demo", withoutSql, Map.of());

        assertTrue(notExecutable.sqls().isEmpty(), "方言未给出 SQL 时不得生成语句");
    }

    /**
     * 索引缺失：可执行、非破坏性
     */
    @Test
    void missingIndexIsExecutableAndNonDestructive() {
        var issue = new IndexIssue(IndexIssue.Kind.MISSING, "idx_code", "普通索引[idx_code](列：code)", null,
                List.of("表[t_demo]缺少普通索引[idx_code]（列：code）"),
                List.of("create index idx_code on t_demo(code)"), List.of(), null, false);

        var item = DynamicTableFacade.indexDiffItem("t_demo", issue);

        assertEquals(List.of("create index idx_code on t_demo(code)"), item.sqls());
        assertFalse(item.destructive(), "建索引不丢数据，不是破坏性变更");
    }

    /**
     * 索引不一致：先删后建，标记破坏性；重建期间查询失去该索引
     */
    @Test
    void mismatchedIndexIsDestructive() {
        var issue = new IndexIssue(IndexIssue.Kind.MISMATCH, "idx_code", "唯一索引[idx_code](列：code)",
                "普通索引[idx_code](列：code)",
                List.of("表[t_demo]索引[idx_code]定义与模型不一致"),
                List.of("drop index idx_code on t_demo", "create unique index idx_code on t_demo(code)"),
                List.of(), null, true);

        var item = DynamicTableFacade.indexDiffItem("t_demo", issue);

        assertEquals(2, item.sqls().size());
        assertTrue(item.destructive(), "索引重建会先删原索引，必须标记破坏性");
    }

    /**
     * 配置外索引：删除语句来自建议字段，标记破坏性
     */
    @Test
    void extraIndexIsDestructiveAndUsesSuggestedSql() {
        var issue = new IndexIssue(IndexIssue.Kind.EXTRA, "idx_legacy", null, "普通索引[idx_legacy](列：c)",
                List.of("表[t_demo]存在配置外的索引[idx_legacy]"), List.of(), List.of(),
                "drop index idx_legacy on t_demo", false);

        var item = DynamicTableFacade.indexDiffItem("t_demo", issue);

        assertEquals(List.of("drop index idx_legacy on t_demo"), item.sqls(),
                "配置外索引的删除语句只从建议字段取，且确认后才可执行");
        assertTrue(item.destructive());
    }

    /**
     * 未核对索引：SQL 不得进入待执行清单，只留在未核对字段供人工判断
     */
    @Test
    void unverifiedIndexKeepsSqlOutOfExecutableList() {
        var issue = new IndexIssue(IndexIssue.Kind.UNVERIFIED, "idx_code", "普通索引[idx_code](列：code)", null,
                List.of(), List.of(), List.of("create index idx_code on t_demo(code)"), null, false);

        var item = DynamicTableFacade.indexDiffItem("t_demo", issue);

        assertTrue(item.sqls().isEmpty(), "未核对的语句不可执行");
        assertEquals(List.of("create index idx_code on t_demo(code)"), item.unverifiedSqls());
        assertFalse(item.destructive());
    }

    /**
     * 表注释：不一致时生成改注释语句；一致或快照缺失时不产生差异项
     */
    @Test
    void tableCommentMismatchOnlyWhenSnapshotAvailable() {
        var item = DynamicTableFacade.tableCommentDiffItem(DynamicDatabase.MYSQL, "t_demo", "用户表",
                Map.of("t_demo", "旧注释"));

        assertNotNull(item);
        assertEquals(EntityDiffItem.Category.TABLE_COMMENT, item.category());
        assertEquals(EntityDiffItem.Kind.MISMATCH, item.kind());
        assertEquals(1, item.sqls().size());
        assertFalse(item.destructive());

        assertNull(DynamicTableFacade.tableCommentDiffItem(DynamicDatabase.MYSQL, "t_demo", "用户表",
                Map.of("t_demo", "用户表")), "注释一致不应产生差异项");
        assertNull(DynamicTableFacade.tableCommentDiffItem(DynamicDatabase.MYSQL, "t_demo", "用户表", null),
                "读不到表注释快照时不得误报");
    }

    /**
     * 方言不支持改表注释时归为不可执行（不给 SQL，标 UNVERIFIABLE）
     */
    @Test
    void tableCommentOnUnsupportedDialectIsUnverifiable() {
        var item = DynamicTableFacade.tableCommentDiffItem(DynamicDatabase.SQLSERVER, "t_demo", "用户表",
                Map.of("t_demo", "旧注释"));

        assertNotNull(item);
        assertEquals(EntityDiffItem.Kind.UNVERIFIABLE, item.kind());
        assertTrue(item.sqls().isEmpty(), "方言不支持时必须走人工迁移");
        assertTrue(item.hint().contains("不支持"), "应说明方言不支持：" + item.hint());
    }

    /**
     * 结构指纹：结构未变时稳定、结构变化时随之变化（前端回传的 key 才不会误匹配）
     */
    @Test
    void itemKeyIsStableAndSensitive() {
        var issue = new ColumnIssue(ColumnIssue.Kind.TYPE_MISMATCH, "name", "varchar(50)", "varchar(20)",
                List.of(), "alter table t_demo modify name varchar(50)", true);
        var first = DynamicTableFacade.columnDiffItem(DynamicDatabase.MYSQL, "t_demo", issue, Map.of());
        var second = DynamicTableFacade.columnDiffItem(DynamicDatabase.MYSQL, "t_demo", issue, Map.of());

        assertEquals(first.key(), second.key(), "同一结构必须产生同一指纹");

        var changed = new ColumnIssue(ColumnIssue.Kind.TYPE_MISMATCH, "name", "varchar(50)", "varchar(30)",
                List.of(), "alter table t_demo modify name varchar(50)", true);
        var third = DynamicTableFacade.columnDiffItem(DynamicDatabase.MYSQL, "t_demo", changed, Map.of());

        assertNotEquals(first.key(), third.key(), "库中实际值变化后指纹必须变化");
    }
}

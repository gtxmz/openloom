package com.openloom.core.service.impl.schema;

import com.openloom.core.kernel.dynamicTable.DynamicIndex;
import com.openloom.core.service.impl.schema.DynamicTableFacade.ColumnDiff;
import com.openloom.core.service.impl.schema.DynamicTableFacade.ColumnInspection;
import com.openloom.core.service.impl.schema.DynamicTableFacade.ColumnIssue;
import com.openloom.core.service.impl.schema.DynamicTableFacade.IndexDiff;
import com.openloom.core.service.impl.schema.DynamicTableFacade.IndexInspection;
import com.openloom.core.service.impl.schema.DynamicTableFacade.IndexIssue;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.schema.DynamicTableFacade;

/**
 * 结构检查结果口径测试（只读比对，不执行任何 DDL）。
 *
 * <p>钉住三件事：① 红点判定只看 {@code affectsNeedSync}，与「结构差异」弹窗同源——
 * 模型列表红点、弹窗「影响红点」列、同步路径的 {@code sqls} 必须出自同一份检查结果；
 * ② 同步路径的结论文本由结构检查聚合而来：缺列不进 messages（由补列单独处理），
 * 孤儿列只出现在孤儿清单且保留库中原始大小写；
 * ③ 未核对的索引 SQL 必须与已核对 SQL 分区，配置外索引的删除语句只进建议不进待执行清单，
 * 否则读不到索引现状时会话里生成的语句会伪装成「确认缺少」被一键执行。</p>
 */
class StructureInspectionTest {

    /**
     * 红点口径：表不存在、缺列、有 SQL 的改型差异会计入；无 SQL 的改型与「无法比对」不计入
     */
    @Test
    void outdatedFollowsAffectsNeedSyncOnly() {
        assertTrue(ColumnInspection.missingTable().outdated(), "表不存在必须触发红点");
        assertFalse(new ColumnInspection(true, true, List.of(), List.of()).outdated(), "零差异不应触发红点");

        var missing = new ColumnIssue(ColumnIssue.Kind.MISSING, "age", "int", null,
                List.of("模型定义的列[age]在数据库表中不存在"), null, true);
        assertTrue(new ColumnInspection(true, true, List.of(), List.of(missing)).outdated(), "缺列由同步自动补齐，但红点必须先亮");

        var typeWithSql = new ColumnIssue(ColumnIssue.Kind.TYPE_MISMATCH, "name", "varchar(50)", "varchar(20)",
                List.of("表[t]列[name]长度不一致"), "alter table t modify name varchar(50)", true);
        assertTrue(new ColumnInspection(true, true, List.of(), List.of(typeWithSql)).outdated(), "可生成改型 SQL 的类型差异计入红点");

        var typeWithoutSql = new ColumnIssue(ColumnIssue.Kind.TYPE_MISMATCH, "name", "varchar(50)", "varchar(20)",
                List.of("表[t]列[name]长度不一致"), null, false);
        assertFalse(new ColumnInspection(true, true, List.of(), List.of(typeWithoutSql)).outdated(),
                "方言不支持在线改型时同步无法自动修复，不亮红点（与原有判定一致）");

        var unverifiable = new ColumnIssue(ColumnIssue.Kind.UNVERIFIABLE, "flag", "bit", "unknown",
                List.of("表[t]列[flag]类型无法自动比对"), null, false);
        assertFalse(new ColumnInspection(true, true, List.of(), List.of(unverifiable)).outdated(), "无法比对不代表有差异");
    }

    /**
     * 列聚合：SQL 按声明序、notices 置首、缺列与孤儿列不进 messages、孤儿列忽略大小写排序且保留原大小写
     */
    @Test
    void columnDiffAggregatesIssuesInDeclaredOrder() {
        var issues = List.of(
                new ColumnIssue(ColumnIssue.Kind.MISSING, "age", "int", null,
                        List.of("模型定义的列[age]在数据库表中不存在"), null, true),
                new ColumnIssue(ColumnIssue.Kind.ORPHAN, "Old_Col", null, "varchar(10)",
                        List.of("数据库表中存在模型已删除的列[Old_Col]，本系统不自动删列"), null, true),
                new ColumnIssue(ColumnIssue.Kind.ORPHAN, "another", null, "int",
                        List.of("数据库表中存在模型已删除的列[another]，本系统不自动删列"), null, true),
                new ColumnIssue(ColumnIssue.Kind.TYPE_MISMATCH, "name", "varchar(50)", "varchar(20)",
                        List.of("表[t]列[name]长度不一致"), "alter table t modify name varchar(50)", true));
        var diff = DynamicTableFacade.columnDiffOf(new ColumnInspection(true, true, List.of("列类型比对跳过"), issues));

        assertEquals(List.of("alter table t modify name varchar(50)"), diff.sqls(), "只有可执行的改型 SQL 进入待执行清单");
        assertEquals(List.of("列类型比对跳过", "表[t]列[name]长度不一致"), diff.messages(),
                "降级说明置首；缺列与孤儿列不重复出结论");
        assertEquals(List.of("another", "Old_Col"), diff.orphanColumns(), "孤儿列忽略大小写排序且保留库中原始大小写");
    }

    /**
     * 表不存在时聚合为空：同步路径按建表处理，不该把「表未创建」当成列差异
     */
    @Test
    void columnDiffOfMissingTableIsEmpty() {
        assertEquals(ColumnDiff.empty(), DynamicTableFacade.columnDiffOf(ColumnInspection.missingTable()));
    }

    /**
     * 索引聚合：未核对 SQL 落 unverifiedSqls，配置外索引的删除语句只作建议
     */
    @Test
    void indexDiffKeepsVerifiedAndUnverifiedApart() {
        var issues = List.of(
                new IndexIssue(IndexIssue.Kind.MISSING, "idx_a", "普通索引[idx_a](列：a)", null,
                        List.of("表[t]缺少普通索引[idx_a]（列：a）"), List.of("create index idx_a on t(a)"), List.of(), null, false),
                new IndexIssue(IndexIssue.Kind.UNVERIFIED, "idx_b", "普通索引[idx_b](列：b)", null,
                        List.of(), List.of(), List.of("create index idx_b on t(b)"), null, false),
                new IndexIssue(IndexIssue.Kind.EXTRA, "idx_legacy", null, "普通索引[idx_legacy](列：c)",
                        List.of("表[t]存在配置外的索引[idx_legacy]（列：c），若非手工创建可考虑删除：drop index idx_legacy on t"),
                        List.of(), List.of(), "drop index idx_legacy on t", false));
        var diff = DynamicTableFacade.indexDiffOf(new IndexInspection(true, false, "索引比对跳过", issues));

        assertEquals(List.of("create index idx_a on t(a)"), diff.sqls(), "已核对 SQL 只包含确认缺失的索引");
        assertEquals(List.of("create index idx_b on t(b)"), diff.unverifiedSqls(), "读不到索引现状的建索引语句必须落未核对清单");
        assertEquals(List.of("索引比对跳过", "表[t]缺少普通索引[idx_a]（列：a）",
                "表[t]存在配置外的索引[idx_legacy]（列：c），若非手工创建可考虑删除：drop index idx_legacy on t"), diff.messages(),
                "降级说明置首，说明按差异项声明序拼接");
        assertFalse(diff.sqls().contains("drop index idx_legacy on t"), "配置外索引可能是手工建的，删除语句不得进待执行清单");
        assertTrue(diff.hasUnverified());
    }

    /**
     * 表不存在时不做索引比对：索引会随建表一并创建
     */
    @Test
    void indexDiffOfMissingTableIsEmpty() {
        assertEquals(IndexDiff.empty(), DynamicTableFacade.indexDiffOf(IndexInspection.missingTable()));
    }

    /**
     * 主键背后的索引按「唯一 + 列序列」识别：H2 的索引名 PRIMARY_KEY_* 与 PK_NAME（约束名）对不上时也不产生噪音
     */
    @Test
    void dropPrimaryIndexesByIdentityNotNaming() {
        //H2 口径：索引名 PRIMARY_KEY_E，PK_NAME 是约束名 CONSTRAINT_E，名字对不上只能靠列序列识别
        var actual = new LinkedHashMap<String, DynamicTableFacade.ActualIndex>();
        actual.put("primary_key_e", new DynamicTableFacade.ActualIndex("PRIMARY_KEY_E", true, List.of("ID")));
        actual.put("idx_code", new DynamicTableFacade.ActualIndex("idx_code", false, List.of("code")));
        var h2Key = new DynamicTableFacade.PrimaryKeyInfo(Set.of("primary", "constraint_e"), List.of("id"));

        DynamicTableFacade.dropPrimaryIndexes(actual, List.of(DynamicIndex.of("idx_code", false, List.of("code"))), h2Key);

        assertEquals(Set.of("idx_code"), actual.keySet(), "主键索引被剔除，配置索引保留");

        //MySQL 口径：索引名就是 PRIMARY，按名字直接剔除
        var mysql = new LinkedHashMap<String, DynamicTableFacade.ActualIndex>();
        mysql.put("primary", new DynamicTableFacade.ActualIndex("PRIMARY", true, List.of("id")));
        DynamicTableFacade.dropPrimaryIndexes(mysql, List.of(), h2Key);

        assertTrue(mysql.isEmpty(), "名字命中主键名时直接剔除");
    }

    /**
     * 主键剔除不误伤：配置显式声明的索引、非唯一同列索引、列序不同的复合索引都要保留
     */
    @Test
    void dropPrimaryIndexesKeepsConfiguredAndDifferentShapes() {
        var primaryKey = new DynamicTableFacade.PrimaryKeyInfo(Set.of("primary"), List.of("id"));
        var actual = new LinkedHashMap<String, DynamicTableFacade.ActualIndex>();
        actual.put("idx_id", new DynamicTableFacade.ActualIndex("idx_id", true, List.of("id")));
        actual.put("idx_plain", new DynamicTableFacade.ActualIndex("idx_plain", false, List.of("id")));

        DynamicTableFacade.dropPrimaryIndexes(actual, List.of(DynamicIndex.of("idx_id", true, List.of("id"))), primaryKey);

        assertEquals(Set.of("idx_id", "idx_plain"), actual.keySet(),
                "配置声明的同列索引与非唯一同列索引都不算主键索引");

        //复合主键列序不同（主键 a,b；索引 b,a）说明是另一个索引，不能剔除
        var composite = new LinkedHashMap<String, DynamicTableFacade.ActualIndex>();
        composite.put("uk_ba", new DynamicTableFacade.ActualIndex("uk_ba", true, List.of("b", "a")));
        var compositeKey = new DynamicTableFacade.PrimaryKeyInfo(Set.of("primary"), List.of("a", "b"));

        DynamicTableFacade.dropPrimaryIndexes(composite, List.of(), compositeKey);

        assertEquals(Set.of("uk_ba"), composite.keySet(), "列序与主键不一致的唯一索引不是主键索引");
    }
}

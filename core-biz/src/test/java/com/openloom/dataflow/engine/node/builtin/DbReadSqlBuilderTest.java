package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import com.openloom.core.dataflow.engine.DbReadSqlBuilder;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 选表读取 SQL 构建器测试：读取方式解析（缺省按手写 SQL）、表定位解析（Map/JSON 文本/纯字符串）、
 * 配置校验（选表必选表、WHERE 单语句与表达式安全、手写 SQL 必填且只读约束）、
 * 构建入口的空表/空快照/列变更拒绝与「快照列匹配先于方言解析」的顺序口径，
 * 以及按方言重载正向断言的完整 SELECT 文本（表/列引用、WHERE、TOP/FETCH FIRST/LIMIT 分页）。
 */
class DbReadSqlBuilderTest {

    @Test
    void modeDefaultsToSqlWhenAbsent() {
        assertEquals(DbReadSqlBuilder.MODE_SQL, DbReadSqlBuilder.modeOf(null));
        assertEquals(DbReadSqlBuilder.MODE_SQL, DbReadSqlBuilder.modeOf(Map.of()));
        assertEquals(DbReadSqlBuilder.MODE_SQL, DbReadSqlBuilder.modeOf(Map.of("mode", "  ")));
        assertEquals(DbReadSqlBuilder.MODE_SQL, DbReadSqlBuilder.modeOf(Map.of("mode", "sql")));
    }

    @Test
    void modeTableCaseInsensitiveAndIllegalRejected() {
        assertEquals(DbReadSqlBuilder.MODE_TABLE, DbReadSqlBuilder.modeOf(Map.of("mode", " table ")));
        var e = assertThrows(BusinessException.class, () -> DbReadSqlBuilder.modeOf(Map.of("mode", "JOIN")));
        assertTrue(e.getMsg().contains("不支持"));
    }

    @Test
    void tableRefOfEmptyWhenAbsentOrBlank() {
        assertTrue(DbReadSqlBuilder.tableRefOf(null).empty());
        assertTrue(DbReadSqlBuilder.tableRefOf(Map.of()).empty());
        assertTrue(DbReadSqlBuilder.tableRefOf(Map.of("tableRef", " ")).empty());
        assertTrue(DbReadSqlBuilder.tableRefOf(Map.of("tableRef", Map.of("table", " "))).empty());
        assertTrue(DbReadSqlBuilder.tableRefOf(Map.of("tableRef", Map.of("table", "null"))).empty());
    }

    @Test
    void tableRefOfMapAccepted() {
        var ref = DbReadSqlBuilder.tableRefOf(Map.of("tableRef",
                Map.of("catalog", "db1", "schema", "s1", "table", "t_user")));
        assertEquals("db1", ref.catalog());
        assertEquals("s1", ref.schema());
        assertEquals("t_user", ref.table());
        assertTrue(!ref.empty());
    }

    @Test
    void tableRefOfJsonTextAccepted() {
        var ref = DbReadSqlBuilder.tableRefOf(Map.of("tableRef",
                "{\"catalog\":\"db1\",\"schema\":\"\",\"table\":\"t_order\"}"));
        assertEquals("db1", ref.catalog());
        assertNull(ref.schema());
        assertEquals("t_order", ref.table());
    }

    @Test
    void tableRefOfPlainStringAcceptedAsTable() {
        // 历史图与写互斥推导里 tableRef 只存表名：按「无库无模式 + 表名」解析
        var ref = DbReadSqlBuilder.tableRefOf(Map.of("tableRef", "t_user"));
        assertNull(ref.catalog());
        assertNull(ref.schema());
        assertEquals("t_user", ref.table());
        assertFalse(ref.empty());
    }

    @Test
    void tableRefOfIllegalJsonRejected() {
        var props = new HashMap<String, Object>();
        props.put("tableRef", "{bad json");
        assertThrows(BusinessException.class, () -> DbReadSqlBuilder.tableRefOf(props));
    }

    @Test
    void validateConfigNoLongerEnforcesRequiredFields() {
        // 必填项（选表 / SQL 文本）由属性 schema 规则在 SchemaRuleValidator 中拦截，validateConfig 只做文本的安全与语法校验
        assertDoesNotThrow(() -> DbReadSqlBuilder.validateConfig(Map.of("mode", "TABLE")));
        assertDoesNotThrow(() -> DbReadSqlBuilder.validateConfig(Map.of("mode", "SQL", "sql", " ")));
    }

    @Test
    void validateConfigTableModeChecksWhereFragment() {
        var props = Map.<String, Object>of("mode", "TABLE",
                "tableRef", Map.of("table", "t_user"), "where", "status = 1 and {{ deptId }} is not null");
        assertDoesNotThrow(() -> DbReadSqlBuilder.validateConfig(props));

        var bad = Map.<String, Object>of("mode", "TABLE",
                "tableRef", Map.of("table", "t_user"), "where", "1=1; delete from t_user");
        var e = assertThrows(BusinessException.class, () -> DbReadSqlBuilder.validateConfig(bad));
        assertTrue(e.getMsg().contains("一条语句"));
    }

    @Test
    void validateConfigSqlModeChecksSelectAndSingleStatement() {
        assertDoesNotThrow(() -> DbReadSqlBuilder.validateConfig(Map.of("sql", "select * from t_user")));
        assertThrows(BusinessException.class,
                () -> DbReadSqlBuilder.validateConfig(Map.of("sql", "select * from t_user; drop table t_user")));
    }

    @Test
    void buildSelectRejectsMissingTableBeforeMetadataAccess() {
        assertThrows(BusinessException.class,
                () -> DbReadSqlBuilder.buildSelect(null, null, null, null, null, null));
        assertThrows(BusinessException.class,
                () -> DbReadSqlBuilder.buildSelect(null, new DbReadSqlBuilder.TableRef(null, null, " "),
                        null, null, null, null));
    }

    @Test
    void buildSelectRejectsMissingSnapshotBeforeDialectAccess() {
        var e = assertThrows(BusinessException.class, () -> DbReadSqlBuilder.buildSelect(null,
                new DbReadSqlBuilder.TableRef(null, null, "t_user"), List.of(), null, null, null));
        assertTrue(e.getMsg().contains("缺少列结构快照"));
    }

    @Test
    void buildSelectTreatsBlankSnapshotEntriesAsMissing() {
        // 快照里的空白列名按缺失处理：归一后为空即等价于「缺列结构快照」，不得拼出空列清单的语句
        var e = assertThrows(BusinessException.class, () -> DbReadSqlBuilder.buildSelect(null,
                new DbReadSqlBuilder.TableRef(null, null, "t_user"), List.of(" ", "", "  "), null, null, null));
        assertTrue(e.getMsg().contains("缺少列结构快照"));
    }

    @Test
    void buildSelectRejectsSelectedColumnNotInSnapshot() {
        var e = assertThrows(BusinessException.class, () -> DbReadSqlBuilder.buildSelect(null,
                new DbReadSqlBuilder.TableRef(null, null, "t_user"), List.of("id", "name"),
                List.of("missing_col"), null, null));
        assertTrue(e.getMsg().contains("列结构已变更"));
    }

    @Test
    void buildSelectMatchesSnapshotColumnsCaseInsensitivelyBeforeDialectAccess() {
        // 快照保留真实大小写，勾选列按大小写不敏感匹配到真实列名：校验通过后才会去解析数据源方言
        var ref = new DbReadSqlBuilder.TableRef("db1", "public", "t_user");
        var error = assertThrows(RuntimeException.class, () -> DbReadSqlBuilder.buildSelect(null, ref,
                List.of("Id", "Name"), List.of("id", "NAME"), null, 20));
        // 命中快照列 → 不抛「列结构已变更」；失败点已越过列比对，落在数据源/方言解析（单元测试无数据源）
        assertFalse(error instanceof BusinessException,
                "列名校验应先通过（大小写不敏感），实际异常: " + error);
    }

    @Test
    void buildSelectQuotesColumnsAndPaginates() {
        //MySQL：库.表反引号；勾选列按快照真实大小写引用；WHERE 去首尾空白后追加；LIMIT 收尾
        assertEquals("select `id`, `Order` from `app`.`t_order` where status = 'A' limit 10",
                DbReadSqlBuilder.buildSelect(DynamicDatabase.MYSQL, "`app`.`t_order`",
                        new DbReadSqlBuilder.TableRef("app", null, "t_order"),
                        List.of("id", "Order", "remark"), List.of("id", "order"), " status = 'A' ", 10));

        //PostgreSQL：模式.表双引号；未勾选列时取全部快照列；不限行数
        assertEquals("select \"id\", \"order\" from \"public\".\"t_order\"",
                DbReadSqlBuilder.buildSelect(DynamicDatabase.POSTGRESQL, "\"public\".\"t_order\"",
                        new DbReadSqlBuilder.TableRef(null, "public", "t_order"),
                        List.of("id", "order"), null, null, null));

        //SQL Server：TOP 前置，保留字列方括号引用
        assertEquals("select top 5 [order] from [dbo].[t_order]",
                DbReadSqlBuilder.buildSelect(DynamicDatabase.SQLSERVER, "[dbo].[t_order]",
                        new DbReadSqlBuilder.TableRef(null, "dbo", "t_order"),
                        List.of("order"), null, null, 5));

        //Oracle/DB2：FETCH FIRST ... ROWS ONLY 收尾
        assertEquals("select \"order\" from \"SCOTT\".\"T_ORDER\" fetch first 20 rows only",
                DbReadSqlBuilder.buildSelect(DynamicDatabase.ORACLE, "\"SCOTT\".\"T_ORDER\"",
                        new DbReadSqlBuilder.TableRef(null, "SCOTT", "T_ORDER"),
                        List.of("order"), null, "  ", 20));
        assertEquals("select \"order\" from \"DB2INST1\".\"T_ORDER\" fetch first 20 rows only",
                DbReadSqlBuilder.buildSelect(DynamicDatabase.DB2, "\"DB2INST1\".\"T_ORDER\"",
                        new DbReadSqlBuilder.TableRef(null, "DB2INST1", "T_ORDER"),
                        List.of("order"), null, null, 20));

        //行数上限 0：不加分页子句
        assertEquals("select `id` from `t`",
                DbReadSqlBuilder.buildSelect(DynamicDatabase.MYSQL, "`t`",
                        new DbReadSqlBuilder.TableRef(null, null, "t"), List.of("id"), null, null, 0));
    }
}

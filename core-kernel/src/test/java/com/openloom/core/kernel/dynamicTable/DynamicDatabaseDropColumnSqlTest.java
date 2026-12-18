package com.openloom.core.kernel.dynamicTable;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 删列语句的方言钉子。
 *
 * <p>结构差异页把「库中多出的孤儿列」标为破坏性变更，删列 SQL 由方言统一下发；
 * TDengine 的列一经创建不可删除、SQL92 无此语法，必须返回 null 交人工迁移——
 * 若误给成非 null，页面会把它当成可执行项，执行时在库上报错或被方言静默改写。
 * 其余方言统一为 {@code alter table x drop column y}，表名与列名必须都出现在语句里。</p>
 */
class DynamicDatabaseDropColumnSqlTest {

    @ParameterizedTest
    @EnumSource(DynamicDatabase.class)
    void unsupportedDialectsReturnNull(DynamicDatabase dialect) {
        var sql = dialect.dropColumnSql("t_demo", "old_col");
        if (dialect == DynamicDatabase.TDENGINE || dialect == DynamicDatabase.SQL92) {
            assertNull(sql, dialect + " 不支持删列，必须返回 null 交人工迁移");
            return;
        }
        assertNotNull(sql, dialect + " 应生成删列语句");
    }

    @ParameterizedTest
    @EnumSource(DynamicDatabase.class)
    void sqlShapeIsStable(DynamicDatabase dialect) {
        var sql = dialect.dropColumnSql("t_demo", "old_col");
        if (sql == null) {
            return;
        }
        assertTrue(sql.startsWith("alter table "), dialect + " 的删列语句应以 alter table 开头：" + sql);
        assertTrue(sql.contains("drop column"), dialect + " 的删列语句应含 drop column 子句：" + sql);
        assertTrue(sql.contains("t_demo"), dialect + " 的删列语句应含表名：" + sql);
        assertTrue(sql.contains("old_col"), dialect + " 的删列语句应含列名：" + sql);
        assertFalse(sql.stripTrailing().endsWith(";"), dialect + " 的删列语句不应以分号结尾");
    }
}

package com.openloom.core.kernel.dynamicTable;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.EnumSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 方言 NOT NULL 收紧语句测试。
 *
 * <p>钉住三条：① 无在线加约束语法的方言必须返回 null（调用方据此出「人工迁移」提示，不能生成假 SQL）；
 * ② 可执行方言的语句必须落到目标列并声明 not null；③ 不支持方言清单与结构差异文案保持同源。</p>
 */
class DynamicDatabaseSetNotNullSqlTest {

    /**
     * 无在线加 NOT NULL 语法的方言
     */
    private static final Set<DynamicDatabase> UNSUPPORTED =
            EnumSet.of(DynamicDatabase.CLICKHOUSE, DynamicDatabase.SQLITE, DynamicDatabase.TDENGINE, DynamicDatabase.SQL92);

    @ParameterizedTest
    @EnumSource(DynamicDatabase.class)
    void unsupportedDialectsReturnNull(DynamicDatabase dialect) {
        var sql = dialect.setNotNullSql("t_order", column());
        if (UNSUPPORTED.contains(dialect)) {
            assertNull(sql, dialect + " 不支持在线收紧 NOT NULL");
            return;
        }
        assertNotNull(sql, dialect + " 应生成收紧语句");
        assertTrue(sql.toLowerCase().contains("not null"), dialect + " 语句应声明 not null");
        assertTrue(sql.contains("amount"), dialect + " 语句应落到目标列");
    }

    @Test
    void postgresFamilyUsesSetNotNullSyntax() {
        var sql = DynamicDatabase.POSTGRESQL.setNotNullSql("t_order", column());
        assertNotNull(sql);
        assertTrue(sql.contains("alter column"), "PG 族按列收紧");
        assertTrue(sql.contains("set not null"), "PG 族使用 set not null 语法");
    }

    @Test
    void mysqlRedeclaresWholeColumn() {
        var sql = DynamicDatabase.MYSQL.setNotNullSql("t_order", column());
        assertNotNull(sql);
        assertTrue(sql.contains("modify column"), "MySQL 走整列重定义");
        assertFalse(sql.endsWith(";"), "语句不带分号");
    }

    private static DynamicColumn column() {
        return DynamicColumn.of("amount", DynamicColumnKind.DECIMAL).length(10).scale(2).notNull();
    }
}

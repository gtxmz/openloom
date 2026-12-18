package com.openloom.core.kernel.dynamicTable;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;

/**
 * 方言列类型清单查询测试（「同步到数据库」列类型比对的现状读取）。
 *
 * <p>重点是两条防漂移钉子：手写系统目录查询的方言集合必须与 {@link DynamicDatabase#listIndexesSql()} 一致
 * （漂移了就变成「索引走系统目录、列类型却退回驱动元数据」或反之，两类现状读取的方言口径必须同步）；
 * 每条 SQL 必须恰好一个表名占位符且固定含 column_name/type_name/size/scale 四列
 * （DynamicTableFacade 按列序号取值，列序或占位符漂移会直接读错数据）。</p>
 */
class DynamicDatabaseColumnTypesSqlTest {

    @ParameterizedTest
    @EnumSource(DynamicDatabase.class)
    void handWrittenSetMatchesListIndexesSql(DynamicDatabase dialect) {
        assertEquals(dialect.listIndexesSql() != null, dialect.listColumnTypesSql() != null,
                dialect + " 的列类型清单与索引清单的手写方言集合不一致");
    }

    @ParameterizedTest
    @EnumSource(DynamicDatabase.class)
    void sqlShapeIsStable(DynamicDatabase dialect) {
        var sql = dialect.listColumnTypesSql();
        if (sql == null) {
            return;
        }
        assertFalse(sql.stripTrailing().endsWith(";"), dialect + " 的查询不应以分号结尾");
        assertEquals(1, sql.length() - sql.replace("?", "").length(),
                dialect + " 的查询应恰好 1 个表名占位符");
        assertTrue(sql.contains("column_name"), dialect + " 的查询应含 column_name 列");
        assertTrue(sql.contains("type_name"), dialect + " 的查询应含 type_name 列");
        assertTrue(sql.contains("size"), dialect + " 的查询应含 size 列");
        assertTrue(sql.contains("scale"), dialect + " 的查询应含 scale 列");
    }
}

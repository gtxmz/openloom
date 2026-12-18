package com.openloom.core.kernel.dynamicTable;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 建表语句的列约束形态测试（不连库）。
 *
 * <p>TDengine 的列定义与补列一样不接受 NOT NULL 约束：带必填列建表会直接语法错误，
 * 而补列路径早先已排除 TDengine，两条路径口径必须一致。</p>
 */
class DynamicDatabaseCreateTableSqlTest {

    /**
     * 必填列：ID 主键 + 定长字符串（不同方言走不同物理类型，但都应遵循同一约束口径）
     *
     * @param comment 列注释
     * @return 列清单
     */
    private static List<DynamicColumn> columns(String comment) {
        return List.of(
                DynamicColumn.of("id", DynamicColumnKind.ID).primaryKey(),
                DynamicColumn.of("name", DynamicColumnKind.STRING).length(64).notNull().comment(comment));
    }

    @Test
    void tdengineColumnDefinitionHasNoNotNull() {
        var sql = DynamicDatabase.TDENGINE.createTableSql("t_demo", "演示表", columns("名称")).getFirst();
        assertFalse(sql.contains("not null"), "TDengine 列定义不支持 NOT NULL：" + sql);
        assertTrue(sql.contains("create table"), "应生成建表语句：" + sql);
    }

    @Test
    void otherDialectsKeepNotNull() {
        //对照：非 TDengine/ClickHouse 方言的必填列必须保留 NOT NULL，避免修复误伤
        var sql = DynamicDatabase.MYSQL.createTableSql("t_demo", "演示表", columns("名称")).getFirst();
        assertTrue(sql.contains("not null"), "MySQL 必填列应保留 NOT NULL：" + sql);
    }

    @Test
    void columnDefaultIsRenderedBeforeNotNull() {
        var columns = List.of(DynamicColumn.of("status", DynamicColumnKind.INT).notNull().defaultValue("0"));
        var sql = DynamicDatabase.MYSQL.createTableSql("t_demo", "演示表", columns).getFirst();
        assertTrue(sql.contains("default 0 not null"), "建表应拼接列默认值且位于 NOT NULL 之前：" + sql);
    }

    @Test
    void tdengineColumnDefinitionHasNoDefault() {
        //TDengine 列定义与补列一样不接受 DEFAULT 约束，拼进去会直接语法错误
        var columns = List.of(DynamicColumn.of("status", DynamicColumnKind.INT).notNull().defaultValue("0"));
        var sql = DynamicDatabase.TDENGINE.createTableSql("t_demo", "演示表", columns).getFirst();
        assertFalse(sql.contains("default"), "TDengine 列定义不支持 DEFAULT：" + sql);
    }

    @Test
    void columnWithoutDefaultHasNoDefaultClause() {
        var sql = DynamicDatabase.MYSQL.createTableSql("t_demo", "演示表", columns("名称")).getFirst();
        assertFalse(sql.contains("default"), "未声明默认值不应生成 DEFAULT：" + sql);
    }
}

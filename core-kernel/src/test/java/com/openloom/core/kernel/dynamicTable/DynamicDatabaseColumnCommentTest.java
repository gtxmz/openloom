package com.openloom.core.kernel.dynamicTable;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 补列注释 DDL 测试（实体 {@code @TableColumn(comment)} 经补列落库的防漂移钉子）。
 *
 * <p>背景：补列长期只执行 {@link DynamicDatabase#addColumnSql(String, DynamicColumn)}、不写注释，
 * 导致新增字段在实体上有注释而数据库中没有。本测试钉住策略：MySQL/ClickHouse 内联 COMMENT；
 * Oracle/达梦/PG 族/DB2/H2/DuckDB 生成独立 COMMENT ON；SQL Server（需扩展属性）、SQLite（无注释机制）、
 * TDengine（ALTER ADD COLUMN 语法不含注释选项）、SQL92 返回 null 由调用方跳过。</p>
 */
class DynamicDatabaseColumnCommentTest {

    /**
     * 构造带注释的待补列
     *
     * @param comment 列注释，可为空
     * @return 列定义
     */
    private static DynamicColumn column(String comment) {
        return DynamicColumn.of("nick_name", DynamicColumnKind.STRING).length(50).comment(comment);
    }

    /**
     * MySQL 补列语句内联注释，不再生成独立注释语句
     */
    @Test
    void mysqlAddColumnInlinesComment() {
        var sql = DynamicDatabase.MYSQL.addColumnSql("sys_user", column("昵称"));
        assertTrue(sql.contains("comment '昵称'"), sql);
        assertNull(DynamicDatabase.MYSQL.columnCommentSql("sys_user", column("昵称")));
    }

    /**
     * ClickHouse 补列语句内联注释，不再生成独立注释语句
     */
    @Test
    void clickhouseAddColumnInlinesComment() {
        var sql = DynamicDatabase.CLICKHOUSE.addColumnSql("sys_user", column("昵称"));
        assertTrue(sql.contains("comment '昵称'"), sql);
        assertNull(DynamicDatabase.CLICKHOUSE.columnCommentSql("sys_user", column("昵称")));
    }

    /**
     * COMMENT ON 方言生成独立列注释语句，且补列语句本身不内联注释
     */
    @Test
    void commentOnDialectsEmitStandaloneStatement() {
        var dialects = List.of(DynamicDatabase.ORACLE, DynamicDatabase.DAMENG, DynamicDatabase.POSTGRESQL,
                DynamicDatabase.KINGBASE, DynamicDatabase.GAUSS, DynamicDatabase.DB2, DynamicDatabase.H2,
                DynamicDatabase.DUCKDB);
        for (var dialect : dialects) {
            assertEquals("comment on column \"sys_user\".\"nick_name\" is '昵称'",
                    dialect.columnCommentSql("sys_user", column("昵称")), dialect + " 应生成独立列注释语句");
            assertFalse(dialect.addColumnSql("sys_user", column("昵称")).contains("comment"),
                    dialect + " 补列语句不应内联注释");
        }
    }

    /**
     * SQL Server/SQLite/TDengine/SQL92 无补列注释语句
     */
    @Test
    void dialectsWithoutColumnCommentReturnNull() {
        var dialects = List.of(DynamicDatabase.SQLSERVER, DynamicDatabase.SQLITE,
                DynamicDatabase.TDENGINE, DynamicDatabase.SQL92);
        for (var dialect : dialects) {
            assertNull(dialect.columnCommentSql("sys_user", column("昵称")), dialect + " 无补列注释能力");
        }
    }

    /**
     * TDengine 的 ALTER ADD COLUMN 语法不含列注释选项，补列语句不得拼接 comment
     */
    @Test
    void tdengineAddColumnWithoutComment() {
        var sql = DynamicDatabase.TDENGINE.addColumnSql("sys_user", column("昵称"));
        assertFalse(sql.toLowerCase().contains("comment"), sql);
    }

    /**
     * 无注释（null/空串）时不生成任何注释片段
     */
    @Test
    void emptyCommentSkipsComment() {
        assertNull(DynamicDatabase.POSTGRESQL.columnCommentSql("sys_user", column(null)));
        assertNull(DynamicDatabase.POSTGRESQL.columnCommentSql("sys_user", column("")));
        assertFalse(DynamicDatabase.MYSQL.addColumnSql("sys_user", column("")).contains("comment"));
    }

    /**
     * 注释中的单引号按方言转义，避免 SQL 语法错误
     */
    @Test
    void singleQuoteInCommentIsEscaped() {
        var sql = DynamicDatabase.POSTGRESQL.columnCommentSql("sys_user", column("it's"));
        assertTrue(sql != null && sql.contains("it''s"), sql);
    }
}

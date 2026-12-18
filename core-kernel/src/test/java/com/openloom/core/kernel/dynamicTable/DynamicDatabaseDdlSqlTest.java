package com.openloom.core.kernel.dynamicTable;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 方言 DDL 生成工具的精确文本测试（不连库）。
 *
 * <p>覆盖主键补建、建索引、索引/列注释、建表、补列/改型/删列/收紧必填的拼写与执行顺序：
 * 这些语句由本系统自拼而非 ORM 生成，方言差异（反引号/方括号/双引号、COLUMN 关键字、
 * 约束命名）只能靠逐字断言钉住，模糊包含断言会把「拼错前缀却仍含关键字」的回归放过去。</p>
 */
class DynamicDatabaseDdlSqlTest {

    /**
     * 含保留字的物理表名
     */
    private static final String TABLE = "order";

    /**
     * 补建主键：各方言的引用形式与约束命名（SQLite/ClickHouse/TDengine 不支持在线补建主键）
     *
     * @param dialect 方言
     */
    @ParameterizedTest
    @EnumSource(DynamicDatabase.class)
    void addPrimaryKeySqlMatchesDialect(DynamicDatabase dialect) {
        var expected = switch (dialect) {
            case MYSQL -> "alter table `order` add primary key (`id`, `describe`)";
            case H2 -> "alter table \"order\" add primary key (\"id\", \"describe\")";
            case SQLSERVER -> "alter table [order] add constraint [order_pk] primary key ([id], [describe])";
            case SQLITE, CLICKHOUSE, TDENGINE -> null;
            default -> "alter table \"order\" add constraint \"order_pk\" primary key (\"id\", \"describe\")";
        };

        assertEquals(expected, dialect.addPrimaryKeySql(TABLE, List.of("id", "describe")), dialect + " 主键补建语句不符");
    }

    /**
     * 主键列清单为空或为 null 时不生成语句
     */
    @Test
    void addPrimaryKeySqlWithoutColumnsReturnsNull() {
        assertNull(DynamicDatabase.MYSQL.addPrimaryKeySql(TABLE, List.of()));
        assertNull(DynamicDatabase.MYSQL.addPrimaryKeySql(TABLE, null));
    }

    /**
     * MySQL 唯一多列索引：反引号引用保留字列名，注释内联
     */
    @Test
    void mysqlCreateIndexSqlQuotesReservedIdentifiersAndInlinesComment() {
        var index = DynamicIndex.of("uk_order_no", true, List.of("order", "describe"), "唯一");

        assertEquals("create unique index `uk_order_no` on `order` (`order`, `describe`) comment '唯一'",
                DynamicDatabase.MYSQL.createIndexSql(TABLE, index));
    }

    /**
     * PostgreSQL 唯一多列索引：双引号引用，注释走独立 COMMENT ON
     */
    @Test
    void postgresCreateIndexSqlQuotesByDoubleQuote() {
        var index = DynamicIndex.of("uk_order_no", true, List.of("order", "describe"), "唯一");

        assertEquals("create unique index \"uk_order_no\" on \"order\" (\"order\", \"describe\")",
                DynamicDatabase.POSTGRESQL.createIndexSql(TABLE, index));
    }

    /**
     * SQL Server 建索引：方括号引用，唯一多列与保留字列名
     */
    @Test
    void sqlServerCreateIndexSqlQuotesByBracket() {
        var index = DynamicIndex.of("uk_order_no", true, List.of("order", "describe"));

        assertEquals("create unique index [uk_order_no] on [order] ([order], [describe])",
                DynamicDatabase.SQLSERVER.createIndexSql(TABLE, index));
    }

    /**
     * Oracle 建索引：双引号引用，唯一多列与保留字列名
     */
    @Test
    void oracleCreateIndexSqlQuotesByDoubleQuote() {
        var index = DynamicIndex.of("uk_order_no", true, List.of("order", "describe"));

        assertEquals("create unique index \"uk_order_no\" on \"order\" (\"order\", \"describe\")",
                DynamicDatabase.ORACLE.createIndexSql(TABLE, index));
    }

    /**
     * 非唯一索引不拼接 unique 关键字
     */
    @Test
    void nonUniqueIndexOmitsUniqueKeyword() {
        var index = DynamicIndex.of("idx_order_describe", false, List.of("describe"));

        assertEquals("create index \"idx_order_describe\" on \"order\" (\"describe\")",
                DynamicDatabase.POSTGRESQL.createIndexSql(TABLE, index));
    }

    /**
     * ClickHouse/TDengine 无通用二级索引语法
     */
    @Test
    void clickhouseAndTdengineCreateIndexSqlReturnsNull() {
        var index = DynamicIndex.of("idx_order_describe", false, List.of("describe"));

        assertNull(DynamicDatabase.CLICKHOUSE.createIndexSql(TABLE, index));
        assertNull(DynamicDatabase.TDENGINE.createIndexSql(TABLE, index));
    }

    /**
     * 支持索引注释的方言：独立 COMMENT ON INDEX
     */
    @Test
    void indexCommentSqlSupportedDialects() {
        var index = DynamicIndex.of("uk_order_no", true, List.of("describe"), "唯一");
        var dialects = List.of(DynamicDatabase.ORACLE, DynamicDatabase.DAMENG, DynamicDatabase.POSTGRESQL,
                DynamicDatabase.KINGBASE, DynamicDatabase.GAUSS, DynamicDatabase.DB2, DynamicDatabase.DUCKDB);

        for (var dialect : dialects) {
            assertEquals("comment on index \"uk_order_no\" is '唯一'", dialect.indexCommentSql(TABLE, index),
                    dialect + " 索引注释语句不符");
        }
    }

    /**
     * MySQL 的索引注释在建索引时内联，其余无原生索引注释能力的方言返回 null
     */
    @Test
    void indexCommentSqlUnsupportedDialectsReturnNull() {
        var index = DynamicIndex.of("uk_order_no", true, List.of("describe"), "唯一");
        var dialects = List.of(DynamicDatabase.MYSQL, DynamicDatabase.SQLSERVER, DynamicDatabase.H2,
                DynamicDatabase.SQLITE, DynamicDatabase.CLICKHOUSE, DynamicDatabase.TDENGINE, DynamicDatabase.SQL92);

        for (var dialect : dialects) {
            assertNull(dialect.indexCommentSql(TABLE, index), dialect + " 不应生成索引注释语句");
        }
    }

    /**
     * 索引无备注（空白视为未声明）时不生成注释语句
     */
    @Test
    void indexCommentSqlWithoutCommentReturnsNull() {
        var index = DynamicIndex.of("uk_order_no", true, List.of("describe"), "  ");

        assertNull(DynamicDatabase.POSTGRESQL.indexCommentSql(TABLE, index));
    }

    /**
     * 建索引 DDL 全集顺序：建索引在前、注释在后；不支持建索引的方言返回空列表
     */
    @Test
    void createIndexDdlOrdersCreateBeforeComment() {
        var index = DynamicIndex.of("uk_order_no", true, List.of("describe"), "唯一");

        assertEquals(List.of(
                        "create unique index \"uk_order_no\" on \"order\" (\"describe\")",
                        "comment on index \"uk_order_no\" is '唯一'"),
                DynamicDatabase.POSTGRESQL.createIndexDdl(TABLE, index));
        assertEquals(List.of("create unique index `uk_order_no` on `order` (`describe`) comment '唯一'"),
                DynamicDatabase.MYSQL.createIndexDdl(TABLE, index));
        assertEquals(List.of(), DynamicDatabase.CLICKHOUSE.createIndexDdl(TABLE, index));
    }

    /**
     * 列注释：COMMENT ON 方言生成独立语句，其余返回 null
     */
    @Test
    void columnCommentSqlMatchesDialectCapability() {
        var column = DynamicColumn.of("describe", DynamicColumnKind.STRING).length(64).comment("描述");
        var dialects = List.of(DynamicDatabase.ORACLE, DynamicDatabase.DAMENG, DynamicDatabase.POSTGRESQL,
                DynamicDatabase.KINGBASE, DynamicDatabase.GAUSS, DynamicDatabase.DB2, DynamicDatabase.H2,
                DynamicDatabase.DUCKDB);

        for (var dialect : dialects) {
            assertEquals("comment on column \"order\".\"describe\" is '描述'",
                    dialect.columnCommentSql(TABLE, column), dialect + " 列注释语句不符");
        }
        //MySQL 的列注释随补列/改型语句内联，不生成独立注释语句
        assertNull(DynamicDatabase.MYSQL.columnCommentSql(TABLE, column));
    }

    /**
     * 建表：MySQL 内联表/列注释，保留字标识符逐段反引号引用
     */
    @Test
    void mysqlCreateTableSqlInlinesComments() {
        var statements = DynamicDatabase.MYSQL.createTableSql(TABLE, "订单表", columns());

        assertEquals(List.of("create table `order` (`id` bigint not null primary key, "
                        + "`describe` varchar(64) not null comment '描述', `amount` decimal(10,2)) comment='订单表'"),
                statements);
    }

    /**
     * 建表：PostgreSQL 主语句后追加表注释、列注释
     */
    @Test
    void postgresCreateTableSqlAppendsCommentOn() {
        var statements = DynamicDatabase.POSTGRESQL.createTableSql(TABLE, "订单表", columns());

        assertEquals(List.of(
                "create table \"order\" (\"id\" bigint not null primary key, "
                        + "\"describe\" varchar(64) not null, \"amount\" numeric(10,2))",
                "comment on table \"order\" is '订单表'",
                "comment on column \"order\".\"describe\" is '描述'"), statements);
    }

    /**
     * 建表：SQL Server 方括号引用，注释无原生载体不生成
     */
    @Test
    void sqlServerCreateTableSqlHasNoCommentStatements() {
        var statements = DynamicDatabase.SQLSERVER.createTableSql(TABLE, "订单表", columns());

        assertEquals(List.of("create table [order] ([id] bigint not null primary key, "
                + "[describe] nvarchar(64) not null, [amount] decimal(10,2))"), statements);
    }

    /**
     * 建表：Oracle 用 number/nvarchar2 物理类型，注释独立生成
     */
    @Test
    void oracleCreateTableSqlUsesOracleTypesAndCommentOn() {
        var statements = DynamicDatabase.ORACLE.createTableSql(TABLE, "订单表", columns());

        assertEquals(List.of(
                "create table \"order\" (\"id\" number(21) not null primary key, "
                        + "\"describe\" nvarchar2(64) not null, \"amount\" number(10,2))",
                "comment on table \"order\" is '订单表'",
                "comment on column \"order\".\"describe\" is '描述'"), statements);
    }

    /**
     * 补列：MySQL/SQL Server 不带 COLUMN 以外的括号包裹，Oracle 用括号风格
     */
    @Test
    void addColumnSqlMatchesDialectSyntax() {
        var column = DynamicColumn.of("describe", DynamicColumnKind.STRING).length(64)
                .notNull().defaultValue("'x'").comment("描述");

        assertEquals("alter table `order` add column `describe` varchar(64) default 'x' not null comment '描述'",
                DynamicDatabase.MYSQL.addColumnSql(TABLE, column));
        assertEquals("alter table \"order\" add column \"describe\" varchar(64) default 'x' not null",
                DynamicDatabase.POSTGRESQL.addColumnSql(TABLE, column));
        assertEquals("alter table [order] add [describe] nvarchar(64) default 'x' not null",
                DynamicDatabase.SQLSERVER.addColumnSql(TABLE, column));
        assertEquals("alter table \"order\" add (\"describe\" nvarchar2(64) default 'x' not null)",
                DynamicDatabase.ORACLE.addColumnSql(TABLE, column));
    }

    /**
     * 改型：MySQL 整列重定义须带全约束，Oracle 只声明出现的属性，其余只切类型
     */
    @Test
    void modifyColumnSqlMatchesDialectSyntax() {
        var column = DynamicColumn.of("describe", DynamicColumnKind.STRING).length(64)
                .notNull().defaultValue("'x'").comment("描述");

        assertEquals("alter table `order` modify column `describe` varchar(64) not null default 'x' comment '描述'",
                DynamicDatabase.MYSQL.modifyColumnSql(TABLE, column));
        assertEquals("alter table \"order\" modify (\"describe\" nvarchar2(64) default 'x' not null)",
                DynamicDatabase.ORACLE.modifyColumnSql(TABLE, column));
        assertEquals("alter table [order] alter column [describe] nvarchar(64) not null",
                DynamicDatabase.SQLSERVER.modifyColumnSql(TABLE, column));
        assertEquals("alter table \"order\" alter column \"describe\" type varchar(64)",
                DynamicDatabase.POSTGRESQL.modifyColumnSql(TABLE, column));
        assertNull(DynamicDatabase.SQLITE.modifyColumnSql(TABLE, column));
        assertNull(DynamicDatabase.TDENGINE.modifyColumnSql(TABLE, column));
        assertNull(DynamicDatabase.SQL92.modifyColumnSql(TABLE, column));
    }

    /**
     * 删列：TDengine/SQL92 无此语法
     */
    @Test
    void dropColumnSqlMatchesDialectSupport() {
        assertEquals("alter table `order` drop column `describe`", DynamicDatabase.MYSQL.dropColumnSql(TABLE, "describe"));
        assertEquals("alter table \"order\" drop column \"describe\"",
                DynamicDatabase.POSTGRESQL.dropColumnSql(TABLE, "describe"));
        assertEquals("alter table [order] drop column [describe]",
                DynamicDatabase.SQLSERVER.dropColumnSql(TABLE, "describe"));
        assertEquals("alter table \"order\" drop column \"describe\"",
                DynamicDatabase.ORACLE.dropColumnSql(TABLE, "describe"));
        assertNull(DynamicDatabase.TDENGINE.dropColumnSql(TABLE, "describe"));
        assertNull(DynamicDatabase.SQL92.dropColumnSql(TABLE, "describe"));
    }

    /**
     * 收紧必填：MySQL 复用整列重定义，PG 用 set not null，Oracle/SQL Server 各自语法
     */
    @Test
    void setNotNullSqlMatchesDialectSyntax() {
        var column = DynamicColumn.of("describe", DynamicColumnKind.STRING).length(64).notNull();

        assertEquals("alter table `order` modify column `describe` varchar(64) not null",
                DynamicDatabase.MYSQL.setNotNullSql(TABLE, column));
        assertEquals("alter table \"order\" modify (\"describe\" not null)",
                DynamicDatabase.ORACLE.setNotNullSql(TABLE, column));
        assertEquals("alter table [order] alter column [describe] nvarchar(64) not null",
                DynamicDatabase.SQLSERVER.setNotNullSql(TABLE, column));
        assertEquals("alter table \"order\" alter column \"describe\" set not null",
                DynamicDatabase.POSTGRESQL.setNotNullSql(TABLE, column));
        assertEquals("alter table \"order\" alter column \"describe\" set not null",
                DynamicDatabase.H2.setNotNullSql(TABLE, column));
        assertNull(DynamicDatabase.CLICKHOUSE.setNotNullSql(TABLE, column));
        assertNull(DynamicDatabase.SQLITE.setNotNullSql(TABLE, column));
        assertNull(DynamicDatabase.TDENGINE.setNotNullSql(TABLE, column));
        assertNull(DynamicDatabase.SQL92.setNotNullSql(TABLE, column));
    }

    /**
     * 删索引：MySQL/SQL Server 必须带表名，其余只带索引名
     */
    @Test
    void dropIndexSqlMatchesDialectSyntax() {
        assertEquals("drop index `uk_order_no` on `order`", DynamicDatabase.MYSQL.dropIndexSql(TABLE, "uk_order_no"));
        assertEquals("drop index [uk_order_no] on [order]", DynamicDatabase.SQLSERVER.dropIndexSql(TABLE, "uk_order_no"));
        assertEquals("drop index \"uk_order_no\"", DynamicDatabase.POSTGRESQL.dropIndexSql(TABLE, "uk_order_no"));
        assertEquals("drop index \"uk_order_no\"", DynamicDatabase.ORACLE.dropIndexSql(TABLE, "uk_order_no"));
        assertNull(DynamicDatabase.CLICKHOUSE.dropIndexSql(TABLE, "uk_order_no"));
        assertNull(DynamicDatabase.TDENGINE.dropIndexSql(TABLE, "uk_order_no"));
    }

    /**
     * 建表列定义：保留字列名、必填、列注释与 DECIMAL 精度
     *
     * @return 列定义全集
     */
    private static List<DynamicColumn> columns() {
        return List.of(
                DynamicColumn.of("id", DynamicColumnKind.ID).notNull().primaryKey(),
                DynamicColumn.of("describe", DynamicColumnKind.STRING).length(64).notNull().comment("描述"),
                DynamicColumn.of("amount", DynamicColumnKind.DECIMAL).length(10).scale(2));
    }
}

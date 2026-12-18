package com.openloom.core.service.impl.schema;

import com.openloom.common.exception.ArgumentException;
import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.DynamicIndex;
import com.openloom.core.kernel.dynamicTable.PhysicalTableColumn;
import com.openloom.core.service.impl.schema.DynamicTableFacade.TableIndexSpec;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.schema.DynamicTableFacade;

/**
 * 动态表工具中纯函数与元数据导入部分的精确断言测试。
 *
 * <p>使用范围说明：{@code importTableSpec(dsName, ...)}、{@code importColumns(dsName, ...)}、
 * {@code createTable(EasyEntityQuery, ...)} 等入口依赖注入的数据源与 Solon 容器，无法在无容器单测中构造；
 * 本测试改用同包可见的连接级重载 {@code importColumns(Connection, ...)} / {@code importIndexes(Connection, ...)}
 * 与纯函数 {@code planCreateTable(...)} 覆盖同一实现路径。H2 内存库仅用 JDBC 驱动，不启动容器。</p>
 */
class DynamicTableUtilsTest {

    /**
     * H2 内存库名序号（避免同 JVM 内多个测试类复用同名库互相污染）
     */
    private static long sequence;

    /**
     * SQL Server 限定名：库.模式.表，逐段方括号引用
     */
    @Test
    void qualifiedNameForSqlServerKeepsCatalogAndSchema() {
        assertEquals("[openloom].[dbo].[order]",
                DynamicTableFacade.qualifiedName(DynamicDatabase.SQLSERVER, "openloom", "dbo", "order"));
        assertEquals("[dbo].[order]",
                DynamicTableFacade.qualifiedName(DynamicDatabase.SQLSERVER, null, "dbo", "order"));
        assertEquals("[order]",
                DynamicTableFacade.qualifiedName(DynamicDatabase.SQLSERVER, null, null, "order"));
    }

    /**
     * MySQL 族限定名：模式优先，缺省回退库名，反引号引用
     */
    @Test
    void qualifiedNameForMysqlFamilyPrefersSchemaThenCatalog() {
        assertEquals("`schema_db`.`order`",
                DynamicTableFacade.qualifiedName(DynamicDatabase.MYSQL, "catalog_db", "schema_db", "order"));
        assertEquals("`catalog_db`.`order`",
                DynamicTableFacade.qualifiedName(DynamicDatabase.MYSQL, "catalog_db", null, "order"));
        assertEquals("`catalog_db`.`order`",
                DynamicTableFacade.qualifiedName(DynamicDatabase.MYSQL, "catalog_db", "", "order"));
        assertEquals("`order`",
                DynamicTableFacade.qualifiedName(DynamicDatabase.MYSQL, null, null, "order"));
        assertEquals("`db`.`order`",
                DynamicTableFacade.qualifiedName(DynamicDatabase.TDENGINE, null, "db", "order"));
    }

    /**
     * 其余方言：目录不可跨库引用，只保留模式
     */
    @Test
    void qualifiedNameForOtherDialectsUsesSchemaOnly() {
        assertEquals("\"public\".\"order\"",
                DynamicTableFacade.qualifiedName(DynamicDatabase.POSTGRESQL, "catalog_db", "public", "order"));
        assertEquals("\"order\"",
                DynamicTableFacade.qualifiedName(DynamicDatabase.POSTGRESQL, "catalog_db", null, "order"));
        assertEquals("\"app\".\"order\"",
                DynamicTableFacade.qualifiedName(DynamicDatabase.ORACLE, null, "app", "order"));
    }

    /**
     * 命名空间段去空白，表名必填
     */
    @Test
    void qualifiedNameTrimsPartsAndRejectsEmptyTable() {
        assertEquals("\"public\".\"order\"",
                DynamicTableFacade.qualifiedName(DynamicDatabase.POSTGRESQL, null, " public ", " order "));
        assertEquals("[dbo].[order]",
                DynamicTableFacade.qualifiedName(DynamicDatabase.SQLSERVER, null, " dbo ", " order "));
        assertThrows(ArgumentException.class,
                () -> DynamicTableFacade.qualifiedName(DynamicDatabase.MYSQL, null, null, ""));
        assertThrows(ArgumentException.class,
                () -> DynamicTableFacade.qualifiedName(DynamicDatabase.MYSQL, null, null, null));
    }

    /**
     * 连接级列导入：列序、名称、可空性、主键标记与列注释
     *
     * @throws Exception H2 建表或读取失败
     */
    @Test
    void importColumnsFromH2ReportsOrderNullabilityPrimaryKeyAndRemarks() throws Exception {
        try (var connection = h2("import_columns")) {
            prepareH2DemoTable(connection);

            var columns = DynamicTableFacade.importColumns(connection, DynamicDatabase.H2, null, null, "T_DEMO");

            assertEquals(4, columns.size());
            assertEquals(List.of("ID", "NAME", "AMOUNT", "CREATED_AT"),
                    columns.stream().map(PhysicalTableColumn::name).toList());
            assertEquals(List.of(1, 2, 3, 4), columns.stream().map(PhysicalTableColumn::ordinal).toList());
            assertEquals(List.of(false, false, true, true),
                    columns.stream().map(PhysicalTableColumn::nullable).toList(), "必填列可空标记不符");
            assertEquals(List.of(true, false, false, false),
                    columns.stream().map(PhysicalTableColumn::primaryKey).toList(), "主键标记不符");
            assertEquals("名称", columns.get(1).remarks(), "列注释应取数据库真实注释");
        }
    }

    /**
     * 连接级索引导入：真实索引名/唯一性/列序，主键背后的索引被剔除
     *
     * @throws Exception H2 建表或读取失败
     */
    @Test
    void importIndexesFromH2ExcludesPrimaryKeyIndex() throws Exception {
        try (var connection = h2("import_indexes")) {
            prepareH2DemoTable(connection);

            var indexes = DynamicTableFacade.importIndexes(connection, null, null, "T_DEMO");

            assertEquals(Set.of("UK_DEMO_NAME", "IDX_DEMO_NAME_AMOUNT"),
                    indexes.stream().map(TableIndexSpec::name).collect(Collectors.toSet()),
                    "只应保留显式创建的二级索引");
            var unique = findIndex(indexes, "UK_DEMO_NAME");
            assertEquals(true, unique.unique());
            assertEquals(List.of("NAME"), unique.columns());
            var composite = findIndex(indexes, "IDX_DEMO_NAME_AMOUNT");
            assertEquals(false, composite.unique());
            assertEquals(List.of("NAME", "AMOUNT"), composite.columns());
        }
    }

    /**
     * 建表计划（MySQL）：建表语句在前，索引 DDL 分组在后且内部顺序为建索引→注释
     */
    @Test
    void planCreateTableForMysqlGroupsTableAndIndexStatements() {
        var indexes = List.of(DynamicIndex.of("uk_order_describe", true, List.of("describe"), "唯一"));

        var plan = DynamicTableFacade.planCreateTable(DynamicDatabase.MYSQL, "order", "订单表", demoColumns(), indexes);

        assertEquals(List.of("create table `order` (`id` bigint primary key, "
                        + "`describe` varchar(64) not null comment '描述') comment='订单表'"),
                plan.tableStatements());
        assertEquals(1, plan.indexPlans().size());
        assertEquals("uk_order_describe", plan.indexPlans().getFirst().indexName());
        assertEquals(List.of("create unique index `uk_order_describe` on `order` (`describe`) comment '唯一'"),
                plan.indexPlans().getFirst().statements());
    }

    /**
     * 建表计划（PostgreSQL）：表注释、列注释按执行顺序排在主语句之后
     */
    @Test
    void planCreateTableForPostgresKeepsCommentStatementOrder() {
        var plan = DynamicTableFacade.planCreateTable(DynamicDatabase.POSTGRESQL, "order", "订单表",
                demoColumns(), List.of());

        assertEquals(List.of(
                "create table \"order\" (\"id\" bigint primary key, \"describe\" varchar(64) not null)",
                "comment on table \"order\" is '订单表'",
                "comment on column \"order\".\"describe\" is '描述'"), plan.tableStatements());
        assertTrue(plan.indexPlans().isEmpty(), "未声明索引时不应产生索引计划");
    }

    /**
     * 建表计划（ClickHouse）：方言不支持建索引，索引计划语句为空（由调用方转人工提示）
     */
    @Test
    void planCreateTableForClickhouseYieldsEmptyIndexStatements() {
        var indexes = List.of(DynamicIndex.of("uk_order_describe", true, List.of("describe")));

        var plan = DynamicTableFacade.planCreateTable(DynamicDatabase.CLICKHOUSE, "order", null, demoColumns(), indexes);

        assertEquals(1, plan.indexPlans().size());
        assertEquals("uk_order_describe", plan.indexPlans().getFirst().indexName());
        assertTrue(plan.indexPlans().getFirst().statements().isEmpty(), "ClickHouse 不应生成建索引语句");
    }

    /**
     * 建表计划：索引清单为 null 与空列表等价
     */
    @Test
    void planCreateTableAcceptsNullIndexes() {
        var plan = DynamicTableFacade.planCreateTable(DynamicDatabase.MYSQL, "order", null, demoColumns(), null);

        assertTrue(plan.indexPlans().isEmpty());
        assertFalse(plan.tableStatements().isEmpty());
    }

    /**
     * 建表/索引计划使用的列定义（保留字表名与列名）
     *
     * @return 列定义全集
     */
    private static List<DynamicColumn> demoColumns() {
        return List.of(
                DynamicColumn.of("id", DynamicColumnKind.ID).primaryKey(),
                DynamicColumn.of("describe", DynamicColumnKind.STRING).length(64).notNull().comment("描述"));
    }

    /**
     * 打开 H2 内存库
     *
     * @param prefix 库名前缀
     * @return 连接
     * @throws Exception 驱动加载或连接失败
     */
    private static Connection h2(String prefix) throws Exception {
        return DriverManager.getConnection(
                "jdbc:h2:mem:" + prefix + "_" + (sequence++) + ";DB_CLOSE_DELAY=-1", "sa", "");
    }

    /**
     * 建演示表：主键、必填列、带注释列、唯一索引与复合索引
     *
     * @param connection H2 连接
     * @throws Exception 建表失败
     */
    private static void prepareH2DemoTable(Connection connection) throws Exception {
        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE T_DEMO ("
                    + "ID BIGINT PRIMARY KEY, "
                    + "NAME VARCHAR(64) NOT NULL, "
                    + "AMOUNT DECIMAL(10,2), "
                    + "CREATED_AT TIMESTAMP)");
            statement.execute("COMMENT ON COLUMN T_DEMO.NAME IS '名称'");
            statement.execute("CREATE UNIQUE INDEX UK_DEMO_NAME ON T_DEMO(NAME)");
            statement.execute("CREATE INDEX IDX_DEMO_NAME_AMOUNT ON T_DEMO(NAME, AMOUNT)");
        }
    }

    /**
     * 按名称查找索引
     *
     * @param indexes 索引清单
     * @param name    索引名
     * @return 索引规格
     */
    private static TableIndexSpec findIndex(List<TableIndexSpec> indexes, String name) {
        return indexes.stream().filter(index -> index.name().equals(name)).findFirst().orElseThrow();
    }
}

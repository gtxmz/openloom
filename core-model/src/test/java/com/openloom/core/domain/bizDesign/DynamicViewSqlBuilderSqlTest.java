package com.openloom.core.domain.bizDesign;

import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.PhysicalTableColumn;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 视图 SELECT 生成器的精确文本测试（不连库）。
 *
 * <p>视图定义最终落库为 CREATE VIEW，标识符引用、常量字面量与 UNION ALL 拼写一旦漂移，
 * 轻则建视图失败、重则把常量静默转成错误类型，因此这里按方言逐字断言。</p>
 */
class DynamicViewSqlBuilderSqlTest {

    /**
     * MySQL 单表主路径：反引号引用保留字表/列名，常量与等值过滤按类型化字面量输出
     */
    @Test
    void mysqlSingleBranchBuildsExactSelect() {
        var columns = List.of(column("id", "ID"), column("name", "TEXT"), column("amount", "INTEGER"));
        var sources = new LinkedHashMap<String, ViewColumnSource>();
        sources.put("id", columnSource("id"));
        sources.put("name", columnSource("describe"));
        sources.put("amount", constSource(5));
        var branch = branch("order", sources);
        var filter = new ViewFilterGroup();
        filter.setItems(List.of(filterItem("describe", "eq", "A'B")));
        branch.setFilter(filter);
        var sourceColumns = Map.of("order", List.of(
                physical("id", "bigint"), physical("describe", "varchar", 64)));

        var sql = DynamicViewSqlBuilder.buildSelect(DynamicDatabase.MYSQL, config(columns, List.of(branch)), sourceColumns);

        assertEquals("select `id` as `id`, `describe` as `name`, 5 as `amount` from `order` where `describe` = 'A''B'",
                sql);
    }

    /**
     * PostgreSQL 单表主路径：双引号引用
     */
    @Test
    void postgresSingleBranchBuildsExactSelect() {
        var columns = List.of(column("id", "ID"), column("name", "TEXT"), column("amount", "INTEGER"));
        var sources = new LinkedHashMap<String, ViewColumnSource>();
        sources.put("id", columnSource("id"));
        sources.put("name", columnSource("describe"));
        sources.put("amount", constSource(5));
        var branch = branch("order", sources);
        var filter = new ViewFilterGroup();
        filter.setItems(List.of(filterItem("describe", "eq", "A'B")));
        branch.setFilter(filter);
        var sourceColumns = Map.of("order", List.of(
                physical("id", "bigint"), physical("describe", "varchar", 64)));

        var sql = DynamicViewSqlBuilder.buildSelect(DynamicDatabase.POSTGRESQL, config(columns, List.of(branch)),
                sourceColumns);

        assertEquals("select \"id\" as \"id\", \"describe\" as \"name\", 5 as \"amount\" from \"order\" "
                + "where \"describe\" = 'A''B'", sql);
    }

    /**
     * 多分支：各分支独立生成后以 union all 连接，列别名逐分支重复
     */
    @Test
    void multiBranchJoinsWithUnionAll() {
        var columns = List.of(column("id", "ID"), column("name", "TEXT"));
        var sourcesA = new LinkedHashMap<String, ViewColumnSource>();
        sourcesA.put("id", columnSource("id"));
        sourcesA.put("name", columnSource("name"));
        var sourcesB = new LinkedHashMap<String, ViewColumnSource>();
        sourcesB.put("id", columnSource("id"));
        sourcesB.put("name", columnSource("title"));
        var sourceColumns = Map.of(
                "t_a", List.of(physical("id", "bigint"), physical("name", "varchar", 64)),
                "t_b", List.of(physical("id", "bigint"), physical("title", "varchar", 64)));

        var sql = DynamicViewSqlBuilder.buildSelect(DynamicDatabase.POSTGRESQL,
                config(columns, List.of(branch("t_a", sourcesA), branch("t_b", sourcesB))), sourceColumns);

        assertEquals("select \"id\" as \"id\", \"name\" as \"name\" from \"t_a\" "
                + "union all select \"id\" as \"id\", \"title\" as \"name\" from \"t_b\"", sql);
    }

    /**
     * 未配置映射的输出列：按方言的空值表达式填充（Oracle 裸 null 无法参与类型推导）
     */
    @Test
    void unmappedColumnUsesDialectNullLiteral() {
        var columns = List.of(column("id", "ID"), column("name", "TEXT"));
        var sources = new LinkedHashMap<String, ViewColumnSource>();
        sources.put("id", columnSource("id"));
        var sourceColumns = Map.of("t_order", List.of(physical("id", "bigint")));

        var sql = DynamicViewSqlBuilder.buildSelect(DynamicDatabase.ORACLE,
                config(columns, List.of(branch("t_order", sources))), sourceColumns);

        assertEquals("select \"id\" as \"id\", cast(null as nvarchar2(255)) as \"name\" from \"t_order\"", sql);
    }

    /**
     * 过滤字段为保留字列名：引号包裹后直接参与 is null 判断
     */
    @Test
    void reservedWordFilterColumnIsQuoted() {
        var columns = List.of(column("id", "ID"), column("num", "INTEGER"));
        var sources = new LinkedHashMap<String, ViewColumnSource>();
        sources.put("id", columnSource("id"));
        sources.put("num", columnSource("order"));
        var branch = branch("t_a", sources);
        var filter = new ViewFilterGroup();
        filter.setItems(List.of(filterItem("order", "isNull", null)));
        branch.setFilter(filter);
        var sourceColumns = Map.of("t_a", List.of(physical("id", "bigint"), physical("order", "int")));

        var sql = DynamicViewSqlBuilder.buildSelect(DynamicDatabase.MYSQL, config(columns, List.of(branch)),
                sourceColumns);

        assertEquals("select `id` as `id`, `order` as `num` from `t_a` where `order` is null", sql);
    }

    /**
     * 输出列定义
     *
     * @param name 列名
     * @param type 业务类型
     * @return 输出列
     */
    private static ViewColumn column(String name, String type) {
        var column = new ViewColumn();
        column.setName(name);
        column.setType(type);
        return column;
    }

    /**
     * 列映射（kind=column）
     *
     * @param sourceColumn 源表列名
     * @return 取值来源
     */
    private static ViewColumnSource columnSource(String sourceColumn) {
        var source = new ViewColumnSource();
        source.setKind("column");
        source.setColumn(sourceColumn);
        return source;
    }

    /**
     * 列映射（kind=const）
     *
     * @param value 常量值
     * @return 取值来源
     */
    private static ViewColumnSource constSource(Object value) {
        var source = new ViewColumnSource();
        source.setKind("const");
        source.setValue(value);
        return source;
    }

    /**
     * 数据分支
     *
     * @param table   源表名
     * @param mapping 列映射
     * @return 分支
     */
    private static ViewBranch branch(String table, Map<String, ViewColumnSource> mapping) {
        var branch = new ViewBranch();
        branch.setTable(table);
        branch.setMapping(mapping);
        return branch;
    }

    /**
     * 视图配置
     *
     * @param columns  输出列
     * @param branches 分支
     * @return 配置
     */
    private static ViewConfig config(List<ViewColumn> columns, List<ViewBranch> branches) {
        var config = new ViewConfig();
        config.setColumns(columns);
        config.setBranches(branches);
        return config;
    }

    /**
     * 物理列元数据
     *
     * @param name     列名
     * @param typeName 物理类型名
     * @return 物理列
     */
    private static PhysicalTableColumn physical(String name, String typeName) {
        return physical(name, typeName, null);
    }

    /**
     * 物理列元数据（带长度）
     *
     * @param name     列名
     * @param typeName 物理类型名
     * @param size     长度/精度
     * @return 物理列
     */
    private static PhysicalTableColumn physical(String name, String typeName, Integer size) {
        return new PhysicalTableColumn(name, typeName, size, null, true, null, 1);
    }

    /**
     * 过滤条件叶子
     *
     * @param field    源表列名
     * @param operator 算子
     * @param value    常量值
     * @return 条件叶子
     */
    private static ViewFilterItem filterItem(String field, String operator, Object value) {
        var item = new ViewFilterItem();
        item.setFieldKey(field);
        item.setOperator(operator);
        item.setValueType("CONST");
        item.setValue(value);
        return item;
    }
}

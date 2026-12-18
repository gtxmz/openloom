package com.openloom.core.domain.bizDesign;

import com.openloom.common.exception.ArgumentException;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.PhysicalTableColumn;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 视图 SELECT 构建的跨方言测试（不连库）：UNION ALL 各分支类型族一致性与 LIKE 大小写口径。
 *
 * <p>类型族不一致时 Oracle/DB2/PG/H2 建视图直接报错、MySQL 静默把 {@code 'abc'} 转成 0，
 * 因此在配置期就要拦下；同族内部差异（varchar 长 vs clob、date vs timestamp）按宽松口径放行。
 * LIKE 在 PG/Oracle/H2 默认大小写敏感、MySQL 不敏感，统一 lower 消除差异。</p>
 */
class DynamicViewSqlBuilderUnionFamilyTest {

    /**
     * 测试方言：双引号引用，便于断言 SQL 文本
     */
    private static final DynamicDatabase DIALECT = DynamicDatabase.POSTGRESQL;

    @Test
    void mismatchedFamilyAcrossBranchesRejected() {
        //分支1 的 amount 映射数值列，分支2 未配置映射按输出列声明 TEXT 生成 null：数值族 vs 字符串族
        var columns = List.of(column("id", "ID"), column("amount", "TEXT"));
        var branches = List.of(
                branch("t_a", mapping(Map.of("id", columnSource("id"), "amount", columnSource("amount")))),
                branch("t_b", mapping(Map.of("id", columnSource("id")))));
        var sourceColumns = Map.of(
                "t_a", List.of(physical("id", "bigint", null, null), physical("amount", "int", null, null)),
                "t_b", List.of(physical("id", "bigint", null, null)));
        var e = assertThrows(ArgumentException.class,
                () -> DynamicViewSqlBuilder.buildSelect(DIALECT, config(columns, branches), sourceColumns));
        assertTrue(e.getMessage().contains("类型族不一致"), e.getMessage());
        assertTrue(e.getMessage().contains("amount"), e.getMessage());
    }

    @Test
    void sameFamilyAcrossBranchesAccepted() {
        var columns = List.of(column("id", "ID"), column("amount", "INTEGER"));
        var branches = List.of(
                branch("t_a", mapping(Map.of("id", columnSource("id"), "amount", columnSource("amount")))),
                branch("t_b", mapping(Map.of("id", columnSource("id"), "amount", columnSource("amount")))));
        var sourceColumns = Map.of(
                "t_a", List.of(physical("id", "bigint", null, null), physical("amount", "int", null, null)),
                "t_b", List.of(physical("id", "bigint", null, null), physical("amount", "int", null, null)));
        var sql = DynamicViewSqlBuilder.buildSelect(DIALECT, config(columns, branches), sourceColumns);
        assertTrue(sql.contains(" union all "), sql);
    }

    @Test
    void numericalSubtypesInSameFamilyAccepted() {
        //int 与 decimal 同属数值族：不按物理类型逐一比较，避免合法配置被误拒
        var columns = List.of(column("id", "ID"), column("amount", "DECIMAL"));
        var branches = List.of(
                branch("t_a", mapping(Map.of("id", columnSource("id"), "amount", columnSource("amount")))),
                branch("t_b", mapping(Map.of("id", columnSource("id"), "amount", columnSource("amount")))));
        var sourceColumns = Map.of(
                "t_a", List.of(physical("id", "bigint", null, null), physical("amount", "int", null, null)),
                "t_b", List.of(physical("id", "bigint", null, null), physical("amount", "decimal", 18, 2)));
        var sql = DynamicViewSqlBuilder.buildSelect(DIALECT, config(columns, branches), sourceColumns);
        assertTrue(sql.contains(" union all "), sql);
    }

    @Test
    void unmappableSourceColumnRejected() {
        //源列物理类型无法识别的列不能参与 UNION ALL（族不可判定）
        var columns = List.of(column("id", "ID"), column("shape", "TEXT"));
        var branches = List.of(
                branch("t_a", mapping(Map.of("id", columnSource("id"), "shape", columnSource("shape")))));
        var sourceColumns = Map.of(
                "t_a", List.of(physical("id", "bigint", null, null), physical("shape", "geometry", null, null)));
        var e = assertThrows(ArgumentException.class,
                () -> DynamicViewSqlBuilder.buildSelect(DIALECT, config(columns, branches), sourceColumns));
        assertTrue(e.getMessage().contains("无法识别"), e.getMessage());
    }

    @Test
    void textLikeIsCaseInsensitive() {
        var columns = List.of(column("id", "ID"), column("name", "TEXT"));
        var filterGroup = new ViewFilterGroup();
        filterGroup.setItems(List.of(filterItem("name", "like", "AbC")));
        var branch = branch("t_a", mapping(Map.of("id", columnSource("id"), "name", columnSource("name"))));
        branch.setFilter(filterGroup);
        var sourceColumns = Map.of(
                "t_a", List.of(physical("id", "bigint", null, null), physical("name", "varchar", 64, null)));
        var sql = DynamicViewSqlBuilder.buildSelect(DIALECT, config(columns, List.of(branch)), sourceColumns);
        assertTrue(sql.contains("lower(\"name\") like '%abc%'"), sql);
    }

    @Test
    void textNotLikeAlsoCaseInsensitive() {
        var columns = List.of(column("id", "ID"), column("name", "TEXT"));
        var filterGroup = new ViewFilterGroup();
        filterGroup.setItems(List.of(filterItem("name", "notLike", "XyZ")));
        var branch = branch("t_a", mapping(Map.of("id", columnSource("id"), "name", columnSource("name"))));
        branch.setFilter(filterGroup);
        var sourceColumns = Map.of(
                "t_a", List.of(physical("id", "bigint", null, null), physical("name", "varchar", 64, null)));
        var sql = DynamicViewSqlBuilder.buildSelect(DIALECT, config(columns, List.of(branch)), sourceColumns);
        assertTrue(sql.contains("lower(\"name\") not like '%xyz%'"), sql);
        assertFalse(sql.contains("NOT LIKE"), sql);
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
     * 列映射表（改为可变 Map，构建器只读）
     *
     * @param sources 映射
     * @return 映射表
     */
    private static Map<String, ViewColumnSource> mapping(Map<String, ViewColumnSource> sources) {
        return new LinkedHashMap<>(sources);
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
     * @param size     长度/精度
     * @param scale    标度
     * @return 物理列
     */
    private static PhysicalTableColumn physical(String name, String typeName, Integer size, Integer scale) {
        return new PhysicalTableColumn(name, typeName, size, scale, true, null, 1);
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

package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.node.builtin.DedupeNode;
import com.openloom.dataflow.engine.node.builtin.FilterNode;
import com.openloom.dataflow.engine.node.builtin.MappingNode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 行级热路径节点回归：预处理表达式、懒视图行上下文与映射输出布局优化后，
 * 过滤/映射/去重的取值优先级、列布局与预算语义保持不变。
 *
 * @since 0.0.1
 */
class RowLevelNodesTest {

    private static final List<ColumnSchema> COLUMNS = List.of(
            ColumnSchema.of("id"), ColumnSchema.of("name"), ColumnSchema.of("amount"));

    private static final List<Row> ROWS = List.of(
            new Row(new Object[]{1, "a", 10}),
            new Row(new Object[]{2, "b", 20}));

    private static final List<Row> DUP_ROWS = List.of(
            new Row(new Object[]{1, "a", 10}),
            new Row(new Object[]{2, "a", 20}),
            new Row(new Object[]{3, "b", 30}));

    private final FilterNode filter = new FilterNode();
    private final MappingNode mapping = new MappingNode();
    private final DedupeNode dedupe = new DedupeNode();

    @Test
    void filterPrefersColumnOverVariableAndReadsRowsNamespace() {
        var ctx = context("filter", Map.of("expression", "name == 'a' && row.amount >= min"));
        ctx.setVar("name", "变量值");
        ctx.setVar("min", 5);

        List<Row> result = rowsOf(filter.handle(ctx, List.of(DataSet.of(COLUMNS, ROWS)))[0]);

        assertEquals(1, result.size());
        assertEquals(1, result.getFirst().get(0));
    }

    @Test
    void filterFallsBackToVariables() {
        var ctx = context("filter", Map.of("expression", "amount > threshold"));
        ctx.setVar("threshold", 15);

        List<Row> result = rowsOf(filter.handle(ctx, List.of(DataSet.of(COLUMNS, ROWS)))[0]);

        assertEquals(1, result.size());
        assertEquals(2, result.getFirst().get(0));
    }

    @Test
    void mappingAppendKeepsExistingColumnAndAddsNewOne() {
        var ctx = context("mapping", Map.of("mode", "APPEND", "mappings", List.of(
                Map.of("target", "name", "expr", "'覆盖无效'"),
                Map.of("target", "amount2", "expr", "row.amount * 2"))));

        DataSet output = mapping.handle(ctx, List.of(DataSet.of(COLUMNS, ROWS)))[0];

        assertEquals(List.of("id", "name", "amount", "amount2"), names(output.columns()));
        List<Row> result = rowsOf(output);
        assertEquals("a", result.getFirst().get(1), "APPEND 不应覆盖同名列");
        assertEquals(20, ((Number) result.getFirst().get(3)).intValue());
    }

    @Test
    void mappingReplaceOverwritesExistingColumn() {
        var ctx = context("mapping", Map.of("mode", "REPLACE", "mappings", List.of(
                Map.of("target", "name", "expr", "'替换'"))));

        DataSet output = mapping.handle(ctx, List.of(DataSet.of(COLUMNS, ROWS)))[0];

        List<Row> result = rowsOf(output);
        assertEquals("替换", result.getFirst().get(1));
    }

    @Test
    void mappingDropsColumnsBeforeAppending() {
        var ctx = context("mapping", Map.of("dropColumns", List.of("id"), "mappings", List.of(
                Map.of("target", "amount2", "expr", "amount + 1", "type", "number"))));

        DataSet output = mapping.handle(ctx, List.of(DataSet.of(COLUMNS, ROWS)))[0];

        assertEquals(List.of("name", "amount", "amount2"), names(output.columns()));
        List<Row> result = rowsOf(output);
        assertEquals(3, result.getFirst().size());
        assertEquals(11, ((Number) result.getFirst().get(2)).intValue());
    }

    @Test
    void mappingSameNewColumnAppendFirstWriterWins() {
        var ctx = context("mapping", Map.of("mode", "APPEND", "mappings", List.of(
                Map.of("target", "flag", "expr", "'first'"),
                Map.of("target", "flag", "expr", "'second'"))));

        DataSet output = mapping.handle(ctx, List.of(DataSet.of(COLUMNS, ROWS)))[0];

        assertEquals("first", rowsOf(output).getFirst().get(3));
    }

    @Test
    void dedupeByColumnsKeepsFirstOccurrence() {
        var ctx = context("dedupe", Map.of("columns", List.of("name")));

        List<Row> result = rowsOf(dedupe.handle(ctx, List.of(DataSet.of(COLUMNS, DUP_ROWS)))[0]);

        assertEquals(2, result.size());
        assertEquals(1, result.get(0).get(0));
        assertEquals(3, result.get(1).get(0));
    }

    @Test
    void dedupeAllColumnsDistinguishesRows() {
        var ctx = context("dedupe", Map.of());

        List<Row> result = rowsOf(dedupe.handle(ctx, List.of(DataSet.of(COLUMNS, DUP_ROWS)))[0]);

        assertEquals(3, result.size());
    }

    @Test
    void dedupeRejectsBeyondRowBudget() {
        var ctx = context("dedupe", Map.of(), new MaterializeBudget(1, 32L * 1024 * 1024));

        assertThrows(BusinessException.class,
                () -> rowsOf(dedupe.handle(ctx, List.of(DataSet.of(COLUMNS, DUP_ROWS)))[0]));
    }

    @Test
    void dedupeDuplicateKeysDoNotConsumeBudget() {
        var duplicated = List.of(
                new Row(new Object[]{1, "a", 10}),
                new Row(new Object[]{2, "a", 10}));
        var ctx = context("dedupe", Map.of("columns", List.of("name")),
                new MaterializeBudget(1, 32L * 1024 * 1024));

        List<Row> result = rowsOf(dedupe.handle(ctx, List.of(DataSet.of(COLUMNS, duplicated)))[0]);

        assertEquals(1, result.size());
    }

    /**
     * 构造节点上下文
     *
     * @param type 节点类型
     * @param props 节点配置
     * @return 节点上下文
     */
    private static NodeContext context(String type, Map<String, Object> props) {
        return context(type, props, MaterializeBudget.DEFAULT);
    }

    /**
     * 构造节点上下文（指定物化预算）
     *
     * @param type   节点类型
     * @param props  节点配置
     * @param budget 物化预算
     * @return 节点上下文
     */
    private static NodeContext context(String type, Map<String, Object> props, MaterializeBudget budget) {
        var flow = new DataFlowContext(TriggerContext.manual(1L, "测试", 1L, "127.0.0.1", Map.of()),
                null, Set.of(""), null, budget, null);
        return new NodeContext(flow, "node", "测试", type, new LinkedHashMap<>(props), false);
    }

    /**
     * 排干数据集
     *
     * @param dataSet 数据集
     * @return 行清单
     */
    private static List<Row> rowsOf(DataSet dataSet) {
        List<Row> rows = new ArrayList<>();
        var iterator = BatchIterators.toRows(dataSet);
        while (iterator.hasNext()) {
            rows.add(iterator.next());
        }
        return rows;
    }

    /**
     * 列名清单
     *
     * @param columns 列结构
     * @return 列名
     */
    private static List<String> names(List<ColumnSchema> columns) {
        return columns.stream().map(ColumnSchema::name).toList();
    }
}

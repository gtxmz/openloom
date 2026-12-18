package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.node.builtin.SetVarNode;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 设置变量节点测试：整行取值（首行/末行/第 N 行、列子集）、全部行（列子集/最大行数/物化预算）
 * 与固定值、聚合等既有取值方式的回归。
 *
 * @since 0.0.1
 */
class SetVarNodeTest {

    private static final List<ColumnSchema> COLUMNS = List.of(
            ColumnSchema.of("id"), ColumnSchema.of("name"), ColumnSchema.of("amount"));

    private static final List<Row> ROWS = List.of(
            new Row(new Object[]{1, "a", 10}),
            new Row(new Object[]{2, "b", 20}),
            new Row(new Object[]{3, "c", 30}));

    private final SetVarNode node = new SetVarNode();

    @Test
    void rowFirstKeepsWholeRowMap() {
        var vars = run(MaterializeBudget.DEFAULT,
                Map.of("name", "firstRow", "mode", "ROW", "rowSelect", "FIRST"));

        assertEquals(Map.of("id", 1, "name", "a", "amount", 10), vars.get("firstRow"));
    }

    @Test
    void rowLastWithSingleColumnReturnsScalar() {
        var vars = run(MaterializeBudget.DEFAULT,
                Map.of("name", "lastName", "mode", "ROW", "rowSelect", "LAST", "columns", List.of("name")));

        assertEquals("c", vars.get("lastName"));
    }

    @Test
    void rowIndexPicksNthRowSubset() {
        var vars = run(MaterializeBudget.DEFAULT,
                Map.of("name", "second", "mode", "ROW", "rowSelect", "INDEX", "rowIndex", 2,
                        "columns", List.of("id", "amount")));

        assertEquals(Map.of("id", 2, "amount", 20), vars.get("second"));
    }

    @Test
    void rowBeyondLastYieldsNull() {
        var vars = run(MaterializeBudget.DEFAULT,
                Map.of("name", "missing", "mode", "ROW", "rowSelect", "INDEX", "rowIndex", 9));

        assertEquals(null, vars.get("missing"));
    }

    @Test
    void rowsCollectsAllRowsWithColumnSubset() {
        var vars = run(MaterializeBudget.DEFAULT,
                Map.of("name", "allRows", "mode", "ROWS", "columns", List.of("id", "name")));

        assertEquals(List.of(
                Map.of("id", 1, "name", "a"),
                Map.of("id", 2, "name", "b"),
                Map.of("id", 3, "name", "c")), vars.get("allRows"));
    }

    @Test
    void rowsHonorsUserMaxRows() {
        var vars = run(MaterializeBudget.DEFAULT,
                Map.of("name", "top2", "mode", "ROWS", "maxRows", 2));

        assertEquals(2, ((List<?>) vars.get("top2")).size());
    }

    @Test
    void rowsRejectsBeyondPlatformBudget() {
        var budget = new MaterializeBudget(2, 32L * 1024 * 1024);

        assertThrows(BusinessException.class,
                () -> run(budget, Map.of("name", "allRows", "mode", "ROWS")));
    }

    @Test
    void unknownColumnRejected() {
        assertThrows(BusinessException.class, () -> run(MaterializeBudget.DEFAULT,
                Map.of("name", "bad", "mode", "ROW", "columns", List.of("nope"))));
    }

    @Test
    void fixedAndAggregateModesRemain() {
        var vars = run(MaterializeBudget.DEFAULT, List.of(
                Map.of("name", "sum", "mode", "AGG", "agg", "SUM", "column", "amount"),
                Map.of("name", "first", "mode", "AGG", "agg", "FIRST", "column", "name"),
                Map.of("name", "fixed", "mode", "FIXED", "value", "x")));

        assertEquals(new BigDecimal("60"), vars.get("sum"));
        assertEquals("a", vars.get("first"));
        assertEquals("x", vars.get("fixed"));
    }

    @Test
    void expressionStillEvaluatesWithFirstRowContext() {
        var vars = run(MaterializeBudget.DEFAULT,
                Map.of("name", "label", "mode", "EXPR", "expr", "amount * 2"));

        assertEquals(20, ((Number) vars.get("label")).intValue());
    }

    @Test
    void withDownstreamPassesThroughUpstream() {
        var ctx = newContext(MaterializeBudget.DEFAULT,
                List.of(Map.of("name", "firstRow", "mode", "ROW", "rowSelect", "FIRST")), true);

        DataSet[] outputs = node.handle(ctx, List.of(DataSet.of(COLUMNS, ROWS)));

        assertEquals(1, outputs.length);
        assertEquals(COLUMNS, outputs[0].columns());
        assertEquals(3, countRows(outputs[0]));
        assertEquals(Map.of("id", 1, "name", "a", "amount", 10), ctx.vars().get("firstRow"));
    }

    @Test
    void withoutDownstreamReturnsEmptyOutput() {
        var ctx = newContext(MaterializeBudget.DEFAULT,
                List.of(Map.of("name", "firstRow", "mode", "ROW", "rowSelect", "FIRST")), false);

        DataSet[] outputs = node.handle(ctx, List.of(DataSet.of(COLUMNS, ROWS)));

        assertEquals(1, outputs.length);
        assertEquals(COLUMNS, outputs[0].columns());
        assertEquals(0, countRows(outputs[0]));
        assertEquals(Map.of("id", 1, "name", "a", "amount", 10), ctx.vars().get("firstRow"));
    }

    @Test
    void downstreamRejectsBeyondPlatformBudget() {
        var budget = new MaterializeBudget(2, 32L * 1024 * 1024);

        assertThrows(BusinessException.class, () -> node.handle(
                newContext(budget, List.of(Map.of("name", "firstRow", "mode", "ROW", "rowSelect", "FIRST")), true),
                List.of(DataSet.of(COLUMNS, ROWS))));
    }

    /**
     * 执行节点并返回运行后的变量通道
     *
     * @param budget      物化预算
     * @param assignment  单个赋值项
     * @return 变量通道
     */
    private Map<String, Object> run(MaterializeBudget budget, Map<String, Object> assignment) {
        return run(budget, List.of(assignment));
    }

    /**
     * 执行节点并返回运行后的变量通道
     *
     * @param budget      物化预算
     * @param assignments 赋值项清单
     * @return 变量通道
     */
    private Map<String, Object> run(MaterializeBudget budget, List<Map<String, Object>> assignments) {
        var ctx = newContext(budget, assignments, false);
        node.handle(ctx, List.of(DataSet.of(COLUMNS, ROWS)));
        return ctx.vars();
    }

    /**
     * 构造节点上下文
     *
     * @param budget      物化预算
     * @param assignments 赋值项清单
     * @param downstream  是否存在下游出边
     * @return 节点上下文
     */
    private NodeContext newContext(MaterializeBudget budget, List<Map<String, Object>> assignments, boolean downstream) {
        var flow = new DataFlowContext(TriggerContext.manual(1L, "测试", 1L, "127.0.0.1", Map.of()),
                null, Set.of(""), null, budget, null);
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("assignments", assignments);
        return new NodeContext(flow, "setVar", "设置变量", "builtin:setVar", properties, downstream);
    }

    /**
     * 统计数据集行数
     *
     * @param dataSet 数据集
     * @return 行数
     */
    private long countRows(DataSet dataSet) {
        long total = 0;
        var iterator = BatchIterators.toRows(dataSet);
        while (iterator.hasNext()) {
            iterator.next();
            total++;
        }
        return total;
    }
}

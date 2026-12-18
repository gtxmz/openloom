package com.openloom.dataflow.engine;

import com.openloom.dataflow.engine.node.builtin.AggregateNode;
import com.openloom.dataflow.engine.node.builtin.PivotNode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 产物释放与聚合流式化回归：行数据释放保留列结构与行数、已开始的迭代不受释放影响；
 * 聚合/透视只受分组结果预算约束，不再因输入整体超行预算被拒。
 *
 * @since 0.0.1
 */
class DataSetReleaseTest {

    private static final List<ColumnSchema> COLUMNS = List.of(
            ColumnSchema.of("name"), ColumnSchema.of("flag"), ColumnSchema.of("amount"));

    private static final List<Row> ROWS = List.of(
            new Row(new Object[]{"a", "x", 10}),
            new Row(new Object[]{"a", "x", 20}),
            new Row(new Object[]{"a", "x", 30}));

    @Test
    void releaseRowsKeepsColumnsAndRowCount() {
        DataSet dataSet = DataSet.of(COLUMNS, ROWS);

        dataSet.releaseRows();

        assertEquals(3, dataSet.estimatedRows(), "释放后行计数须保留");
        assertEquals(3, dataSet.columns().size(), "释放后列结构须保留");
        assertEquals(0, rowsOf(dataSet).size(), "未开始迭代即释放，后续无可读行");
    }

    @Test
    void releaseRowsAfterIterationStartedStillDrainsRemaining() {
        DataSet dataSet = DataSet.of(COLUMNS, ROWS);
        var iterator = dataSet.batches();
        var firstBatch = iterator.next();

        dataSet.releaseRows();

        long rows = firstBatch.size();
        while (iterator.hasNext()) {
            rows += iterator.next().size();
        }
        assertEquals(3, rows, "迭代开始后释放不应截断剩余批");
        assertEquals(3, dataSet.estimatedRows());
    }

    @Test
    void streamDataSetReleaseDelegatesToUpstream() {
        DataSet upstream = DataSet.of(COLUMNS, ROWS);
        DataSet wrapped = StreamDataSet.wrap(upstream, COLUMNS, iterator -> iterator);
        var iterator = wrapped.batches();
        while (iterator.hasNext()) {
            iterator.next();
        }

        wrapped.releaseRows();

        // 上游已迭代完成，列结构与行计数仍保留；释放后不再可重新迭代
        assertEquals(3, upstream.estimatedRows());
        assertThrows(IllegalStateException.class, upstream::batches);
    }

    @Test
    void aggregateStreamsBeyondMaterializeRowBudget() {
        // 输入 3 行超过 1 行物化预算，但分组只有 1 组：流式累积后应正常输出
        var ctx = context("aggregate", Map.of(
                "groupBy", List.of("name"),
                "metrics", List.of(Map.of("name", "cnt", "func", "COUNT"))),
                new MaterializeBudget(1, 32L * 1024 * 1024));

        DataSet[] outputs = new AggregateNode().handle(ctx, List.of(DataSet.of(COLUMNS, ROWS)));

        assertEquals(1, outputs[0].estimatedRows());
        assertEquals(3L, ((Number) rowsOf(outputs[0]).getFirst().get(1)).longValue());
    }

    @Test
    void pivotStreamsBeyondMaterializeRowBudget() {
        // 输入 3 行超过 1 行物化预算，但分组只有 1 组、透视值 1 个：流式展开后应正常输出
        var ctx = context("pivot", Map.of(
                "rowKeys", List.of("name"),
                "pivotColumn", "flag",
                "valueColumn", "amount",
                "aggFunc", "SUM",
                "maxColumns", 10),
                new MaterializeBudget(1, 32L * 1024 * 1024));

        DataSet[] outputs = new PivotNode().handle(ctx, List.of(DataSet.of(COLUMNS, ROWS)));

        assertEquals(1, outputs[0].estimatedRows());
        assertEquals(2, outputs[0].columns().size(), "分组列 + 1 个动态列");
        assertEquals(60L, ((Number) rowsOf(outputs[0]).getFirst().get(1)).longValue());
    }

    @Test
    void pivotStillRejectsBeyondGroupBudget() {
        var rows = List.of(
                new Row(new Object[]{"a", "x", 10}),
                new Row(new Object[]{"b", "x", 20}));
        var ctx = context("pivot", Map.of(
                "rowKeys", List.of("name"),
                "pivotColumn", "flag",
                "valueColumn", "amount",
                "aggFunc", "SUM",
                "maxColumns", 10),
                new MaterializeBudget(1, 32L * 1024 * 1024));

        assertThrows(com.openloom.common.exception.BusinessException.class,
                () -> new PivotNode().handle(ctx, List.of(DataSet.of(COLUMNS, rows))));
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
}

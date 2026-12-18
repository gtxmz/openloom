package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.node.builtin.AggregateNode;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 引擎性能优化回归：聚合指标预编译后的精度与分组语义、共享行键语义、
 * 内存数据集行快照（免二次扫描前提）与 SPOOL 批级字节记账。
 *
 * @since 0.0.1
 */
class DataFlowOptimizationTest {

    private static final List<ColumnSchema> COLUMNS = List.of(
            ColumnSchema.of("id"), ColumnSchema.of("amount"), ColumnSchema.of("tag"), ColumnSchema.of("groupKey"));

    private final AggregateNode aggregate = new AggregateNode();

    @Test
    void aggregateMatchesLegacySemanticsForMixedNumbers() {
        List<Row> rows = List.of(
                new Row(new Object[]{1, 10L, "a", "g1"}),
                new Row(new Object[]{2, 20, "b", "g1"}),
                new Row(new Object[]{3, 1.5d, "a", "g1"}),
                new Row(new Object[]{4, new BigDecimal("2.25"), "c", "g1"}),
                new Row(new Object[]{5, 1.5f, "d", "g2"}));
        var ctx = context("builtin:aggregate", Map.of(
                "groupBy", List.of("groupKey"),
                "metrics", List.of(
                        Map.of("name", "total", "func", "SUM", "column", "amount"),
                        Map.of("name", "avg", "func", "AVG", "column", "amount"),
                        Map.of("name", "min", "func", "MIN", "column", "amount"),
                        Map.of("name", "max", "func", "MAX", "column", "amount"),
                        Map.of("name", "cnt", "func", "COUNT", "column", "amount"),
                        Map.of("name", "rows", "func", "COUNT"),
                        Map.of("name", "tags", "func", "COUNT_DISTINCT", "column", "tag"),
                        Map.of("name", "amounts", "func", "COUNT", "column", "amount", "distinct", true))));

        List<Row> out = rowsOf(aggregate.handle(ctx, List.of(DataSet.of(COLUMNS, rows)))[0]);

        assertEquals(2, out.size());
        Row g1 = out.get(0);
        assertEquals("g1", g1.get(0));
        assertEquals(0, new BigDecimal("33.75").compareTo((BigDecimal) g1.get(1)), "SUM 混合数值类型");
        assertEquals(0, new BigDecimal("8.4375").compareTo((BigDecimal) g1.get(2)), "AVG 六位舍入后去尾零");
        assertEquals(1.5d, g1.get(3), "MIN 保留原始值对象");
        assertEquals(20, g1.get(4), "MAX 保留原始值对象");
        assertEquals(4L, g1.get(5), "COUNT 非空值");
        assertEquals(4L, g1.get(6), "COUNT 未配置源列按行计数");
        assertEquals(3L, g1.get(7), "COUNT_DISTINCT");
        assertEquals(4L, g1.get(8), "distinct COUNT，Integer 20 与 Long 20 视作不同值");

        Row g2 = out.get(1);
        assertEquals("g2", g2.get(0));
        assertEquals(0, new BigDecimal("1.5").compareTo((BigDecimal) g2.get(1)), "Float 输入按字符串精确转换");
    }

    @Test
    void aggregateAvgCountsNonNullNumbers() {
        List<ColumnSchema> columns = List.of(ColumnSchema.of("id"), ColumnSchema.of("amount"));
        List<Row> rows = List.of(
                new Row(new Object[]{1, 10L}),
                new Row(new Object[]{2, null}),
                new Row(new Object[]{3, 20}));
        var ctx = context("builtin:aggregate", Map.of(
                "metrics", List.of(Map.of("name", "avg", "func", "AVG", "column", "amount"))));

        List<Row> out = rowsOf(aggregate.handle(ctx, List.of(DataSet.of(columns, rows)))[0]);

        assertEquals(1, out.size());
        assertEquals(0, new BigDecimal("15").compareTo((BigDecimal) out.getFirst().get(0)),
                "空值不参与平均计数，10 与 20 的平均为 15");
    }

    @Test
    void aggregateTreatsNullAndDistinctNumericTypesAsSeparateGroups() {
        List<ColumnSchema> columns = List.of(ColumnSchema.of("id"), ColumnSchema.of("groupKey"));
        List<Row> rows = List.of(
                new Row(new Object[]{1, null}),
                new Row(new Object[]{2, 1}),
                new Row(new Object[]{3, 1L}),
                new Row(new Object[]{4, 1}));
        var ctx = context("builtin:aggregate", Map.of(
                "groupBy", List.of("groupKey"),
                "metrics", List.of(Map.of("name", "cnt", "func", "COUNT"))));

        List<Row> out = rowsOf(aggregate.handle(ctx, List.of(DataSet.of(columns, rows)))[0]);

        assertEquals(3, out.size(), "null 一组、Integer 1 与 Long 1L 不相等");
        assertNull(out.get(0).get(0));
        assertEquals(1L, out.get(0).get(1));
        assertEquals(2L, out.get(1).get(1), "Integer 1 的两行合并");
        assertEquals(1L, out.get(2).get(1), "Long 1L 单独一组");
    }

    @Test
    void rowKeysKeepListEqualitySemantics() {
        int[] indexes = {0, 1};
        Row nullAndInt = new Row(new Object[]{null, 1});
        Row nullAndIntAgain = new Row(new Object[]{null, 1});
        Row nullAndLong = new Row(new Object[]{null, 1L});
        Row plainInt = new Row(new Object[]{5, 1});
        Row plainLong = new Row(new Object[]{5, 1L});

        assertEquals(RowKeys.of(nullAndInt, indexes), RowKeys.of(nullAndIntAgain, indexes));
        assertEquals(RowKeys.of(nullAndInt, indexes).hashCode(), RowKeys.of(nullAndIntAgain, indexes).hashCode());
        assertNotEquals(RowKeys.of(nullAndInt, indexes), RowKeys.of(nullAndLong, indexes));
        assertNull(RowKeys.ofNonNull(nullAndInt, indexes), "含空值不入关联索引");
        assertNotNull(RowKeys.ofNonNull(plainLong, indexes));
        assertNotEquals(RowKeys.ofNonNull(plainInt, indexes), RowKeys.ofNonNull(plainLong, indexes),
                "Integer 1 与 Long 1L 不相等");
        assertEquals(1L, RowKeys.of(plainLong, indexes).value(1), "分量透传原始值对象");
    }

    @Test
    void materializedRowsExposeSnapshotAndEmptyAfterRelease() {
        List<Row> rows = List.of(new Row(new Object[]{1}), new Row(new Object[]{2}));
        List<ColumnSchema> columns = DataSet.columnsOf("id");
        DataSet of = DataSet.of(columns, rows);

        assertEquals(2, of.materializedRows().size());
        List<Row> captured = of.materializedRows();
        of.releaseRows();
        assertEquals(0, of.materializedRows().size(), "释放后引擎读到空");
        assertEquals(2, captured.size(), "已捕获视图不受释放影响（整表单批交付依赖）");
        assertEquals(columns, of.columns());
        assertThrows(UnsupportedOperationException.class, () -> captured.add(new Row(new Object[]{3})));

        DataSet whole = DataSet.whole(columns, rows);
        assertEquals(2, whole.materializedRows().size());
        assertEquals(1, countBatches(whole), "整表单批数据集只产生一批");
    }

    @Test
    void defaultMaterializedRowsIsNullForLazyStreams() {
        DataSet lazy = new DataSet() {
            @Override
            public List<ColumnSchema> columns() {
                return DataSet.columnsOf("id");
            }

            @Override
            public Iterator<Batch> batches() {
                return Collections.emptyIterator();
            }

            @Override
            public void close() {
                // 无资源
            }
        };

        assertNull(lazy.materializedRows(), "流式数据集不走内存快照路径");
    }

    @Test
    void spoolBudgetReleasedBytesAreReusable() {
        Row row = new Row(new Object[]{"abcdef"});
        long batchBytes = MaterializeBudget.estimateBytes(row) * 2;
        MaterializeBudget budget = new MaterializeBudget(1000, batchBytes);
        EdgeChannel channel = new EdgeChannel("e", 4, true, budget, null, 0, null);

        assertTrue(channel.offer(new Batch(0, List.of(row, row))));
        assertEquals(0L, channel.take().number());
        assertTrue(channel.offer(new Batch(1, List.of(row, row))), "取走后字节记账应归零");
    }

    @Test
    void spoolRowBudgetStillRejectsWithOriginalMessage() {
        Row row = new Row(new Object[]{"abcdef"});
        MaterializeBudget budget = new MaterializeBudget(3, 64L * 1024 * 1024);
        EdgeChannel channel = new EdgeChannel("e", 4, true, budget, null, 0, null);

        assertTrue(channel.offer(new Batch(0, List.of(row, row))));
        BusinessException e = assertThrows(BusinessException.class,
                () -> channel.offer(new Batch(1, List.of(row, row))));

        assertTrue(e.getMessage().contains("已超过平台上限 3 行"), e.getMessage());
    }

    @Test
    void spoolStopAndAbortClearQueue() {
        Row row = new Row(new Object[]{"abcdef"});
        MaterializeBudget budget = new MaterializeBudget(1000, 64L * 1024 * 1024);

        EdgeChannel stopped = new EdgeChannel("e1", 4, true, budget, null, 0, null);
        assertTrue(stopped.offer(new Batch(0, List.of(row))));
        stopped.stop();
        assertNull(stopped.take(), "停止后队列已清空");

        EdgeChannel aborted = new EdgeChannel("e2", 4, true, budget, null, 0, null);
        assertTrue(aborted.offer(new Batch(0, List.of(row))));
        aborted.abort(new IllegalStateException("上游失败"));
        assertThrows(BusinessException.class, aborted::take);
    }

    /**
     * 构造节点上下文
     *
     * @param type  节点类型
     * @param props 节点配置
     * @return 节点上下文
     */
    private static NodeContext context(String type, Map<String, Object> props) {
        var flow = new DataFlowContext(TriggerContext.manual(1L, "测试", 1L, "127.0.0.1", Map.of()),
                null, Set.of(""), null, MaterializeBudget.DEFAULT, null);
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
     * 批数量
     *
     * @param dataSet 数据集
     * @return 批数
     */
    private static int countBatches(DataSet dataSet) {
        int batches = 0;
        var iterator = dataSet.batches();
        while (iterator.hasNext()) {
            iterator.next();
            batches++;
        }
        return batches;
    }
}

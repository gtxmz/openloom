package com.openloom.dataflow.engine;

import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.builtin.AggregateNode;
import com.openloom.dataflow.engine.node.builtin.DedupeNode;
import com.openloom.dataflow.engine.node.builtin.FilterNode;
import com.openloom.dataflow.engine.node.builtin.JoinNode;
import com.openloom.dataflow.engine.node.builtin.MappingNode;
import com.openloom.core.dataflow.engine.node.builtin.ScriptNode;
import com.openloom.dataflow.engine.node.builtin.SetVarNode;
import com.openloom.dataflow.engine.node.builtin.SortNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 数据流节点性能基准（手动运行）：内存数据集上逐节点测吞吐与堆峰值，用于优化前后对比。
 * <p>运行方式：{@code mvn -pl openloom-core -am test -Dtest=DataFlowBenchmarkTest -Dbenchmark.enabled=true}，
 * 规模可用 {@code -Dbenchmark.rows=1000000} 调整。前置预热 {@code -Dbenchmark.warmup}、测量轮次
 * {@code -Dbenchmark.rounds}。输出每节点最优单轮耗时、吞吐（行/秒）与堆峰值。</p>
 *
 * @since 0.0.1
 */
@EnabledIfSystemProperty(named = "benchmark.enabled", matches = "true")
class DataFlowBenchmarkTest {

    private static final int ROWS = Integer.getInteger("benchmark.rows", 100_000);
    private static final int WARMUP = Integer.getInteger("benchmark.warmup", 2);
    private static final int ROUNDS = Integer.getInteger("benchmark.rounds", 5);

    private static final List<ColumnSchema> COLUMNS = List.of(
            ColumnSchema.of("id"), ColumnSchema.of("name"), ColumnSchema.of("amount"),
            ColumnSchema.of("groupKey"), ColumnSchema.of("status"));

    private static final List<ColumnSchema> RIGHT_COLUMNS = List.of(
            ColumnSchema.of("id"), ColumnSchema.of("name"), ColumnSchema.of("amount"));

    private static final List<Row> INPUT_ROWS = buildRows(ROWS);

    private static final List<Row> RIGHT_ROWS = buildRightRows(Math.min(ROWS, 200_000));

    /**
     * 基准入口：逐节点输出耗时、吞吐与堆峰值
     */
    @Test
    void run() throws Exception {
        System.out.println("== 数据流节点基准 rows=" + ROWS + " warmup=" + WARMUP + " rounds=" + ROUNDS + " ==");
        bench(new FilterNode(), props(Map.of("expression", "amount > 500")));
        bench(new MappingNode(), props(Map.of(
                "mode", "APPEND",
                "mappings", List.of(
                        Map.of("target", "amount2", "expr", "amount * 2", "type", "number"),
                        Map.of("target", "paid", "expr", "status == 'PAID'", "type", "boolean")))));
        bench(new MappingNode(), props(Map.of(
                "mode", "REPLACE",
                "mappings", List.of(
                        Map.of("target", "amount", "expr", "amount * 2", "type", "number"),
                        Map.of("target", "status", "expr", "status == 'PAID'", "type", "boolean")))));
        bench(new AggregateNode(), props(Map.of(
                "groupBy", List.of("groupKey"),
                "metrics", List.of(
                        Map.of("name", "total", "func", "SUM", "column", "amount"),
                        Map.of("name", "count", "func", "COUNT", "column", "id"),
                        Map.of("name", "avg", "func", "AVG", "column", "amount"),
                        Map.of("name", "distinctName", "func", "COUNT_DISTINCT", "column", "name")))));
        bench(new SetVarNode(), props(Map.of("assignments", List.of(
                Map.of("name", "total", "mode", "AGG", "agg", "SUM", "column", "amount")))));
        bench(new DedupeNode(), props(Map.of("columns", List.of("name", "amount"))));
        bench(new SortNode(), props(Map.of("orders", List.of(
                Map.of("column", "amount", "desc", true),
                Map.of("column", "name", "desc", false)))));
        bench(new JoinNode(), props(Map.of(
                "joinType", "INNER",
                "leftKeys", List.of("id"),
                "rightKeys", List.of("id"))),
                () -> List.of(DataSet.of(COLUMNS, INPUT_ROWS), DataSet.of(RIGHT_COLUMNS, RIGHT_ROWS)));
        benchScript();
    }

    /**
     * 脚本节点基准（编译环境不可用时跳过）
     */
    private void benchScript() {
        try {
            bench(new ScriptNode(), props(Map.of("code", "return rows;")));
        } catch (Exception e) {
            System.out.println("script          跳过（" + e.getClass().getSimpleName() + ": " + e.getMessage() + "）");
        }
    }

    /**
     * 执行并输出单节点基准（单输入）
     *
     * @param node  节点
     * @param props 节点配置
     */
    private void bench(NodeHandler node, Map<String, Object> props) throws Exception {
        bench(node, props, () -> List.of(DataSet.of(COLUMNS, INPUT_ROWS)));
    }

    /**
     * 执行并输出单节点基准（可多输入）
     *
     * @param node   节点
     * @param props  节点配置
     * @param inputs 每轮输入数据集工厂（数据集只能消费一次）
     */
    private void bench(NodeHandler node, Map<String, Object> props,
                       Supplier<List<DataSet>> inputs) throws Exception {
        long best = Long.MAX_VALUE;
        long outputRows = 0;
        long heapPeak = 0;
        for (int round = 0; round < WARMUP + ROUNDS; round++) {
            var ctx = context();
            var nodeContext = new NodeContext(ctx, "bench", node.displayName(), node.type(), props);
            var input = inputs.get();
            resetPeak();
            long start = System.nanoTime();
            DataSet[] outputs = node.handle(nodeContext, input);
            long rowsOut = 0;
            for (DataSet output : outputs) {
                rowsOut += drain(output);
            }
            long cost = System.nanoTime() - start;
            if (round >= WARMUP) {
                best = Math.min(best, cost);
                outputRows = rowsOut;
                heapPeak = Math.max(heapPeak, heapPeak());
            }
        }
        double millis = best / 1_000_000.0;
        double rowsPerSecond = ROWS / (best / 1_000_000_000.0);
        System.out.printf("%-16s best %9.2f ms | %12.0f 行/秒 | 输出 %8d 行 | 堆峰值 %6.1f MB%n",
                node.displayName(), millis, rowsPerSecond, outputRows, heapPeak / 1024.0 / 1024.0);
    }

    /**
     * 排干数据集并返回行数
     *
     * @param dataSet 数据集
     * @return 行数
     */
    private static long drain(DataSet dataSet) {
        long rows = 0;
        var batches = dataSet.batches();
        while (batches.hasNext()) {
            rows += batches.next().size();
        }
        return rows;
    }

    /**
     * 构造运行上下文（物化预算放大到可容纳全部行，避免聚合被预算拒绝）
     *
     * @return 运行上下文
     */
    private static DataFlowContext context() {
        var budget = new MaterializeBudget(ROWS * 2, 1024L * 1024 * 1024);
        return new DataFlowContext(TriggerContext.manual(1L, "基准", 1L, "127.0.0.1", Map.of()),
                null, Set.of(""), null, budget, null);
    }

    /**
     * 构造可修改的节点配置
     *
     * @param entries 配置项
     * @return 配置映射
     */
    private static Map<String, Object> props(Map<String, Object> entries) {
        return new LinkedHashMap<>(entries);
    }

    /**
     * 构造输入行
     *
     * @param size 行数
     * @return 行清单
     */
    private static List<Row> buildRows(int size) {
        List<Row> rows = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            rows.add(new Row(new Object[]{i, "name-" + (i % 100), BigDecimal.valueOf(i % 1000),
                    "g" + (i % 1000), (i & 1) == 0 ? "PAID" : "NEW"}));
        }
        return rows;
    }

    /**
     * 构造关联右表行（id 与左表一一对应）
     *
     * @param size 行数
     * @return 行清单
     */
    private static List<Row> buildRightRows(int size) {
        List<Row> rows = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            rows.add(new Row(new Object[]{i, "r-" + (i % 100), BigDecimal.valueOf(i % 1000)}));
        }
        return rows;
    }

    /**
     * 重置堆池峰值统计
     */
    private static void resetPeak() {
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() != MemoryType.HEAP || !pool.isValid()) {
                continue;
            }
            try {
                pool.resetPeakUsage();
            } catch (UnsupportedOperationException e) {
                // 部分池不支持峰值重置，忽略
            }
        }
    }

    /**
     * 当前堆池峰值合计
     *
     * @return 峰值字节
     */
    private static long heapPeak() {
        long peak = 0;
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() == MemoryType.HEAP) {
                peak += pool.getPeakUsage().getUsed();
            }
        }
        return peak;
    }
}

package com.openloom.dataflow.engine;

import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.builtin.VirtualNode;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * 同源多入边测试：源节点同一输出端口的两条边直连同一虚拟节点（顺序读双输入），
 * 第 2 条边自动进入 SPOOL 模式（无界 + 物化预算），避免有界队列互相等待造成死锁。
 *
 * @since 0.0.1
 */
class PushJoinDualInputTest {

    private static final int BATCH_ROWS = 3;
    private static final int BATCH_COUNT = 6;
    private static final List<ColumnSchema> COLUMNS = List.of(ColumnSchema.of("id"));

    @Test
    void sameSourceDualInputDoesNotDeadlock() {
        var def = new DfDefinition();
        def.getNodes().add(node("src", MultiBatchSourceNode.TYPE));
        def.getNodes().add(node("v", "builtin:virtual"));
        def.getNodes().add(node("sink", CountingSinkNode.TYPE));
        var first = edge("e1", "src", "v");
        var second = edge("e2", "src", "v");
        def.getEdges().addAll(List.of(first, second, edge("e3", "v", "sink")));

        var engine = new DataFlowEngine();
        var sink = new CountingSinkNode();
        DataFlowTestSupport.inject(engine, "registry", DataFlowTestSupport.registry(
                new MultiBatchSourceNode(), new VirtualNode(), sink));
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", new SchemaRuleValidator());
        var ctx = context();

        var outcome = assertTimeoutPreemptively(Duration.ofSeconds(20), () -> engine.run(def, ctx));

        assertEquals(DfRunStatusEnum.SUCCESS, outcome.getStatus());
        assertEquals((long) BATCH_ROWS * BATCH_COUNT * 2, sink.rows.get(),
                "虚拟节点应顺序合并两条入边（每条完整读到）");
        assertEquals((long) BATCH_ROWS * BATCH_COUNT, outcome.getRowsRead());
    }

    private static DataFlowContext context() {
        return new DataFlowContext(TriggerContext.manual(1L, "测试", 1L, "127.0.0.1", Map.of()),
                null, Set.of(""), null, MaterializeBudget.DEFAULT, null);
    }

    private static DfNodeSpec node(String id, String type) {
        var node = new DfNodeSpec();
        node.setId(id);
        node.setType(type);
        return node;
    }

    private static DfEdgeSpec edge(String id, String source, String target) {
        var edge = new DfEdgeSpec();
        edge.setId(id);
        edge.setSource(source);
        edge.setTarget(target);
        edge.setSourcePort(0);
        edge.setTargetPort(0);
        return edge;
    }

    /**
     * 多批数据源：6 批 × 3 行（超过通道默认容量 4 批）
     */
    private static final class MultiBatchSourceNode implements NodeHandler {
        private static final String TYPE = "builtin:testMultiBatch";

        @Override
        public String type() {
            return TYPE;
        }

        @Override
        public String group() {
            return "read";
        }

        @Override
        public int inputArity() {
            return 0;
        }

        @Override
        public int outputArity() {
            return 1;
        }

        @Override
        public boolean reusableOutputs() {
            return true;
        }

        @Override
        public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
            return new DataSet[]{new DataSet() {
                @Override
                public List<ColumnSchema> columns() {
                    return COLUMNS;
                }

                @Override
                public Iterator<Batch> batches() {
                    return new Iterator<>() {
                        private int batchNo;

                        @Override
                        public boolean hasNext() {
                            return batchNo < BATCH_COUNT;
                        }

                        @Override
                        public Batch next() {
                            List<Row> rows = new ArrayList<>(BATCH_ROWS);
                            for (int i = 0; i < BATCH_ROWS; i++) {
                                rows.add(new Row(new Object[]{batchNo * BATCH_ROWS + i}));
                            }
                            return new Batch(batchNo++, rows);
                        }
                    };
                }

                @Override
                public void close() {
                    // 无资源
                }
            }};
        }
    }

    /**
     * 计数汇聚节点：读空输入并记录行数
     */
    private static final class CountingSinkNode implements NodeHandler {
        private static final String TYPE = "builtin:testCountingSink";
        private final java.util.concurrent.atomic.AtomicLong rows = new java.util.concurrent.atomic.AtomicLong();

        @Override
        public String type() {
            return TYPE;
        }

        @Override
        public int inputArity() {
            return 1;
        }

        @Override
        public int outputArity() {
            return 0;
        }

        @Override
        public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
            var iterator = BatchIterators.toRows(inputs.getFirst());
            while (iterator.hasNext()) {
                iterator.next();
                rows.incrementAndGet();
            }
            return new DataSet[0];
        }
    }
}

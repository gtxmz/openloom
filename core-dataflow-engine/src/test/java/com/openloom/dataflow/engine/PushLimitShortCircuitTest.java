package com.openloom.dataflow.engine;

import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.builtin.LimitNode;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * 限行短路测试：限行节点取满后关闭入边通道，上游推送被停止（不会白白读完整条大流量数据）。
 *
 * @since 0.0.1
 */
class PushLimitShortCircuitTest {

    private static final int BATCH_ROWS = 10;
    private static final int BATCH_COUNT = 1_000;
    private static final int LIMIT = 5;
    private static final List<ColumnSchema> COLUMNS = List.of(ColumnSchema.of("id"));

    @Test
    void limitStopsUpstreamPush() {
        var def = new DfDefinition();
        def.getNodes().add(node("src", HugeSourceNode.TYPE));
        var limit = node("limit", "builtin:limit");
        limit.getProperties().put("offset", 0);
        limit.getProperties().put("count", LIMIT);
        def.getNodes().add(limit);
        def.getNodes().add(node("sink", CountingSinkNode.TYPE));
        def.getEdges().addAll(List.of(edge("e1", "src", "limit"), edge("e2", "limit", "sink")));

        var engine = new DataFlowEngine();
        var sink = new CountingSinkNode();
        DataFlowTestSupport.inject(engine, "registry",
                DataFlowTestSupport.registry(new HugeSourceNode(), new LimitNode(), sink));
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", new SchemaRuleValidator());
        var ctx = context();

        var outcome = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> engine.run(def, ctx));

        assertEquals(DfRunStatusEnum.SUCCESS, outcome.getStatus());
        assertEquals(LIMIT, sink.rows.get(), "限行节点只向下游输出限定行数");
        var src = outcome.getNodeStates().stream()
                .filter(state -> "src".equals(state.nodeId())).findFirst().orElseThrow();
        assertTrue(src.rowsOut() < 100, "限行取满后应短路上游，实际推送行数应远小于全量 10000 行");
    }

    private static DataFlowContext context() {
        return new DataFlowContext(TriggerContext.manual(1L, "测试", 1L, "127.0.0.1", Map.of()),
                null, Set.of(""), null, MaterializeBudget.DEFAULT, null);
    }

    private static DfNodeSpec node(String id, String type) {
        var node = new DfNodeSpec();
        node.setId(id);
        node.setType(type);
        node.setProperties(new java.util.LinkedHashMap<>());
        return node;
    }

    private static DfEdgeSpec edge(String id, String source, String target) {
        var edge = new DfEdgeSpec();
        edge.setId(id);
        edge.setSource(source);
        edge.setTarget(target);
        return edge;
    }

    /**
     * 大流量数据源：1000 批 × 10 行
     */
    private static final class HugeSourceNode implements NodeHandler {
        private static final String TYPE = "builtin:testHugeSource";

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
     * 计数汇聚节点
     */
    private static final class CountingSinkNode implements NodeHandler {
        private static final String TYPE = "builtin:testLimitSink";
        private final AtomicLong rows = new AtomicLong();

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

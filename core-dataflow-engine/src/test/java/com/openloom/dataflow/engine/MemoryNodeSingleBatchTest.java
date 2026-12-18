package com.openloom.dataflow.engine;

import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * 内存型节点单批交付测试：memResident 节点读完全部输入后，整表作为一个批送达下游。
 *
 * @since 0.0.1
 */
class MemoryNodeSingleBatchTest {

    private static final List<ColumnSchema> COLUMNS = List.of(ColumnSchema.of("id"));
    private static final int TOTAL_ROWS = 1200;

    @Test
    void memResidentOutputArrivesAsSingleBatch() {
        var def = new DfDefinition();
        def.getNodes().add(node("src", RowsSourceNode.TYPE));
        def.getNodes().add(node("mem", MemoryPassNode.TYPE));
        def.getNodes().add(node("sink", BatchCountingSinkNode.TYPE));
        def.getEdges().addAll(List.of(edge("e1", "src", "mem"), edge("e2", "mem", "sink")));

        var engine = new DataFlowEngine();
        var sink = new BatchCountingSinkNode();
        DataFlowTestSupport.inject(engine, "registry", DataFlowTestSupport.registry(
                new RowsSourceNode(), new MemoryPassNode(), sink));
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", new SchemaRuleValidator());
        var ctx = context();

        var outcome = assertTimeoutPreemptively(Duration.ofSeconds(20), () -> engine.run(def, ctx));

        assertEquals(DfRunStatusEnum.SUCCESS, outcome.getStatus());
        assertEquals(TOTAL_ROWS, sink.rows.get(), "下游应读到全部行");
        assertEquals(1, sink.batches.get(), "内存型节点下游应只收到一个批");
        assertEquals(TOTAL_ROWS, outcome.getRowsRead());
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
     * 内存切批源：1200 行，按 500 行切 3 批保证上游确有多个批
     */
    private static final class RowsSourceNode implements NodeHandler {
        private static final String TYPE = "builtin:testRowsSource";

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
            List<Row> rows = new ArrayList<>(TOTAL_ROWS);
            for (int i = 0; i < TOTAL_ROWS; i++) {
                rows.add(new Row(new Object[]{i}));
            }
            return new DataSet[]{DataSet.of(COLUMNS, rows)};
        }
    }

    /**
     * 内存型透传节点：handle 只交出上游，消费发生在引擎物化阶段
     */
    private static final class MemoryPassNode implements NodeHandler {
        private static final String TYPE = "builtin:testMemoryPass";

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
            return 1;
        }

        @Override
        public boolean memResident() {
            return true;
        }

        @Override
        public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
            return new DataSet[]{inputs.getFirst()};
        }
    }

    /**
     * 批计数汇聚节点：记录收到的批次数与行数
     */
    private static final class BatchCountingSinkNode implements NodeHandler {
        private static final String TYPE = "builtin:testBatchCountingSink";
        private final AtomicLong rows = new AtomicLong();
        private final AtomicInteger batches = new AtomicInteger();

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
            Iterator<Batch> iterator = inputs.getFirst().batches();
            while (iterator.hasNext()) {
                Batch batch = iterator.next();
                batches.incrementAndGet();
                rows.addAndGet(batch.size());
            }
            return new DataSet[0];
        }
    }
}

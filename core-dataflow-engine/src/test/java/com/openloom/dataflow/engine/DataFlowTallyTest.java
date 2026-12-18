package com.openloom.dataflow.engine;

import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 行数统计测试：推模型下读节点主动推送给下游，成功路径会抽干未消费的输入，
 * 因此运行结束时节点终态即真实行数（不再存在"未消费=0"）。
 *
 * @since 0.0.1
 */
class DataFlowTallyTest {

    private static final String READ_TYPE = "builtin:testLazyRead";
    private static final String SINK_TYPE = "builtin:testNoConsumeSink";
    private static final long BATCH_ROWS = 3;
    private static final int BATCH_COUNT = 2;

    /**
     * 下游不消费输入时，成功收尾会抽干通道，上游被完整推送，行数终态即真实值
     */
    @Test
    void rowsAreCountedWhenUpstreamPushed() {
        var engine = engine();
        var ctx = context();
        var outcome = engine.run(flow(), ctx);

        assertEquals(DfRunStatusEnum.SUCCESS, outcome.getStatus());
        assertEquals(BATCH_ROWS * BATCH_COUNT, outcome.getRowsRead(), "上游被推送完毕，读取行数应为实际行数");
        assertEquals(0L, outcome.getRowsWritten());

        var readState = outcome.getNodeStates().stream()
                .filter(state -> "read".equals(state.nodeId()))
                .findFirst().orElseThrow();
        assertEquals(BATCH_ROWS * BATCH_COUNT, readState.rowsOut(), "读节点输出行数应为实际推送行数");
    }

    private static DfDefinition flow() {
        var def = new DfDefinition();
        def.getNodes().add(node("read", READ_TYPE));
        def.getNodes().add(node("sink", SINK_TYPE));
        var edge = new DfEdgeSpec();
        edge.setId("read->sink");
        edge.setSource("read");
        edge.setTarget("sink");
        edge.setSourcePort(0);
        edge.setTargetPort(0);
        def.getEdges().add(edge);
        return def;
    }

    private static DfNodeSpec node(String id, String type) {
        var node = new DfNodeSpec();
        node.setId(id);
        node.setType(type);
        node.setName(id);
        return node;
    }

    private static DataFlowEngine engine() {
        var dataFlowEngine = new DataFlowEngine();
        DataFlowTestSupport.inject(dataFlowEngine, "registry",
                DataFlowTestSupport.registry(new LazyReadNode(), new NoConsumeSinkNode()));
        DataFlowTestSupport.inject(dataFlowEngine, "schemaRuleValidator", new SchemaRuleValidator());
        return dataFlowEngine;
    }

    private static DataFlowContext context() {
        return new DataFlowContext(TriggerContext.manual(1L, "测试", 1L, "127.0.0.1", Map.of()),
                null, Set.of(""), null, MaterializeBudget.DEFAULT, null);
    }

    /**
     * 测试读节点：输出惰性数据集（预估行数 -1，消费时计数）
     */
    private static final class LazyReadNode implements NodeHandler {
        @Override
        public String type() {
            return READ_TYPE;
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
            return new DataSet[]{new LazyDataSet()};
        }
    }

    /**
     * 测试汇聚节点：接收上游但不消费（模拟接口输出节点 DATA 模式）
     */
    private static final class NoConsumeSinkNode implements NodeHandler {
        @Override
        public String type() {
            return SINK_TYPE;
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
            ctx.reportRows(0, 0);
            return new DataSet[0];
        }
    }

    /**
     * 惰性数据集：批迭代时累计已消费行数
     */
    private static final class LazyDataSet implements DataSet {
        private final List<ColumnSchema> columns = List.of(ColumnSchema.of("id"));
        private long consumed;
        private boolean iterated;

        @Override
        public List<ColumnSchema> columns() {
            return columns;
        }

        @Override
        public Iterator<Batch> batches() {
            if (iterated) {
                throw new IllegalStateException("数据流数据集只能消费一次");
            }
            iterated = true;
            return new Iterator<>() {
                private int batchNo;

                @Override
                public boolean hasNext() {
                    return batchNo < BATCH_COUNT;
                }

                @Override
                public Batch next() {
                    if (!hasNext()) {
                        throw new NoSuchElementException();
                    }
                    var rows = new ArrayList<Row>();
                    for (int i = 0; i < BATCH_ROWS; i++) {
                        rows.add(new Row(new Object[]{batchNo * BATCH_ROWS + i}));
                    }
                    consumed += rows.size();
                    return new Batch(batchNo++, rows);
                }
            };
        }

        @Override
        public long consumedRows() {
            return consumed;
        }

        @Override
        public void close() {
            // 无资源
        }
    }
}

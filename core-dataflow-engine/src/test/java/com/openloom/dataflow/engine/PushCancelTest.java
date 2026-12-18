package com.openloom.dataflow.engine;

import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 取消测试：运行中被取消后全部通道停止、节点线程及时退出，运行终态为 CANCELED（不挂起）。
 *
 * @since 0.0.1
 */
class PushCancelTest {

    private static final int BATCH_ROWS = 10;
    private static final int BATCH_COUNT = 200;
    private static final List<ColumnSchema> COLUMNS = List.of(ColumnSchema.of("id"));

    @Test
    void cancelStopsRunWithoutHanging() {
        var def = new DfDefinition();
        def.getNodes().add(node("src", CancelSourceNode.TYPE));
        def.getNodes().add(node("sink", SlowSinkNode.TYPE));
        def.getEdges().add(edge("e1", "src", "sink"));

        var engine = new DataFlowEngine();
        var sink = new SlowSinkNode();
        DataFlowTestSupport.inject(engine, "registry",
                DataFlowTestSupport.registry(new CancelSourceNode(), sink));
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", new SchemaRuleValidator());
        var ctx = context();

        var outcome = assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            Thread canceller = new Thread(() -> {
                try {
                    if (sink.firstBatch.await(10, TimeUnit.SECONDS)) {
                        ctx.cancel();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            canceller.start();
            var result = engine.run(def, ctx);
            canceller.interrupt();
            return result;
        });

        assertEquals(DfRunStatusEnum.CANCELED, outcome.getStatus());
        assertTrue(sink.consumed.get() < BATCH_ROWS * BATCH_COUNT, "取消后不应继续消费完剩余数据");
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
        return edge;
    }

    /**
     * 大量批数据源：200 批 × 10 行
     */
    private static final class CancelSourceNode implements NodeHandler {
        private static final String TYPE = "builtin:testCancelSource";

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
                public java.util.Iterator<Batch> batches() {
                    return new java.util.Iterator<>() {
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
     * 慢消费节点：首批到达即通知，每批休眠 2ms
     */
    private static final class SlowSinkNode implements NodeHandler {
        private static final String TYPE = "builtin:testSlowSink";
        private final CountDownLatch firstBatch = new CountDownLatch(1);
        private final AtomicInteger consumed = new AtomicInteger();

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
                consumed.incrementAndGet();
                firstBatch.countDown();
                try {
                    Thread.sleep(2);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            return new DataSet[0];
        }
    }
}

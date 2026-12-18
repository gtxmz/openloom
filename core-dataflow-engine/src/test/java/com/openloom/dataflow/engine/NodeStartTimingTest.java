package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.spi.DfNodeRunStatusEnum;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 开始执行时机测试：真正开始处理数据才回调开始执行——源节点在读取自身数据前触发，
 * 有入边的节点在首次取到数据批时触发（仅完成列结构握手不算），直接跳过的节点不回调。
 *
 * @since 0.0.1
 */
class NodeStartTimingTest {

    private static final List<ColumnSchema> COLUMNS = List.of(ColumnSchema.of("id"));

    @Test
    void startsOnlyAfterInputsReady() {
        var def = new DfDefinition();
        def.getNodes().add(node("src", SlowSourceNode.TYPE));
        def.getNodes().add(node("sink", NoopSinkNode.TYPE));
        def.getEdges().add(edge("e1", "src", "sink"));

        var engine = new DataFlowEngine();
        var source = new SlowSourceNode();
        DataFlowTestSupport.inject(engine, "registry", DataFlowTestSupport.registry(
                source, new NoopSinkNode()));
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", new SchemaRuleValidator());
        var listener = new RecordingListener(source.handled);

        var outcome = assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> engine.run(def, context(), listener));

        assertEquals(DfRunStatusEnum.SUCCESS, outcome.getStatus());
        assertEquals(List.of("src", "sink"), listener.started, "开始执行顺序应与数据流一致");
        assertTrue(listener.sinkStartedAfterSourceProduced, "下游开始执行应在源节点产出之后");
    }

    @Test
    void startsOnlyWhenFirstBatchArrives() {
        var def = new DfDefinition();
        def.getNodes().add(node("src", LazyStreamSourceNode.TYPE));
        def.getNodes().add(node("sink", NoopSinkNode.TYPE));
        def.getEdges().add(edge("e1", "src", "sink"));

        var engine = new DataFlowEngine();
        var source = new LazyStreamSourceNode();
        DataFlowTestSupport.inject(engine, "registry", DataFlowTestSupport.registry(
                source, new NoopSinkNode()));
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", new SchemaRuleValidator());
        var listener = new RecordingListener(source.firstBatchProduced);

        var outcome = assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> engine.run(def, context(), listener));

        assertEquals(DfRunStatusEnum.SUCCESS, outcome.getStatus());
        assertTrue(listener.sinkStartedAfterSourceProduced,
                "列结构握手先于数据到达时，下游应在真正取到首批数据后才记录开始执行");
    }

    @Test
    void memoryNodeStartsOnlyAfterUpstreamCompletes() {
        var def = new DfDefinition();
        def.getNodes().add(node("src", MultiBatchSourceNode.TYPE));
        def.getNodes().add(node("mem", MemoryPassNode.TYPE));
        def.getNodes().add(node("sink", NoopSinkNode.TYPE));
        def.getEdges().add(edge("e1", "src", "mem"));
        def.getEdges().add(edge("e2", "mem", "sink"));

        var engine = new DataFlowEngine();
        DataFlowTestSupport.inject(engine, "registry", DataFlowTestSupport.registry(
                new MultiBatchSourceNode(), new MemoryPassNode(), new NoopSinkNode()));
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", new SchemaRuleValidator());
        var listener = new OrderRecordingListener();

        var outcome = assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> engine.run(def, context(), listener));

        assertEquals(DfRunStatusEnum.SUCCESS, outcome.getStatus());
        assertEquals(List.of("src:start", "src:SUCCESS", "mem:start", "mem:SUCCESS", "sink:start", "sink:SUCCESS"),
                listener.events, "内存型节点应在数据到齐后开始，且各节点成功日志先于下游开始");
    }

    @Test
    void downstreamStartsOnlyAfterUpstreamSuccess() {
        var def = new DfDefinition();
        def.getNodes().add(node("src", SlowSourceNode.TYPE));
        def.getNodes().add(node("sink", NoopSinkNode.TYPE));
        def.getEdges().add(edge("e1", "src", "sink"));

        var engine = new DataFlowEngine();
        DataFlowTestSupport.inject(engine, "registry", DataFlowTestSupport.registry(
                new SlowSourceNode(), new NoopSinkNode()));
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", new SchemaRuleValidator());
        var listener = new OrderRecordingListener();

        var outcome = assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> engine.run(def, context(), listener));

        assertEquals(DfRunStatusEnum.SUCCESS, outcome.getStatus());
        assertEquals(List.of("src:start", "src:SUCCESS", "sink:start", "sink:SUCCESS"),
                listener.events, "下游在首次取到数据后也必须等上游成功日志先入队才开始");
    }

    @Test
    void skippedNodeNeverStarts() {
        var def = new DfDefinition();
        def.getNodes().add(node("src", FailingSourceNode.TYPE));
        def.getNodes().add(node("sink", NoopSinkNode.TYPE));
        def.getEdges().add(edge("e1", "src", "sink"));

        var engine = new DataFlowEngine();
        DataFlowTestSupport.inject(engine, "registry", DataFlowTestSupport.registry(
                new FailingSourceNode(), new NoopSinkNode()));
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", new SchemaRuleValidator());
        var listener = new RecordingListener(null);

        var outcome = assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> engine.run(def, context(), listener));

        assertEquals(DfRunStatusEnum.FAILED, outcome.getStatus());
        assertFalse(listener.started.contains("sink"), "被跳过的节点不应记录开始执行");
        var sinkState = outcome.getNodeStates().stream()
                .filter(state -> state.nodeId().equals("sink"))
                .findFirst()
                .orElseThrow();
        assertEquals(DfNodeRunStatusEnum.SKIPPED, sinkState.status());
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
     * 慢源节点：handle 内先停留再产出，旧行为下下游会在等待期就记录开始执行
     */
    private static final class SlowSourceNode implements NodeHandler {
        private static final String TYPE = "builtin:testSlowSource";
        private final AtomicBoolean handled = new AtomicBoolean();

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
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            handled.set(true);
            return new DataSet[]{DataSet.of(COLUMNS, List.of(new Row(new Object[]{1})))};
        }
    }

    /**
     * 必然失败的源节点
     */
    private static final class FailingSourceNode implements NodeHandler {
        private static final String TYPE = "builtin:testFailingSource";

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
            throw new BusinessException("测试失败");
        }
    }

    /**
     * 流式惰性源节点：handle 立即返回（列结构立即发布），首批数据延迟产出（模拟 JDBC 游标）
     */
    private static final class LazyStreamSourceNode implements NodeHandler {
        private static final String TYPE = "builtin:testLazyStreamSource";
        private final AtomicBoolean firstBatchProduced = new AtomicBoolean();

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
                        private boolean delivered;

                        @Override
                        public boolean hasNext() {
                            return !delivered;
                        }

                        @Override
                        public Batch next() {
                            try {
                                Thread.sleep(150);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                            delivered = true;
                            firstBatchProduced.set(true);
                            return new Batch(0, List.of(new Row(new Object[]{1})));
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
     * 多批流式源节点：3 批 × 2 行
     */
    private static final class MultiBatchSourceNode implements NodeHandler {
        private static final String TYPE = "builtin:testMultiBatchSource";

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
                            return batchNo < 3;
                        }

                        @Override
                        public Batch next() {
                            List<Row> rows = List.of(new Row(new Object[]{batchNo * 2}),
                                    new Row(new Object[]{batchNo * 2 + 1}));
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
     * 内存型透传节点：NodeRunner 会物化全部输入为单批，开始回调应在数据到齐后触发
     */
    private static final class MemoryPassNode implements NodeHandler {
        private static final String TYPE = "builtin:testMemoryPass";

        @Override
        public String type() {
            return TYPE;
        }

        @Override
        public String group() {
            return "flow";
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
     * 读空输入的汇聚节点
     */
    private static final class NoopSinkNode implements NodeHandler {
        private static final String TYPE = "builtin:testNoopSink";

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
                iterator.next();
            }
            return new DataSet[0];
        }
    }

    /**
     * 记录开始/终态事件序列：核查"上游成功 → 下游开始"的先后
     */
    private static final class OrderRecordingListener implements DataFlowRunListener {
        private final List<String> events = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void onNodeStart(String nodeId, String nodeName, String nodeType, int seq) {
            events.add(nodeId + ":start");
        }

        @Override
        public void onNodeState(NodeRunState state) {
            events.add(state.nodeId() + ":" + state.status().name());
        }
    }

    /**
     * 记录开始执行回调：核查下游开始执行时源节点是否已真正产出数据
     */
    private static final class RecordingListener implements DataFlowRunListener {
        private final AtomicBoolean sourceProduced;
        private final List<String> started = Collections.synchronizedList(new ArrayList<>());
        private volatile boolean sinkStartedAfterSourceProduced;

        private RecordingListener(AtomicBoolean sourceProduced) {
            this.sourceProduced = sourceProduced;
        }

        @Override
        public void onNodeStart(String nodeId, String nodeName, String nodeType, int seq) {
            started.add(nodeId);
            if ("sink".equals(nodeId) && sourceProduced != null) {
                sinkStartedAfterSourceProduced = sourceProduced.get();
            }
        }
    }
}

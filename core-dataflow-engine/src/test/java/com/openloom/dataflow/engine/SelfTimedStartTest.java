package com.openloom.dataflow.engine;

import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.builtin.DelayNode;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 自耗时节点开始时机测试：声明 {@link NodeHandler#startsBeforeHandle()} 的节点
 * （消息通知、延时等待）在进入 handle 前记录开始执行，开始日志先于自身业务日志、
 * 耗时覆盖自身工作；未声明的透传节点仍按首次取批开始。
 *
 * @since 0.0.1
 */
class SelfTimedStartTest {

    private static final List<ColumnSchema> COLUMNS = List.of(ColumnSchema.of("id"));

    private EventListener listener;

    @Test
    void selfTimedNodeStartsBeforeBusinessLog() {
        var def = new DfDefinition();
        def.getNodes().add(node("src", FastSourceNode.TYPE));
        def.getNodes().add(node("self", SelfTimedPassNode.TYPE));
        def.getNodes().add(node("sink", NoopSinkNode.TYPE));
        def.getEdges().add(edge("e1", "src", "self"));
        def.getEdges().add(edge("e2", "self", "sink"));

        var outcome = run(def, new FastSourceNode(), new SelfTimedPassNode(200, true), new NoopSinkNode());

        assertEquals(DfRunStatusEnum.SUCCESS, outcome.getStatus());
        assertEquals(List.of("src:start", "src:SUCCESS", "self:start", "self:log", "self:SUCCESS", "sink:start",
                "sink:SUCCESS"), lastListener().events, "自耗时节点开始日志应先于自身业务日志");
    }

    @Test
    void selfTimedNodeCountsOwnWork() {
        var def = new DfDefinition();
        def.getNodes().add(node("src", FastSourceNode.TYPE));
        def.getNodes().add(node("self", SelfTimedPassNode.TYPE));
        def.getNodes().add(node("sink", NoopSinkNode.TYPE));
        def.getEdges().add(edge("e1", "src", "self"));
        def.getEdges().add(edge("e2", "self", "sink"));

        var outcome = run(def, new FastSourceNode(), new SelfTimedPassNode(200, true), new NoopSinkNode());

        assertEquals(DfRunStatusEnum.SUCCESS, outcome.getStatus());
        var selfState = stateOf(outcome, "self");
        assertNotNull(selfState.startedAt());
        assertTrue(selfState.durationMs() >= 200, "耗时须覆盖 handle 内的自身工作，实际 " + selfState.durationMs());
        assertTrue(!selfState.startedAt().isAfter(selfState.endedAt()), "开始时间不得晚于结束时间");
    }

    @Test
    void plainPassNodeStillStartsOnFirstBatch() {
        var def = new DfDefinition();
        def.getNodes().add(node("src", FastSourceNode.TYPE));
        def.getNodes().add(node("self", SelfTimedPassNode.TYPE));
        def.getNodes().add(node("sink", NoopSinkNode.TYPE));
        def.getEdges().add(edge("e1", "src", "self"));
        def.getEdges().add(edge("e2", "self", "sink"));

        var outcome = run(def, new FastSourceNode(), new SelfTimedPassNode(100, false), new NoopSinkNode());

        assertEquals(DfRunStatusEnum.SUCCESS, outcome.getStatus());
        var events = lastListener().events;
        assertTrue(events.indexOf("self:log") < events.indexOf("self:start"),
                "未声明的透传节点仍应在首次取批时才记录开始，实际序列 " + events);
    }

    @Test
    void delayNodeCountsWaitingTime() {
        var def = new DfDefinition();
        def.getNodes().add(node("src", FastSourceNode.TYPE));
        var delay = node("delay", "builtin:delay");
        delay.setProperties(Map.of("durationMs", 220));
        def.getNodes().add(delay);
        def.getNodes().add(node("sink", NoopSinkNode.TYPE));
        def.getEdges().add(edge("e1", "src", "delay"));
        def.getEdges().add(edge("e2", "delay", "sink"));

        var outcome = run(def, new FastSourceNode(), new DelayNode(), new NoopSinkNode());

        assertEquals(DfRunStatusEnum.SUCCESS, outcome.getStatus());
        var delayState = stateOf(outcome, "delay");
        assertTrue(delayState.durationMs() >= 200, "延时等待耗时须计入节点耗时，实际 " + delayState.durationMs());
        var events = lastListener().events;
        assertTrue(events.indexOf("delay:start") < events.indexOf("delay:SUCCESS"), "开始日志应先于成功日志");
    }

    @Test
    void gatedStartKeepsUpstreamSuccessFirst() {
        var def = new DfDefinition();
        def.getNodes().add(node("src", MultiBatchSlowSourceNode.TYPE));
        def.getNodes().add(node("self", SelfTimedPassNode.TYPE));
        def.getNodes().add(node("sink", NoopSinkNode.TYPE));
        def.getEdges().add(edge("e1", "src", "self"));
        def.getEdges().add(edge("e2", "self", "sink"));

        var outcome = run(def, new MultiBatchSlowSourceNode(), new SelfTimedPassNode(5, true), new NoopSinkNode());

        assertEquals(DfRunStatusEnum.SUCCESS, outcome.getStatus());
        var events = lastListener().events;
        assertTrue(events.indexOf("src:SUCCESS") < events.indexOf("self:start"),
                "上游仍推流时，自耗时节点的开始日志仍须等上游成功之后，实际序列 " + events);
    }

    private RunOutcome run(DfDefinition def, NodeHandler... handlers) {
        var engine = new DataFlowEngine();
        DataFlowTestSupport.inject(engine, "registry", DataFlowTestSupport.registry(handlers));
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", new SchemaRuleValidator());
        var recording = new EventListener();
        listener = recording;
        return assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> engine.run(def, context(), recording));
    }

    private EventListener lastListener() {
        return listener;
    }

    private static NodeRunState stateOf(RunOutcome outcome, String nodeId) {
        return outcome.getNodeStates().stream()
                .filter(state -> state.nodeId().equals(nodeId))
                .findFirst()
                .orElseThrow();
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
     * 单批即时源节点
     */
    private static final class FastSourceNode implements NodeHandler {
        private static final String TYPE = "builtin:testFastSource";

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
            return new DataSet[]{DataSet.of(COLUMNS, List.of(new Row(new Object[]{1})))};
        }
    }

    /**
     * 多批慢速源节点：3 批，每批间隔 100ms，模拟上游持续推流
     */
    private static final class MultiBatchSlowSourceNode implements NodeHandler {
        private static final String TYPE = "builtin:testMultiBatchSlowSource";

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
                            try {
                                Thread.sleep(100);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                            return new Batch(batchNo++, List.of(new Row(new Object[]{batchNo})));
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
     * 自耗时透传节点：不读输入，先完成自身工作（睡眠 + 业务日志）再原样透传；
     * declare=true 时声明「进入 handle 前开始」
     */
    private static final class SelfTimedPassNode implements NodeHandler {
        private static final String TYPE = "builtin:testSelfTimedPass";
        private final long workMillis;
        private final boolean declare;

        private SelfTimedPassNode(long workMillis, boolean declare) {
            this.workMillis = workMillis;
            this.declare = declare;
        }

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
        public boolean startsBeforeHandle() {
            return declare;
        }

        @Override
        public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
            try {
                Thread.sleep(workMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            ctx.log("通知已发送");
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
     * 记录开始/终态/业务日志事件序列
     */
    private static final class EventListener implements DataFlowRunListener {
        private final List<String> events = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void onNodeStart(String nodeId, String nodeName, String nodeType, int seq) {
            events.add(nodeId + ":start");
        }

        @Override
        public void onNodeState(NodeRunState state) {
            events.add(state.nodeId() + ":" + state.status().name());
        }

        @Override
        public void onLog(String nodeId, String nodeName, String message) {
            events.add(nodeId + ":log");
        }
    }
}

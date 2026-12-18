package com.openloom.dataflow.engine;

import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.builtin.BranchNode;
import com.openloom.dataflow.engine.node.builtin.ConditionBranchNode;
import com.openloom.dataflow.engine.node.builtin.VirtualNode;
import com.openloom.dataflow.spi.DfNodeRunStatusEnum;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 锚点复用引擎测试：同锚点多边广播、条件分支整体选一路、未命中边跳过传播、虚拟节点多入边汇聚。
 *
 * @since 0.0.1
 */
class DataFlowEdgeReuseTest {

    private static final List<ColumnSchema> COLUMNS = List.of(ColumnSchema.of("id"));

    private static final List<Row> ROWS = List.of(
            new Row(new Object[]{1}), new Row(new Object[]{2}), new Row(new Object[]{3}));

    private final SinkNode sink = new SinkNode();

    private final DataFlowEngine engine = new DataFlowEngine();

    @BeforeEach
    void setUp() {
        sink.reset();
        DataFlowTestSupport.inject(engine, "registry", DataFlowTestSupport.registry(
                new SourceNode(), sink, new BranchNode(), new ConditionBranchNode(), new VirtualNode()));
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", new SchemaRuleValidator());
    }

    @Test
    void branchFansOutSameRowsToEveryEdge() {
        var def = definition(node("src", "builtin:testSource"), node("br", "builtin:branch"),
                node("a", "builtin:testSink"), node("b", "builtin:testSink"));
        def.getEdges().addAll(List.of(edge("e1", "src", "br"), edge("e2", "br", "a"), edge("e3", "br", "b")));

        var outcome = run(def, Map.of());

        assertEquals(DfRunStatusEnum.SUCCESS, outcome.getStatus());
        assertEquals(3, sink.rowsOf("a"));
        assertEquals(3, sink.rowsOf("b"));
        assertTrue(sink.executed("a"));
        assertTrue(sink.executed("b"));
    }

    @Test
    void conditionBranchExecutesOnlyHitEdge() {
        var def = definition(node("src", "builtin:testSource"), node("cond", ConditionBranchNode.TYPE),
                node("a", "builtin:testSink"), node("b", "builtin:testSink"), node("c", "builtin:testSink"));
        var high = edge("e1", "cond", "a");
        high.setProperties(Map.of("condition", "level > 10"));
        var mid = edge("e2", "cond", "b");
        mid.setProperties(Map.of("condition", "level > 3"));
        var fallback = edge("e3", "cond", "c");
        fallback.setProperties(Map.of("default", true));
        def.getEdges().addAll(List.of(edge("e0", "src", "cond"), high, mid, fallback));

        var outcome = run(def, Map.of("level", 5));

        assertEquals(DfRunStatusEnum.SUCCESS, outcome.getStatus());
        assertEquals(3, sink.rowsOf("b"));
        assertFalse(sink.executed("a"));
        assertFalse(sink.executed("c"));
        assertSkipped(outcome, "a");
        assertSkipped(outcome, "c");
    }

    @Test
    void conditionBranchFallsBackToDefaultWhenNoConditionHit() {
        var def = definition(node("src", "builtin:testSource"), node("cond", ConditionBranchNode.TYPE),
                node("a", "builtin:testSink"), node("c", "builtin:testSink"));
        var miss = edge("e1", "cond", "a");
        miss.setProperties(Map.of("condition", "level > 100"));
        var fallback = edge("e2", "cond", "c");
        fallback.setProperties(Map.of("default", true));
        def.getEdges().addAll(List.of(edge("e0", "src", "cond"), miss, fallback));

        var outcome = run(def, Map.of("level", 1));

        assertEquals(3, sink.rowsOf("c"));
        assertSkipped(outcome, "a");
    }

    @Test
    void skippedEdgePropagatesDownstreamChain() {
        var def = definition(node("src", "builtin:testSource"), node("cond", ConditionBranchNode.TYPE),
                node("relay1", "builtin:branch"), node("relay2", "builtin:branch"), node("z", "builtin:testSink"),
                node("fallback", "builtin:testSink"));
        var miss = edge("e1", "cond", "relay1");
        miss.setProperties(Map.of("condition", "level > 100"));
        var fallback = edge("e2", "cond", "fallback");
        fallback.setProperties(Map.of("default", true));
        def.getEdges().addAll(List.of(edge("e0", "src", "cond"), miss,
                edge("e3", "relay1", "relay2"), edge("e4", "relay2", "z"), fallback));

        var outcome = run(def, Map.of("level", 1));

        assertEquals(3, sink.rowsOf("fallback"));
        assertFalse(sink.executed("z"));
        assertSkipped(outcome, "relay1");
        assertSkipped(outcome, "relay2");
        assertSkipped(outcome, "z");
    }

    @Test
    void virtualNodeUnionsMultipleInputs() {
        var def = definition(node("s1", "builtin:testSource"), node("s2", "builtin:testSource"),
                node("v", "builtin:virtual"), node("out", "builtin:testSink"));
        def.getEdges().addAll(List.of(edge("e1", "s1", "v"), edge("e2", "s2", "v"), edge("e3", "v", "out")));

        var outcome = run(def, Map.of());

        assertEquals(DfRunStatusEnum.SUCCESS, outcome.getStatus());
        assertEquals(6, sink.rowsOf("out"));
    }

    private RunOutcome run(DfDefinition def, Map<String, Object> vars) {
        var flow = new DataFlowContext(TriggerContext.manual(1L, "测试", 1L, "127.0.0.1", vars),
                null, Set.of(""), null, MaterializeBudget.DEFAULT, null);
        return engine.run(def, flow);
    }

    private static void assertSkipped(RunOutcome outcome, String nodeId) {
        NodeRunState state = outcome.getNodeStates().stream()
                .filter(item -> nodeId.equals(item.nodeId()))
                .findFirst()
                .orElse(null);
        assertNotNull(state, "节点未出现在执行结果中: " + nodeId);
        assertEquals(DfNodeRunStatusEnum.SKIPPED, state.status(), "节点应被跳过: " + nodeId);
    }

    private static DfDefinition definition(DfNodeSpec... nodes) {
        var def = new DfDefinition();
        def.getNodes().addAll(List.of(nodes));
        return def;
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
     * 固定三行数据源
     */
    private static final class SourceNode implements NodeHandler {

        @Override
        public String type() {
            return "builtin:testSource";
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
            return new DataSet[]{DataSet.of(COLUMNS, ROWS)};
        }
    }

    /**
     * 汇聚节点：按节点ID记录读取行数与是否执行
     */
    private static final class SinkNode implements NodeHandler {

        private final Map<String, Long> rows = new ConcurrentHashMap<>();

        private final Set<String> executed = ConcurrentHashMap.newKeySet();

        void reset() {
            rows.clear();
            executed.clear();
        }

        boolean executed(String nodeId) {
            return executed.contains(nodeId);
        }

        long rowsOf(String nodeId) {
            return rows.getOrDefault(nodeId, -1L);
        }

        @Override
        public String type() {
            return "builtin:testSink";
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
            executed.add(ctx.nodeId());
            long count = 0;
            Iterator<Row> iterator = BatchIterators.toRows(inputs.getFirst());
            while (iterator.hasNext()) {
                iterator.next();
                count++;
            }
            rows.put(ctx.nodeId(), count);
            return new DataSet[0];
        }
    }
}

package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.spi.DfNodeRunStatusEnum;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 失败三态测试：SKIP 向下游发布空流继续、SKIP_BRANCH 下游整支跳过、ABORT 整体中止（下游跳过）。
 *
 * @since 0.0.1
 */
class PushSkipPolicyTest {

    private static final List<ColumnSchema> COLUMNS = List.of(ColumnSchema.of("id"));

    @Test
    void skipPublishesEmptyStream() {
        var outcome = run("SKIP");
        assertEquals(DfRunStatusEnum.FAILED, outcome.getStatus());
        assertEquals(DfNodeRunStatusEnum.FAILED, stateOf(outcome, "boom").status());
        var sink = stateOf(outcome, "sink");
        assertEquals(DfNodeRunStatusEnum.SUCCESS, sink.status(), "SKIP 策略下下游应继续执行");
        assertEquals(0L, sink.rowsIn());
    }

    @Test
    void skipBranchSkipsDownstream() {
        var outcome = run("SKIP_BRANCH");
        assertEquals(DfRunStatusEnum.FAILED, outcome.getStatus());
        assertEquals(DfNodeRunStatusEnum.SKIPPED, stateOf(outcome, "sink").status(),
                "SKIP_BRANCH 策略下下游应整支跳过");
    }

    @Test
    void abortSkipsDownstream() {
        var outcome = run("ABORT");
        assertEquals(DfRunStatusEnum.FAILED, outcome.getStatus());
        assertEquals(DfNodeRunStatusEnum.SKIPPED, stateOf(outcome, "sink").status(),
                "ABORT 策略下下游应因上游中止而跳过");
    }

    private static RunOutcome run(String failurePolicy) {
        var def = new DfDefinition();
        def.setFailurePolicy(failurePolicy);
        def.getNodes().add(node("src", FixedSourceNode.TYPE));
        def.getNodes().add(node("boom", BoomNode.TYPE));
        def.getNodes().add(node("sink", CountingSinkNode.TYPE));
        def.getEdges().addAll(List.of(edge("e1", "src", "boom"), edge("e2", "boom", "sink")));

        var engine = new DataFlowEngine();
        DataFlowTestSupport.inject(engine, "registry", DataFlowTestSupport.registry(
                new FixedSourceNode(), new BoomNode(), new CountingSinkNode()));
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", new SchemaRuleValidator());
        return engine.run(def, context());
    }

    private static NodeRunState stateOf(RunOutcome outcome, String nodeId) {
        return outcome.getNodeStates().stream()
                .filter(state -> nodeId.equals(state.nodeId()))
                .findFirst().orElseThrow();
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
     * 单行数据源
     */
    private static final class FixedSourceNode implements NodeHandler {
        private static final String TYPE = "builtin:testFixedSource";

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
     * 必失败节点
     */
    private static final class BoomNode implements NodeHandler {
        private static final String TYPE = "builtin:testBoom";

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
        public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
            throw new BusinessException("模拟节点失败");
        }
    }

    /**
     * 计数汇聚节点
     */
    private static final class CountingSinkNode implements NodeHandler {
        private static final String TYPE = "builtin:testPolicySink";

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
            }
            return new DataSet[0];
        }
    }
}

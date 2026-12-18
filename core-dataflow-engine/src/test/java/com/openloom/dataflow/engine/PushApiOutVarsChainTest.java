package com.openloom.dataflow.engine;

import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.builtin.DfApiOutNode;
import com.openloom.dataflow.engine.node.builtin.FilterNode;
import com.openloom.dataflow.spi.DfNodeRunStatusEnum;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * VARS 输出模式端到端测试：接口输出不返回数据行，但推模型下仍会消费上游，
 * 使链路中的过滤节点真实执行、运行记录行数不再恒为 0。
 *
 * @since 0.0.1
 */
class PushApiOutVarsChainTest {

    private static final int SOURCE_ROWS = 5;
    private static final List<ColumnSchema> COLUMNS = List.of(ColumnSchema.of("id"));

    @Test
    void varsModeDrivesWholeChain() {
        var def = new DfDefinition();
        def.getNodes().add(node("src", RowsSourceNode.TYPE, Map.of()));
        def.getNodes().add(node("filter", "builtin:filter", Map.of("expression", "id > 2")));
        def.getNodes().add(node("out", DfApiOutNode.TYPE,
                Map.of("mode", "VARS", "vars", "[\"triggerType\"]")));
        def.getEdges().addAll(List.of(edge("e1", "src", "filter"), edge("e2", "filter", "out")));

        var engine = new DataFlowEngine();
        DataFlowTestSupport.inject(engine, "registry", DataFlowTestSupport.registry(
                new RowsSourceNode(), new FilterNode(), new DfApiOutNode()));
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", new SchemaRuleValidator());
        var ctx = context();

        var outcome = engine.run(def, ctx);

        assertEquals(DfRunStatusEnum.SUCCESS, outcome.getStatus());
        assertEquals(SOURCE_ROWS, outcome.getRowsRead(), "读节点行数应为实际读取行数");
        assertEquals(DfNodeRunStatusEnum.SUCCESS, stateOf(outcome, "filter").status(), "过滤节点必须执行");
        assertEquals(SOURCE_ROWS, stateOf(outcome, "filter").rowsIn());
        var result = ctx.apiOutResult("out");
        assertNotNull(result, "接口输出节点应记录收集结果");
        assertEquals(3L, result.rowsIn(), "过滤后应保留 id>2 的 3 行");
        assertTrue(result.rows().isEmpty(), "VARS 模式不收集返回行");
        assertEquals(DfNodeRunStatusEnum.SUCCESS, stateOf(outcome, "out").status());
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

    private static DfNodeSpec node(String id, String type, Map<String, Object> properties) {
        var node = new DfNodeSpec();
        node.setId(id);
        node.setType(type);
        if (!properties.isEmpty()) {
            node.setProperties(new java.util.LinkedHashMap<>(properties));
        }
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
     * 五行数据源
     */
    private static final class RowsSourceNode implements NodeHandler {
        private static final String TYPE = "builtin:testRows";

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
            List<Row> rows = new ArrayList<>(SOURCE_ROWS);
            for (int i = 1; i <= SOURCE_ROWS; i++) {
                rows.add(new Row(new Object[]{i}));
            }
            return new DataSet[]{DataSet.of(COLUMNS, rows)};
        }
    }
}

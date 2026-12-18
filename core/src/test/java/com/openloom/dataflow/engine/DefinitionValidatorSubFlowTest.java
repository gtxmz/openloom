package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.NodeScene;
import com.openloom.dataflow.engine.node.builtin.LoopContainerNode;
import com.openloom.dataflow.engine.node.builtin.LoopItemNode;
import com.openloom.core.dataflow.engine.node.builtin.ScriptNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 保存期子流程校验：校验口径与运行期「循环项」自动供线保持一致。
 * <p>子图内无入边的单入节点应放行（运行时由循环项供给当前行）；多入节点仍应报错；顶图不享受该放行。</p>
 *
 * @since 0.0.1
 */
class DefinitionValidatorSubFlowTest {

    private static final String TYPE_SOURCE = "test:source";
    private static final String TYPE_SINGLE_IN = "test:singleIn";
    private static final String TYPE_DUAL_IN = "test:dualIn";

    private DefinitionValidator validator;

    @BeforeEach
    void setUp() {
        var registry = DataFlowTestSupport.registry(new SourceNode(), new SingleInNode(), new DualInNode(),
                new LoopContainerNode(), new LoopItemNode(), new ScriptNode());
        var engine = new DataFlowEngine();
        DataFlowTestSupport.inject(engine, "registry", registry);
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", new SchemaRuleValidator());
        validator = new DefinitionValidator();
        DataFlowTestSupport.inject(validator, "engine", engine);
        DataFlowTestSupport.inject(validator, "registry", registry);
    }

    @Test
    void subFlowSingleInputNodeWithoutEdgeAccepted() {
        var def = loopGraph(subFlow(node("s1", TYPE_SINGLE_IN)));

        assertDoesNotThrow(() -> validator.validate(def, NodeScene.TASK));
    }

    @Test
    void subFlowDualInputNodeWithoutEdgeStillRejected() {
        var def = loopGraph(subFlow(node("d1", TYPE_DUAL_IN)));

        var error = assertThrows(BusinessException.class, () -> validator.validate(def, NodeScene.TASK));
        assertTrue(error.getMsg().contains("输入连线数应为 2，实际 1"), error.getMsg());
    }

    @Test
    void topLevelInputNodeWithoutEdgeStillRejected() {
        var def = new DfDefinition();
        def.getNodes().add(node("n1", TYPE_SINGLE_IN));

        var error = assertThrows(BusinessException.class, () -> validator.validate(def, NodeScene.TASK));
        assertTrue(error.getMsg().contains("输入连线数应为 1，实际 0"), error.getMsg());
    }

    @Test
    void subFlowScriptMustReturnCurrentRow() {
        var script = node("sc", "builtin:script");
        script.getProperties().put("code", "return item;");

        assertDoesNotThrow(() -> validator.validate(loopGraph(subFlow(script)), NodeScene.TASK));
    }

    @Test
    void subFlowScriptWithoutReturnRejected() {
        var script = node("sc", "builtin:script");
        script.getProperties().put("code", "vars.put(\"x\", 1);");

        var error = assertThrows(BusinessException.class,
                () -> validator.validate(loopGraph(subFlow(script)), NodeScene.TASK));
        assertTrue(error.getMsg().contains("脚本语法错误"), error.getMsg());
    }

    @Test
    void topLevelScriptWithoutReturnRejected() {
        var script = node("sc", "builtin:script");
        script.getProperties().put("code", "vars.put(\"x\", 1);");
        var def = new DfDefinition();
        def.getNodes().addAll(List.of(node("src", TYPE_SOURCE), script));
        def.getEdges().add(edge("e1", "src", "sc"));

        var error = assertThrows(BusinessException.class, () -> validator.validate(def, NodeScene.TASK));
        assertTrue(error.getMsg().contains("脚本语法错误"), error.getMsg());
    }

    private static DfDefinition subFlow(DfNodeSpec... nodes) {
        var def = new DfDefinition();
        def.getNodes().addAll(List.of(nodes));
        return def;
    }

    /**
     * 构造顶层图：数据源 → 循环容器（内部流程为 inner）
     *
     * @param inner 内部流程
     * @return 顶层定义
     */
    private static DfDefinition loopGraph(DfDefinition inner) {
        var def = new DfDefinition();
        var loop = node("loop", LoopContainerNode.TYPE);
        loop.getProperties().put("loopMode", "ITERATE");
        loop.getProperties().put("maxIterations", 1);
        loop.getProperties().put("subFlow", inner);
        def.getNodes().addAll(List.of(node("src", TYPE_SOURCE), loop));
        def.getEdges().add(edge("e1", "src", "loop"));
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
     * 无输入源节点
     */
    private static final class SourceNode implements NodeHandler {

        @Override
        public String type() {
            return TYPE_SOURCE;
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
            return new DataSet[]{DataSet.empty(List.of())};
        }
    }

    /**
     * 单入汇聚节点
     */
    private static final class SingleInNode implements NodeHandler {

        @Override
        public String type() {
            return TYPE_SINGLE_IN;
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
            return new DataSet[0];
        }
    }

    /**
     * 双入汇聚节点（模拟关联节点，循环项只能补 1 条入线）
     */
    private static final class DualInNode implements NodeHandler {

        @Override
        public String type() {
            return TYPE_DUAL_IN;
        }

        @Override
        public int inputArity() {
            return 2;
        }

        @Override
        public int outputArity() {
            return 0;
        }

        @Override
        public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
            return new DataSet[0];
        }
    }
}

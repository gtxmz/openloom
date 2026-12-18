package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.NodeScene;
import com.openloom.dataflow.engine.node.builtin.ConditionBranchNode;
import com.openloom.dataflow.engine.node.builtin.DfApiOutNode;
import com.openloom.dataflow.engine.node.builtin.LoopContainerNode;
import com.openloom.dataflow.engine.node.builtin.LoopItemNode;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 数据处理流定义校验测试：宿主场景规则、条件分支连线约束、内部流程递归校验与嵌套深度。
 */
class DefinitionValidatorTest {

    private final DefinitionValidator validator = new DefinitionValidator();

    @Test
    void apiWithoutOutputNodeRejected() {
        var def = definition(node("read", "builtin:dbRead"));
        var e = assertThrows(BusinessException.class, () -> validator.validateScene(def, NodeScene.API));
        assertTrue(e.getMsg().contains("缺少"));
    }

    @Test
    void apiWithMultipleOutputNodesRejected() {
        var def = definition(node("out1", DfApiOutNode.TYPE), node("out2", DfApiOutNode.TYPE));
        var e = assertThrows(BusinessException.class, () -> validator.validateScene(def, NodeScene.API));
        assertTrue(e.getMsg().contains("多个"));
    }

    @Test
    void apiOutputNodeWithDownstreamRejected() {
        var def = definition(node("out", DfApiOutNode.TYPE), node("next", "builtin:log"));
        def.getEdges().add(edge("out", "next"));
        var e = assertThrows(BusinessException.class, () -> validator.validateScene(def, NodeScene.API));
        assertTrue(e.getMsg().contains("末端"));
    }

    @Test
    void apiWithSingleTerminalOutputAccepted() {
        var def = definition(node("read", "builtin:dbRead"), node("out", DfApiOutNode.TYPE));
        def.getEdges().add(edge("read", "out"));
        assertDoesNotThrow(() -> validator.validateScene(def, NodeScene.API));
    }

    @Test
    void taskWithOutputNodeRejected() {
        var def = definition(node("out", DfApiOutNode.TYPE));
        var e = assertThrows(BusinessException.class, () -> validator.validateScene(def, NodeScene.TASK));
        assertTrue(e.getMsg().contains("定时任务"));
    }

    @Test
    void taskWithoutOutputNodeAccepted() {
        var def = definition(node("read", "builtin:dbRead"), node("write", "builtin:dbWrite"));
        def.getEdges().add(edge("read", "write"));
        assertDoesNotThrow(() -> validator.validateScene(def, NodeScene.TASK));
    }

    @Test
    void apiOutNodeLookupIgnoresOtherTypes() {
        var def = definition(node("out", DfApiOutNode.TYPE), node("read", "builtin:dbRead"));
        assertEquals(List.of("out"), validator.apiOutNodeIds(def));
        assertEquals("out", validator.apiOutNodeId(def));
        assertEquals(DfApiOutNode.TYPE, validator.apiOutNode(def).getType());
        assertNull(validator.apiOutNode(definition(node("read", "builtin:dbRead"))));
    }

    @Test
    void conditionBranchWithoutOutEdgeRejected() {
        var def = conditionGraph();
        var e = assertThrows(BusinessException.class, () -> fullValidator().validate(def, NodeScene.TASK));
        assertTrue(e.getMsg().contains("至少需要连接一条出线"));
    }

    @Test
    void conditionBranchWithoutDefaultLineRejected() {
        var def = conditionGraph(
                conditionalEdge("branch", "sink1", "amount > 10"),
                conditionalEdge("branch", "sink2", "amount <= 10"));
        var e = assertThrows(BusinessException.class, () -> fullValidator().validate(def, NodeScene.TASK));
        assertTrue(e.getMsg().contains("当前 0 条"));
    }

    @Test
    void conditionBranchWithTwoDefaultLinesRejected() {
        var def = conditionGraph(defaultEdge("branch", "sink1"), defaultEdge("branch", "sink2"));
        var e = assertThrows(BusinessException.class, () -> fullValidator().validate(def, NodeScene.TASK));
        assertTrue(e.getMsg().contains("当前 2 条"));
    }

    @Test
    void defaultLineWithConditionRejected() {
        var def = conditionGraph(
                conditionalEdge("branch", "sink1", "amount > 10"),
                edge("branch", "sink2", Map.of("default", true, "condition", "amount <= 10")));
        var e = assertThrows(BusinessException.class, () -> fullValidator().validate(def, NodeScene.TASK));
        assertTrue(e.getMsg().contains("默认连线不能再配置条件"));
    }

    @Test
    void conditionalLineWithoutConditionRejected() {
        var def = conditionGraph(defaultEdge("branch", "sink1"), edge("branch", "sink2"));
        var e = assertThrows(BusinessException.class, () -> fullValidator().validate(def, NodeScene.TASK));
        assertTrue(e.getMsg().contains("非默认连线必须配置条件"));
    }

    @Test
    void conditionBranchValidGraphAccepted() {
        var def = conditionGraph(defaultEdge("branch", "sink1"), conditionalEdge("branch", "sink2", "amount > 10"));
        assertDoesNotThrow(() -> fullValidator().validate(def, NodeScene.TASK));
    }

    @Test
    void subFlowDepthWithinLimitAccepted() {
        var leaf = definition(node("leaf", SOURCE_TYPE));
        var level3 = loopGraph(leaf, "c");
        var level2 = loopGraph(level3, "b");
        var level1 = loopGraph(level2, "a");
        assertDoesNotThrow(() -> fullValidator().validate(level1, NodeScene.TASK));
    }

    @Test
    void subFlowDepthBeyondLimitRejected() {
        var leaf = definition(node("leaf", SOURCE_TYPE));
        var level3 = loopGraph(leaf, "c");
        var level2 = loopGraph(level3, "b");
        var level1 = loopGraph(level2, "a");
        var level0 = loopGraph(level1, "d");
        var e = assertThrows(BusinessException.class, () -> fullValidator().validate(level0, NodeScene.TASK));
        assertTrue(e.getMsg().contains("嵌套超过"));
    }

    @Test
    void subFlowWithApiOutNodeRejected() {
        var inner = definition(node("innerSrc", SOURCE_TYPE), node("innerOut", DfApiOutNode.TYPE));
        inner.getEdges().add(edge("innerSrc", "innerOut"));
        var def = loopGraph(inner, "x");
        var e = assertThrows(BusinessException.class, () -> fullValidator().validate(def, NodeScene.TASK));
        assertTrue(e.getMsg().contains("定时任务"));
    }

    private DefinitionValidator fullValidator() {
        var registry = DataFlowTestSupport.registry(new SourceNode(), new SinkNode(),
                new ConditionBranchNode(), new LoopContainerNode(), new LoopItemNode(), new DfApiOutNode());
        var engine = new DataFlowEngine();
        DataFlowTestSupport.inject(engine, "registry", registry);
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", new SchemaRuleValidator());
        var full = new DefinitionValidator();
        DataFlowTestSupport.inject(full, "engine", engine);
        DataFlowTestSupport.inject(full, "registry", registry);
        return full;
    }

    private static DfDefinition conditionGraph(DfEdgeSpec... branchOuts) {
        var def = definition(node("src", SOURCE_TYPE), node("branch", ConditionBranchNode.TYPE));
        def.getEdges().add(edge("src", "branch"));
        for (DfEdgeSpec out : branchOuts) {
            def.getNodes().add(node(out.getTarget(), SINK_TYPE));
            def.getEdges().add(out);
        }
        return def;
    }

    private static DfDefinition loopGraph(DfDefinition inner, String prefix) {
        var properties = new LinkedHashMap<String, Object>();
        properties.put("loopMode", "ITERATE");
        properties.put("maxIterations", 5);
        properties.put("subFlow", inner);
        var def = definition(node(prefix + "Src", SOURCE_TYPE),
                node(prefix + "Loop", LoopContainerNode.TYPE, properties));
        def.getEdges().add(edge(prefix + "Src", prefix + "Loop"));
        return def;
    }

    private static final String SOURCE_TYPE = "test:source";

    private static final String SINK_TYPE = "test:sink";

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

    private static DfNodeSpec node(String id, String type, Map<String, Object> properties) {
        var node = node(id, type);
        node.setProperties(new LinkedHashMap<>(properties));
        return node;
    }

    private static DfEdgeSpec edge(String source, String target) {
        var edge = new DfEdgeSpec();
        edge.setSource(source);
        edge.setTarget(target);
        return edge;
    }

    private static DfEdgeSpec edge(String source, String target, Map<String, Object> properties) {
        var edge = edge(source, target);
        edge.setProperties(new LinkedHashMap<>(properties));
        return edge;
    }

    private static DfEdgeSpec defaultEdge(String source, String target) {
        return edge(source, target, Map.of("default", true));
    }

    private static DfEdgeSpec conditionalEdge(String source, String target, String condition) {
        return edge(source, target, Map.of("condition", condition));
    }

    /**
     * 源节点：0 入 1 出
     */
    private static final class SourceNode implements NodeHandler {

        @Override
        public String type() {
            return SOURCE_TYPE;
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
     * 汇聚节点：1 入 0 出
     */
    private static final class SinkNode implements NodeHandler {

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
            return new DataSet[0];
        }
    }
}

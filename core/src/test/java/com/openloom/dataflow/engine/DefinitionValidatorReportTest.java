package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.NodeScene;
import com.openloom.dataflow.engine.node.PropertyField;
import com.openloom.core.dataflow.engine.node.builtin.ApiWriteNode;
import com.openloom.core.dataflow.engine.node.builtin.DbWriteNode;
import com.openloom.dataflow.engine.node.builtin.LoopContainerNode;
import com.openloom.dataflow.engine.node.builtin.LoopItemNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 收集模式校验测试：问题项携带节点ID、属性名与分类；多个问题一次收集不中断；
 * 内部流程问题归并到最外层容器节点；抛异常入口行为保持不变。
 *
 * @since 0.0.1
 */
class DefinitionValidatorReportTest {

    private static final String TYPE_SOURCE = "test:source";
    private static final String TYPE_SINGLE_IN = "test:singleIn";
    private static final String TYPE_DUAL_IN = "test:dualIn";
    private static final String TYPE_REQUIRED = "test:required";

    private DefinitionValidator validator;

    @BeforeEach
    void setUp() {
        var registry = DataFlowTestSupport.registry(new SourceNode(), new SingleInNode(), new DualInNode(),
                new RequiredNode(), new LoopContainerNode(), new LoopItemNode(), new DbWriteNode(),
                new ApiWriteNode());
        var engine = new DataFlowEngine();
        DataFlowTestSupport.inject(engine, "registry", registry);
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", new SchemaRuleValidator());
        validator = new DefinitionValidator();
        DataFlowTestSupport.inject(validator, "engine", engine);
        DataFlowTestSupport.inject(validator, "registry", registry);
    }

    @Test
    void structureIssueCarriesNodeIdAndCode() {
        var def = new DfDefinition();
        def.getNodes().add(node("n1", TYPE_SINGLE_IN));

        var report = validator.validateReport(def, NodeScene.TASK);

        assertSame(def, report.definition());
        assertEquals(1, report.issues().size());
        var issue = report.issues().getFirst();
        assertEquals(ValidationReport.LEVEL_ERROR, issue.level());
        assertEquals(ValidationReport.CODE_STRUCTURE, issue.code());
        assertEquals("n1", issue.nodeId());
        assertNull(issue.field());
        assertTrue(issue.message().contains("输入连线数应为 1，实际 0"), issue.message());
        assertTrue(report.warnings().isEmpty());
    }

    @Test
    void propertyIssueCarriesNodeIdAndField() {
        var def = new DfDefinition();
        def.getNodes().addAll(List.of(node("src", TYPE_SOURCE), node("r1", TYPE_REQUIRED)));
        def.getEdges().add(edge("e1", "src", "r1"));

        var report = validator.validateReport(def, NodeScene.TASK);

        assertEquals(1, report.issues().size());
        var issue = report.issues().getFirst();
        assertEquals(ValidationReport.CODE_PROPERTY, issue.code());
        assertEquals("r1", issue.nodeId());
        assertEquals("title", issue.field());
        assertTrue(issue.message().contains("缺少必填配置：标题"), issue.message());
    }

    @Test
    void multipleIssuesCollectedWithoutInterruption() {
        var def = new DfDefinition();
        def.getNodes().addAll(List.of(node("n1", TYPE_SINGLE_IN), node("n2", TYPE_SINGLE_IN),
                node("x1", "test:unknown")));
        def.getEdges().add(edge("e1", "x1", "n1"));

        var report = validator.validateReport(def, NodeScene.TASK);

        assertEquals(3, report.issues().size());
        var unknown = report.issues().stream()
                .filter(issue -> "x1".equals(issue.nodeId())).findFirst().orElseThrow();
        assertEquals(ValidationReport.CODE_STRUCTURE, unknown.code());
        assertTrue(unknown.message().contains("未知的数据流节点类型"), unknown.message());
        // 未注册类型的连线不再级联报错
        assertTrue(report.issues().stream().noneMatch(issue -> issue.message().contains("端点不存在")));
        assertTrue(report.issues().stream().anyMatch(issue -> "n1".equals(issue.nodeId())));
        assertTrue(report.issues().stream().anyMatch(issue -> "n2".equals(issue.nodeId())));
    }

    @Test
    void parseFailureReportsParseIssue() {
        var report = validator.validateReport("{ not json", NodeScene.API);

        assertNull(report.definition());
        assertEquals(1, report.issues().size());
        var issue = report.issues().getFirst();
        assertEquals(ValidationReport.CODE_PARSE, issue.code());
        assertNull(issue.nodeId());
        assertNotNull(issue.message());
    }

    @Test
    void subFlowIssueMergedIntoContainerNode() {
        var inner = new DfDefinition();
        inner.getNodes().add(node("d1", TYPE_DUAL_IN));

        var report = validator.validateReport(loopGraph(inner), NodeScene.TASK);

        assertEquals(1, report.issues().size());
        var issue = report.issues().getFirst();
        assertEquals(ValidationReport.CODE_STRUCTURE, issue.code());
        assertEquals("loop", issue.nodeId());
        assertTrue(issue.message().startsWith("内部流程："), issue.message());
        assertTrue(issue.message().contains("d1"), issue.message());
    }

    @Test
    void sceneIssueReportedForApiWithoutOutputNode() {
        var def = new DfDefinition();
        def.getNodes().add(node("src", TYPE_SOURCE));

        var report = validator.validateReport(def, NodeScene.API);

        assertTrue(report.issues().stream()
                .anyMatch(issue -> ValidationReport.CODE_SCENE.equals(issue.code())));
    }

    @Test
    void warningsCoexistWithIssues() {
        var def = new DfDefinition();
        def.getNodes().addAll(List.of(dbWrite("w1", "t_order"), dbWrite("w2", "T_ORDER"),
                node("n1", TYPE_SINGLE_IN)));

        var report = validator.validateReport(def, NodeScene.TASK);

        assertFalse(report.issues().isEmpty());
        assertEquals(1, report.warnings().size());
        assertTrue(report.warnings().getFirst().contains("同一张表"));
    }

    @Test
    void throwingEntryStillThrows() {
        var structure = new DfDefinition();
        structure.getNodes().add(node("n1", TYPE_SINGLE_IN));
        var structureError = assertThrows(BusinessException.class,
                () -> validator.validate(structure, NodeScene.TASK));
        assertTrue(structureError.getMsg().contains("输入连线数应为 1，实际 0"), structureError.getMsg());

        var property = new DfDefinition();
        property.getNodes().addAll(List.of(node("src", TYPE_SOURCE), node("r1", TYPE_REQUIRED)));
        property.getEdges().add(edge("e1", "src", "r1"));
        var propertyError = assertThrows(BusinessException.class,
                () -> validator.validate(property, NodeScene.TASK));
        assertTrue(propertyError.getMsg().contains("缺少必填配置：标题"), propertyError.getMsg());
    }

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

    private static DfNodeSpec dbWrite(String id, String table) {
        var node = new DfNodeSpec();
        node.setId(id);
        node.setType("builtin:dbWrite");
        node.setName(id);
        node.getProperties().put("dsRef", "");
        node.getProperties().put("table", table);
        return node;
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
     * 双入汇聚节点（循环项只能补 1 条入线）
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

    /**
     * 带必填属性的单入汇聚节点（属性缺失由属性规则校验器报告）
     */
    private static final class RequiredNode implements NodeHandler {

        @Override
        public String type() {
            return TYPE_REQUIRED;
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
        public List<PropertyField> propertySchema() {
            return List.of(PropertyField.string("title", "标题"));
        }

        @Override
        public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
            return new DataSet[0];
        }
    }
}

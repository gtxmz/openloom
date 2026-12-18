package com.openloom.dataflow.engine;

import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.NodeScene;
import com.openloom.core.dataflow.engine.node.builtin.DbReadNode;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * 一次编译复用测试：校验并编译产出的执行计划与直接运行同一逻辑等价，
 * 且数据库输入节点的抓取批量按方言分支（MySQL 逐行流式，其余保持配置值）。
 *
 * @since 0.0.1
 */
class CompiledPlanReuseTest {

    private static final String SOURCE_TYPE = "test:reuseSource";
    private static final String SINK_TYPE = "test:reuseSink";

    @Test
    void compiledPlanMatchesValidatePath() {
        var def = graph();
        var plan = engine().compile(def);
        var compiled = validator().validateAndCompile(def, NodeScene.TASK);
        assertEquals(nodeOrder(plan), nodeOrder(compiled.plan()), "两条编译路径的拓扑分层应一致");
        assertEquals(plan.edges().size(), compiled.plan().edges().size());
    }

    @Test
    void runWithCompiledPlanMatchesDefinitionRun() {
        var def = graph();
        var engine = engine();
        var plan = engine.compile(def);
        var direct = assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> engine.run(plan, def, context(), null));
        var compiled = assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> engine.run(engine.compile(def), def, context(), null));
        assertEquals(DfRunStatusEnum.SUCCESS, direct.getStatus());
        assertEquals(direct.getStatus(), compiled.getStatus());
        assertEquals(direct.getRowsRead(), compiled.getRowsRead());
        assertEquals(direct.getRowsWritten(), compiled.getRowsWritten());
        assertEquals(direct.getNodeStates().size(), compiled.getNodeStates().size());
    }

    @Test
    void streamFetchSizeBranchesByDialect() throws Exception {
        var method = DbReadNode.class.getDeclaredMethod("streamFetchSize", DynamicDatabase.class, int.class);
        method.setAccessible(true);
        var node = new DbReadNode();
        assertEquals(Integer.MIN_VALUE, method.invoke(node, DynamicDatabase.MYSQL, 500),
                "MySQL 应改驱动逐行流式");
        assertEquals(500, method.invoke(node, DynamicDatabase.POSTGRESQL, 500), "PostgreSQL 保持配置值");
        assertEquals(500, method.invoke(node, null, 500), "方言未知时保持配置值");
    }

    private static List<String> nodeOrder(DataFlowEngine.Plan plan) {
        return plan.layers().stream().flatMap(List::stream).map(DfNodeSpec::getId).toList();
    }

    private static DfDefinition graph() {
        var def = new DfDefinition();
        def.getNodes().add(node("src", SOURCE_TYPE));
        def.getNodes().add(node("sink", SINK_TYPE));
        var edge = new DfEdgeSpec();
        edge.setId("e1");
        edge.setSource("src");
        edge.setSourcePort(0);
        edge.setTarget("sink");
        edge.setTargetPort(0);
        def.getEdges().add(edge);
        return def;
    }

    private static DataFlowEngine engine() {
        var registry = DataFlowTestSupport.registry(new SourceNode(), new SinkNode());
        var engine = new DataFlowEngine();
        DataFlowTestSupport.inject(engine, "registry", registry);
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", new SchemaRuleValidator());
        return engine;
    }

    private static DefinitionValidator validator() {
        var registry = DataFlowTestSupport.registry(new SourceNode(), new SinkNode());
        var engine = new DataFlowEngine();
        DataFlowTestSupport.inject(engine, "registry", registry);
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", new SchemaRuleValidator());
        var validator = new DefinitionValidator();
        DataFlowTestSupport.inject(validator, "engine", engine);
        DataFlowTestSupport.inject(validator, "registry", registry);
        return validator;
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

    /**
     * 源节点：0 入 1 出，产出空数据集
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

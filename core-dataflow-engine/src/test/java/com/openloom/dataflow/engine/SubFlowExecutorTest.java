package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.builtin.LoopContainerNode;
import com.openloom.dataflow.engine.node.builtin.LoopItemNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 子流程执行器测试：子图执行完毕、变量共享、产物清理、空子流程与取消，以及循环容器嵌套深度上限
 * （保存期校验与运行期执行口径一致）。
 *
 * @since 0.0.1
 */
class SubFlowExecutorTest {

    private static final List<ColumnSchema> COLUMNS = List.of(ColumnSchema.of("id"));

    private final SubFlowExecutor executor = new SubFlowExecutor();

    private final ProbeNode probe = new ProbeNode();

    private final LoopContainerNode loopNode = new LoopContainerNode();

    private final DataFlowEngine engine = new DataFlowEngine();

    @BeforeEach
    void setUp() {
        probe.reset();
        var registry = DataFlowTestSupport.registry(probe, new SourceNode(), loopNode, new LoopItemNode());
        DataFlowTestSupport.inject(executor, "engine", engine);
        DataFlowTestSupport.inject(executor, "registry", registry);
        DataFlowTestSupport.inject(loopNode, "subFlowExecutor", executor);
        DataFlowTestSupport.inject(engine, "registry", registry);
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", new SchemaRuleValidator());
    }

    @Test
    void runsSharesVarsAndReleasesProducts() {
        var ctx = context();

        executor.run(leafGraph("p1"), nodeContext(ctx), DataSet.of(COLUMNS, List.of(new Row(new Object[]{1}))),
                null, 0);

        assertEquals(1, probe.total.get());
        assertEquals(1L, ctx.vars().get("probeRows"));
        assertTrue(ctx.nodeResults().isEmpty(), "子流程迭代结束后应释放节点产物");
    }

    @Test
    void emptySubFlowRejected() {
        var ctx = context();
        var error = assertThrows(BusinessException.class,
                () -> executor.run(new DfDefinition(), nodeContext(ctx), DataSet.empty(COLUMNS), null, 0));
        assertTrue(error.getMsg().contains("内部流程为空"));
    }

    @Test
    void canceledContextRejected() {
        var ctx = context();
        ctx.cancel();
        var error = assertThrows(BusinessException.class, () -> executor.run(leafGraph("p1"), nodeContext(ctx),
                DataSet.of(COLUMNS, List.of(new Row(new Object[]{1}))), null, 0));
        assertTrue(error.getMsg().contains("取消"));
    }

    @Test
    void nestedDepthWithinLimitRuns() {
        DfDefinition chain = leafGraph("leaf");
        for (int level = 1; level <= 3; level++) {
            chain = loopGraph(chain, "l" + level);
        }
        var ctx = context();

        executor.run(chain, nodeContext(ctx), DataSet.of(COLUMNS, List.of(new Row(new Object[]{1}))), null, 0);

        assertEquals(1, probe.total.get());
    }

    @Test
    void nestedDepthBeyondLimitRejected() {
        DfDefinition chain = leafGraph("leaf");
        for (int level = 1; level <= 4; level++) {
            chain = loopGraph(chain, "l" + level);
        }
        DfDefinition deepChain = chain;
        var ctx = context();

        var error = assertThrows(BusinessException.class,
                () -> executor.run(deepChain, nodeContext(ctx), DataSet.of(COLUMNS, List.of(new Row(new Object[]{1}))),
                        null, 0));
        assertTrue(error.getMsg().contains("嵌套超过"));
        // 异常路径同样恢复迭代输入与深度，后续执行不受影响
        assertFalse(ctx.isCanceled());
    }

    private static DataFlowContext context() {
        return new DataFlowContext(TriggerContext.manual(1L, "测试", 1L, "127.0.0.1", Map.of()),
                null, Set.of(""), null, MaterializeBudget.DEFAULT, null);
    }

    private static NodeContext nodeContext(DataFlowContext flow) {
        return new NodeContext(flow, "loop", "循环容器", "builtin:loop", Map.of());
    }

    /**
     * 最内层子图：单个探测节点（无入边，由执行器自动接循环项输入）
     */
    private static DfDefinition leafGraph(String probeId) {
        var def = new DfDefinition();
        def.getNodes().add(node(probeId, "builtin:testProbe"));
        return def;
    }

    /**
     * 构造一层循环容器子图：数据源 → 循环容器（内部流程为 inner）
     */
    private static DfDefinition loopGraph(DfDefinition inner, String prefix) {
        var def = new DfDefinition();
        var loop = node(prefix + "_loop", LoopContainerNode.TYPE);
        loop.getProperties().put("loopMode", "ITERATE");
        loop.getProperties().put("maxIterations", 1);
        loop.getProperties().put("subFlow", inner);
        def.getNodes().addAll(List.of(node(prefix + "_src", "builtin:testSource"), loop));
        def.getEdges().add(edge(prefix + "_e", prefix + "_src", prefix + "_loop"));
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
     * 固定单行数据源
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
            return new DataSet[]{DataSet.of(COLUMNS, List.of(new Row(new Object[]{1})))};
        }
    }

    /**
     * 探测节点：记录读取行数并写共享变量（叶子节点，无输出）
     */
    private static final class ProbeNode implements NodeHandler {

        private final AtomicInteger total = new AtomicInteger();

        void reset() {
            total.set(0);
        }

        @Override
        public String type() {
            return "builtin:testProbe";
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
            long count = 0;
            var iterator = BatchIterators.toRows(inputs.getFirst());
            while (iterator.hasNext()) {
                iterator.next();
                count++;
            }
            total.addAndGet((int) count);
            ctx.setVar("probeRows", count);
            return new DataSet[0];
        }
    }
}

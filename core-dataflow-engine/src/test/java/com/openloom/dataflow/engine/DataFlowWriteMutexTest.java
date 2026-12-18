package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.builtin.BranchNode;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 引擎写入互斥测试：同目标写节点串行、不同目标真并行、目标无法确定时与所有写节点串行、
 * 分支节点输出端口越界被拒。
 *
 * @since 0.0.1
 */
class DataFlowWriteMutexTest {

    private static final String SOURCE_TYPE = "builtin:testSource";
    private static final String WRITE_TYPE = "builtin:testWrite";

    @Test
    void sameTargetWritesAreSerialized() {
        var write = new CountingWriteNode();
        var outcome = engine(new TestSourceNode(), new BranchNode(), write)
                .run(flow(Map.of("targetKey", "db|a|t_order"), Map.of("targetKey", "db|a|t_order")), context());

        assertEquals(DfRunStatusEnum.SUCCESS, outcome.getStatus());
        assertEquals(1, write.maxConcurrent.get());
    }

    @Test
    void differentTargetsRunInParallel() {
        var barrier = new CyclicBarrier(2);
        var outcome = engine(new TestSourceNode(), new BranchNode(), new BarrierWriteNode(barrier))
                .run(flow(Map.of("targetKey", "db|a|t1"), Map.of("targetKey", "db|a|t2")), context());

        // 串行执行时先进入的写节点等待不到第二个，barrier 超时导致失败
        assertEquals(DfRunStatusEnum.SUCCESS, outcome.getStatus());
    }

    @Test
    void unknownTargetSerializesWithAllWrites() {
        var write = new CountingWriteNode();
        var outcome = engine(new TestSourceNode(), new BranchNode(), write)
                .run(flow(Map.of(), Map.of("targetKey", "db|a|t_order")), context());

        assertEquals(DfRunStatusEnum.SUCCESS, outcome.getStatus());
        assertEquals(1, write.maxConcurrent.get());
    }

    @Test
    void branchPortOverflowRejected() {
        var dataFlowEngine = engine(new TestSourceNode(), new BranchNode(), new CountingWriteNode());
        var def = flow(Map.of("targetKey", "k0"), Map.of("targetKey", "k1"));
        for (int i = 2; i < 5; i++) {
            def.getNodes().add(node("w" + i, WRITE_TYPE, Map.of("targetKey", "k" + i)));
            def.getEdges().add(edge("branch", "w" + i, i, 0));
        }

        var e = assertThrows(BusinessException.class, () -> dataFlowEngine.validate(def));
        assertTrue(e.getMsg().contains("输出"));
    }

    /**
     * 读节点 → 分支节点 → 两路写节点
     */
    private static DfDefinition flow(Map<String, Object> writeA, Map<String, Object> writeB) {
        var def = new DfDefinition();
        def.getNodes().add(node("read", SOURCE_TYPE, Map.of()));
        def.getNodes().add(node("branch", "builtin:branch", Map.of()));
        def.getNodes().add(node("w0", WRITE_TYPE, writeA));
        def.getNodes().add(node("w1", WRITE_TYPE, writeB));
        def.getEdges().add(edge("read", "branch", 0, 0));
        def.getEdges().add(edge("branch", "w0", 0, 0));
        // 分支输出锚点已改为 1 个可复用锚点：多条出边共用端口 0
        def.getEdges().add(edge("branch", "w1", 0, 0));
        return def;
    }

    private static DfNodeSpec node(String id, String type, Map<String, Object> properties) {
        var node = new DfNodeSpec();
        node.setId(id);
        node.setType(type);
        node.setName(id);
        node.getProperties().putAll(properties);
        return node;
    }

    private static DfEdgeSpec edge(String source, String target, int sourcePort, int targetPort) {
        var edge = new DfEdgeSpec();
        edge.setId(source + "-" + sourcePort + "->" + target + "-" + targetPort);
        edge.setSource(source);
        edge.setTarget(target);
        edge.setSourcePort(sourcePort);
        edge.setTargetPort(targetPort);
        return edge;
    }

    private static DataFlowEngine engine(NodeHandler... handlers) {
        var dataFlowEngine = new DataFlowEngine();
        DataFlowTestSupport.inject(dataFlowEngine, "registry", DataFlowTestSupport.registry(handlers));
        DataFlowTestSupport.inject(dataFlowEngine, "schemaRuleValidator", new SchemaRuleValidator());
        return dataFlowEngine;
    }

    private static DataFlowContext context() {
        return new DataFlowContext(TriggerContext.manual(1L, "测试", 1L, "127.0.0.1", Map.of()),
                null, Set.of(""), null, MaterializeBudget.DEFAULT, null);
    }

    /**
     * 测试读节点：输出两行数据
     */
    private static final class TestSourceNode implements NodeHandler {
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
            var rows = List.of(new Row(new Object[]{1}), new Row(new Object[]{2}));
            return new DataSet[]{DataSet.of(List.of(ColumnSchema.of("id")), rows)};
        }
    }

    /**
     * 测试写节点：统计并发进入数量，写互斥键取 targetKey（缺失=目标无法确定）
     */
    private static final class CountingWriteNode implements NodeHandler {
        private final AtomicInteger current = new AtomicInteger();
        private final AtomicInteger maxConcurrent = new AtomicInteger();

        @Override
        public String type() {
            return WRITE_TYPE;
        }

        @Override
        public String group() {
            return "write";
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
        public String writeMutexKey(Map<String, Object> properties) {
            Object key = properties == null ? null : properties.get("targetKey");
            return key == null ? null : String.valueOf(key);
        }

        @Override
        public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) throws Exception {
            int entered = current.incrementAndGet();
            maxConcurrent.accumulateAndGet(entered, Math::max);
            try {
                Thread.sleep(100);
            } finally {
                current.decrementAndGet();
            }
            return new DataSet[0];
        }
    }

    /**
     * 测试写节点：要求两路写入同时进入（真并行），超时即视为串行
     */
    private static final class BarrierWriteNode implements NodeHandler {
        private final CyclicBarrier barrier;

        private BarrierWriteNode(CyclicBarrier barrier) {
            this.barrier = barrier;
        }

        @Override
        public String type() {
            return WRITE_TYPE;
        }

        @Override
        public String group() {
            return "write";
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
        public String writeMutexKey(Map<String, Object> properties) {
            Object key = properties == null ? null : properties.get("targetKey");
            return key == null ? null : String.valueOf(key);
        }

        @Override
        public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) throws Exception {
            barrier.await(2, TimeUnit.SECONDS);
            return new DataSet[0];
        }
    }
}

package com.openloom.dataflow.engine;

import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.builtin.BranchNode;
import com.openloom.dataflow.spi.DfNodeRunStatusEnum;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 叶子节点抽干测试：推模型承诺"写了就会执行"——无出边的惰性节点（分支）也会被引擎抽干其输出，
 * 从而驱动上游完整运行。
 *
 * @since 0.0.1
 */
class PushLeafDrainTest {

    private static final int ROWS = 4;
    private static final List<ColumnSchema> COLUMNS = List.of(ColumnSchema.of("id"));

    @Test
    void leafLazyNodeIsDrained() {
        var def = new DfDefinition();
        def.getNodes().add(node("src", LeafSourceNode.TYPE));
        def.getNodes().add(node("branch", "builtin:branch"));
        def.getEdges().add(edge("e1", "src", "branch"));

        var engine = new DataFlowEngine();
        DataFlowTestSupport.inject(engine, "registry",
                DataFlowTestSupport.registry(new LeafSourceNode(), new BranchNode()));
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", new SchemaRuleValidator());
        var ctx = context();

        var outcome = engine.run(def, ctx);

        assertEquals(DfRunStatusEnum.SUCCESS, outcome.getStatus());
        var branch = outcome.getNodeStates().stream()
                .filter(state -> "branch".equals(state.nodeId())).findFirst().orElseThrow();
        assertEquals(DfNodeRunStatusEnum.SUCCESS, branch.status());
        assertEquals(ROWS, branch.rowsIn());
        assertEquals(ROWS, branch.rowsOut(), "叶子惰性节点应被抽干，行数即实际推送行数");
        assertEquals(ROWS, outcome.getRowsRead());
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
     * 四行数据源
     */
    private static final class LeafSourceNode implements NodeHandler {
        private static final String TYPE = "builtin:testLeafSource";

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
            List<Row> rows = new ArrayList<>(ROWS);
            for (int i = 0; i < ROWS; i++) {
                rows.add(new Row(new Object[]{i}));
            }
            return new DataSet[]{DataSet.of(COLUMNS, rows)};
        }
    }
}

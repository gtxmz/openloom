package com.openloom.dataflow.engine;

import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 节点预览测试：预览模式不抽干叶子输出，节点产物保持可读，供预览接口自行读取。
 *
 * @since 0.0.1
 */
class PushPreviewKeepsLazyTest {

    private static final int ROWS = 3;
    private static final List<ColumnSchema> COLUMNS = List.of(ColumnSchema.of("id"));

    @Test
    void previewKeepsLeafOutputReadable() {
        var def = new DfDefinition();
        def.getNodes().add(node("src", PreviewSourceNode.TYPE));

        var engine = new DataFlowEngine();
        DataFlowTestSupport.inject(engine, "registry",
                DataFlowTestSupport.registry(new PreviewSourceNode()));
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", new SchemaRuleValidator());
        var ctx = context();
        ctx.setPreview(true);

        var outcome = engine.run(def, ctx);

        assertEquals(DfRunStatusEnum.SUCCESS, outcome.getStatus());
        var outputs = ctx.nodeResult("src");
        assertNotNull(outputs, "预览模式应保留节点产物");
        long read = 0;
        var batches = outputs.getFirst().batches();
        while (batches.hasNext()) {
            read += batches.next().size();
        }
        assertEquals(ROWS, read, "预览模式下产物应仍可读取");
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
     * 三行数据源
     */
    private static final class PreviewSourceNode implements NodeHandler {
        private static final String TYPE = "builtin:testPreviewSource";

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

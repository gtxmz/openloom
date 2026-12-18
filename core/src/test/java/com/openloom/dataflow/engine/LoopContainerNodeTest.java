package com.openloom.dataflow.engine;

import com.openloom.dataflow.engine.node.builtin.LoopContainerNode;
import com.openloom.dataflow.engine.node.builtin.LoopItemNode;
import com.openloom.core.dataflow.engine.node.builtin.ScriptNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * 循环容器输出测试：内部流程对 item 的修改被保留，「完成」锚点把处理后的全部行传给下游；
 * 达到次数上限时输出已处理行。
 *
 * @since 0.0.1
 */
class LoopContainerNodeTest {

    private static final List<ColumnSchema> COLUMNS = List.of(ColumnSchema.of("id"), ColumnSchema.of("name"));

    private static final List<Row> ROWS = List.of(
            new Row(new Object[]{1, "a"}),
            new Row(new Object[]{2, "b"}),
            new Row(new Object[]{3, "c"}));

    private final LoopContainerNode loop = new LoopContainerNode();

    private final SubFlowExecutor executor = new SubFlowExecutor();

    private final DataFlowEngine engine = new DataFlowEngine();

    @BeforeEach
    void setUp() {
        var registry = DataFlowTestSupport.registry(new ScriptNode(), new LoopItemNode(), loop);
        DataFlowTestSupport.inject(executor, "engine", engine);
        DataFlowTestSupport.inject(executor, "registry", registry);
        DataFlowTestSupport.inject(loop, "subFlowExecutor", executor);
        DataFlowTestSupport.inject(engine, "registry", registry);
        DataFlowTestSupport.inject(engine, "schemaRuleValidator", new SchemaRuleValidator());
    }

    @Test
    void modifiedItemRowsPassedToDownstream() {
        var ctx = context(Map.of("loopMode", "ITERATE", "maxIterations", 100,
                "subFlow", subFlow("item.put(\"name\", \"x\" + index); return item;")));

        DataSet output = loop.handle(ctx, List.of(DataSet.of(COLUMNS, ROWS)))[0];

        assertEquals(COLUMNS, output.columns());
        Iterator<Row> rows = BatchIterators.toRows(output);
        assertEquals("x0", rows.next().get(1));
        assertEquals("x1", rows.next().get(1));
        assertEquals("x2", rows.next().get(1));
        assertFalse(rows.hasNext());
    }

    @Test
    void unmodifiedItemRowsPassedAsUpstream() {
        var ctx = context(Map.of("loopMode", "ITERATE", "maxIterations", 100,
                "subFlow", subFlow("return item;")));

        DataSet output = loop.handle(ctx, List.of(DataSet.of(COLUMNS, ROWS)))[0];

        Iterator<Row> rows = BatchIterators.toRows(output);
        Row first = rows.next();
        assertEquals(1, first.get(0));
        assertEquals("a", first.get(1));
        Row second = rows.next();
        assertEquals(2, second.get(0));
        assertEquals("b", second.get(1));
        Row third = rows.next();
        assertEquals(3, third.get(0));
        assertEquals("c", third.get(1));
        assertFalse(rows.hasNext());
    }

    @Test
    void truncatedOutputKeepsProcessedRows() {
        var ctx = context(Map.of("loopMode", "ITERATE", "maxIterations", 2,
                "subFlow", subFlow("item.put(\"name\", \"x\" + index); return item;")));

        DataSet output = loop.handle(ctx, List.of(DataSet.of(COLUMNS, ROWS)))[0];

        Iterator<Row> rows = BatchIterators.toRows(output);
        assertEquals("x0", rows.next().get(1));
        assertEquals("x1", rows.next().get(1));
        assertFalse(rows.hasNext());
    }

    @Test
    void loopVariablesNotWrittenToContext() {
        var ctx = context(Map.of("loopMode", "ITERATE", "maxIterations", 100,
                "subFlow", subFlow("vars.put(\"seenIndex\", index); return item;")));

        var output = loop.handle(ctx, List.of(DataSet.of(COLUMNS, ROWS)))[0];
        long count = 0;
        Iterator<Row> rows = BatchIterators.toRows(output);
        while (rows.hasNext()) {
            rows.next();
            count++;
        }

        assertEquals(3, count);
        assertEquals(2, ctx.vars().get("seenIndex"));
        assertFalse(ctx.vars().containsKey("item"));
        assertFalse(ctx.vars().containsKey("index"));
    }

    private static NodeContext context(Map<String, Object> properties) {
        var flow = new DataFlowContext(TriggerContext.manual(1L, "测试", 1L, "127.0.0.1", Map.of()),
                null, Set.of(""), null, MaterializeBudget.DEFAULT, null);
        return new NodeContext(flow, "loop", "循环容器", "builtin:loop", properties);
    }

    /**
     * 构造单节点内部流程：Java 脚本（无入边，运行时自动接循环项）
     *
     * @param code 脚本内容
     * @return 内部流程定义
     */
    private static DfDefinition subFlow(String code) {
        var def = new DfDefinition();
        var script = new DfNodeSpec();
        script.setId("script");
        script.setType("builtin:script");
        script.getProperties().put("code", code);
        def.getNodes().add(script);
        return def;
    }
}

package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.core.dataflow.engine.node.builtin.ScriptNode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Java 脚本节点测试：批消费、null 透传、列恒等（缺列补 null、未知列报错）、非法返回、语法校验。
 *
 * @since 0.0.1
 */
class ScriptNodeTest {

    private static final List<ColumnSchema> COLUMNS = List.of(
            ColumnSchema.of("id"), ColumnSchema.of("name"), ColumnSchema.of("amount"));

    private static final List<Row> ROWS = List.of(
            new Row(new Object[]{1, "a", 10}),
            new Row(new Object[]{2, "b", 20}),
            new Row(new Object[]{3, "c", 30}));

    private final ScriptNode node = new ScriptNode();

    @Test
    void nullResultPassesThroughUpstream() {
        DataSet output = run("return null;", MaterializeBudget.DEFAULT);

        assertEquals(COLUMNS, output.columns());
        assertEquals(3, count(output));
    }

    @Test
    void scriptRunsOncePerBatch() {
        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < 503; i++) {
            rows.add(new Row(new Object[]{i, "n" + i, i * 10}));
        }
        String code = """
                vars.put("batches", ((Number) vars.getOrDefault("batches", 0)).intValue() + 1);
                vars.put("lastBatchIndex", batchIndex);
                return null;
                """;
        var flow = newFlow(MaterializeBudget.DEFAULT);
        var ctx = new NodeContext(flow, "script", "脚本", "builtin:script", Map.of("code", code));
        DataSet output = node.handle(ctx, List.of(DataSet.of(COLUMNS, rows)))[0];

        assertEquals(503, count(output));
        assertEquals(2, ((Number) ctx.vars().get("batches")).intValue());
        assertEquals(1L, ctx.vars().get("lastBatchIndex"));
    }

    @Test
    void sameNameValueReplacedWithinUpstreamColumns() {
        String code = """
                for (Map<String, Object> row : rows) {
                    String name = row.get("name") == null ? "" : row.get("name").toString();
                    if (name.equals("a")) {
                        row.put("name", "缪晨1");
                    }
                }
                return rows;
                """;

        DataSet output = run(code, MaterializeBudget.DEFAULT);

        assertEquals(COLUMNS, output.columns());
        Iterator<Row> iterator = BatchIterators.toRows(output);
        assertEquals("缪晨1", iterator.next().get(1));
    }

    @Test
    void missingColumnFilledWithNull() {
        String code = """
                java.util.List<java.util.Map<String, Object>> out = new java.util.ArrayList<>();
                for (java.util.Map<String, Object> row : rows) {
                    java.util.Map<String, Object> next = new java.util.LinkedHashMap<>();
                    next.put("id", row.get("id"));
                    out.add(next);
                }
                return out;
                """;

        DataSet output = run(code, MaterializeBudget.DEFAULT);

        assertEquals(COLUMNS, output.columns());
        Iterator<Row> iterator = BatchIterators.toRows(output);
        Row first = iterator.next();
        assertEquals(1, first.get(0));
        assertNull(first.get(1));
        assertNull(first.get(2));
    }

    @Test
    void unknownColumnRejectedWithUpstreamHint() {
        String code = """
                java.util.List<java.util.Map<String, Object>> out = new java.util.ArrayList<>();
                for (java.util.Map<String, Object> row : rows) {
                    java.util.Map<String, Object> next = new java.util.LinkedHashMap<>(row);
                    next.put("double_amount", ((Number) row.get("amount")).intValue() * 2);
                    out.add(next);
                }
                return out;
                """;
        DataSet output = run(code, MaterializeBudget.DEFAULT);

        BusinessException e = assertThrows(BusinessException.class, () -> count(output));
        assertTrue(e.getMsg().contains("未知列"));
        assertTrue(e.getMsg().contains("上游字段映射追加空列"));
    }

    @Test
    void varRowInferenceCompilesOnValidate() {
        String code = """
                import java.util.ArrayList;
                import java.util.List;
                import java.util.Map;

                for (var row : rows) {
                    String account = row.get("account") == null ? "" : row.get("account").toString();
                    if (account.equals("04521")) {
                        row.put("name", "缪晨1");
                    }
                }
                return rows;
                """;

        node.validate(Map.of("code", code));
    }

    @Test
    void scriptCanWriteContextVars() {
        String code = """
                vars.put("picked", "ok");
                return null;
                """;
        var flow = newFlow(MaterializeBudget.DEFAULT);
        var ctx = new NodeContext(flow, "script", "脚本", "builtin:script", Map.of("code", code));

        DataSet output = node.handle(ctx, List.of(DataSet.of(COLUMNS, ROWS)))[0];
        count(output);

        assertEquals("ok", ctx.vars().get("picked"));
    }

    @Test
    void nonListResultRejected() {
        // 脚本返回类型声明为 List，非 List 返回值在编译期即被拒绝，落到「语法错误」
        BusinessException e = assertThrows(BusinessException.class,
                () -> node.validate(Map.of("code", "return \"bad\";")));
        assertTrue(e.getMsg().contains("脚本语法错误"));
    }

    @Test
    void nonMapItemRejected() {
        String code = """
                java.util.List<Object> out = new java.util.ArrayList<>();
                out.add("bad");
                return out;
                """;
        DataSet output = run(code, MaterializeBudget.DEFAULT);

        assertThrows(BusinessException.class, () -> count(output));
    }

    @Test
    void syntaxErrorRejectedOnValidate() {
        assertThrows(BusinessException.class, () -> node.validate(Map.of("code", "return rows")));
    }

    @Test
    void validCodePassesValidate() {
        node.validate(Map.of("code", "return rows;"));
    }

    @Test
    void missingReturnRejectedOutsideLoop() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> node.validate(Map.of("code", "vars.put(\"x\", 1);")));
        assertTrue(e.getMsg().contains("脚本语法错误"));
    }

    @Test
    void missingReturnRejectedInsideLoop() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> node.validate(Map.of("code", "vars.put(\"x\", 1);"), true));
        assertTrue(e.getMsg().contains("脚本语法错误"));
    }

    @Test
    void syntaxErrorStillRejectedInsideLoop() {
        assertThrows(BusinessException.class, () -> node.validate(Map.of("code", "int a = ;"), true));
    }

    @Test
    void returnItemAcceptedInsideLoop() {
        node.validate(Map.of("code", "return item;"), true);
    }

    @Test
    void listResultRejectedInsideLoop() {
        // 循环内部流程契约为返回当前行 Map，编译期即拒绝 List 返回
        BusinessException e = assertThrows(BusinessException.class,
                () -> node.validate(Map.of("code", "return java.util.List.of(item);"), true));
        assertTrue(e.getMsg().contains("脚本语法错误"));
    }

    @Test
    void returnItemOutputsCurrentRowInsideLoop() {
        var flow = newFlow(MaterializeBudget.DEFAULT);
        flow.setNestedDepth(1);
        var ctx = new NodeContext(flow, "script", "脚本", "builtin:script",
                Map.of("code", "item.put(\"name\", \"缪晨1\"); return item;"));

        DataSet output = node.handle(ctx, List.of(DataSet.of(COLUMNS, ROWS)))[0];

        assertEquals(COLUMNS, output.columns());
        Iterator<Row> iterator = BatchIterators.toRows(output);
        assertEquals("缪晨1", iterator.next().get(1));
        assertFalse(iterator.hasNext());
    }

    @Test
    void returnNullOutputsNoRowInsideLoop() {
        var flow = newFlow(MaterializeBudget.DEFAULT);
        flow.setNestedDepth(1);
        var ctx = new NodeContext(flow, "script", "脚本", "builtin:script", Map.of("code", "return null;"));

        DataSet output = node.handle(ctx, List.of(DataSet.of(COLUMNS, ROWS)))[0];

        assertEquals(COLUMNS, output.columns());
        assertEquals(0, count(output));
    }

    @Test
    void itemAndIndexReadableAsParamsInsideLoop() {
        var flow = newFlow(MaterializeBudget.DEFAULT);
        flow.setNestedDepth(1);
        flow.setLoopIteration(new DataFlowContext.LoopIteration(
                new java.util.LinkedHashMap<>(Map.of("id", 1, "name", "a", "amount", 10)), 2));
        String code = """
                vars.put("seen", String.valueOf(item.get("id")) + ":" + index);
                return item;
                """;
        var ctx = new NodeContext(flow, "script", "脚本", "builtin:script", Map.of("code", code));

        DataSet output = node.handle(ctx, List.of(DataSet.of(COLUMNS, ROWS)))[0];

        assertEquals("1:2", ctx.vars().get("seen"));
        Iterator<Row> iterator = BatchIterators.toRows(output);
        assertEquals(1, iterator.next().get(0));
    }

    @Test
    void iterationItemUsedWhenInputEmpty() {
        var flow = newFlow(MaterializeBudget.DEFAULT);
        flow.setNestedDepth(1);
        flow.setLoopIteration(new DataFlowContext.LoopIteration(
                new java.util.LinkedHashMap<>(Map.of("id", 7, "name", "seventh", "amount", 70)), 4));
        String code = """
                vars.put("seen", String.valueOf(item.get("id")) + ":" + index);
                return item;
                """;
        var ctx = new NodeContext(flow, "script", "脚本", "builtin:script", Map.of("code", code));

        DataSet output = node.handle(ctx, List.of(DataSet.of(COLUMNS, List.of())))[0];

        assertEquals("7:4", ctx.vars().get("seen"));
        Iterator<Row> iterator = BatchIterators.toRows(output);
        assertEquals(7, iterator.next().get(0));
    }

    @Test
    void missingIterationFrameFallsBackToUpstreamFirstRow() {
        var flow = newFlow(MaterializeBudget.DEFAULT);
        flow.setNestedDepth(1);
        String code = """
                vars.put("seen", String.valueOf(item.get("id")) + ":" + index);
                return item;
                """;
        var ctx = new NodeContext(flow, "script", "脚本", "builtin:script", Map.of("code", code));

        DataSet output = node.handle(ctx, List.of(DataSet.of(COLUMNS, ROWS)))[0];

        assertEquals("1:0", ctx.vars().get("seen"));
        Iterator<Row> iterator = BatchIterators.toRows(output);
        assertEquals(1, iterator.next().get(0));
    }

    @Test
    void unknownColumnRejectedInsideLoop() {
        var flow = newFlow(MaterializeBudget.DEFAULT);
        flow.setNestedDepth(1);
        var ctx = new NodeContext(flow, "script", "脚本", "builtin:script",
                Map.of("code", "item.put(\"double_amount\", 1); return item;"));

        BusinessException e = assertThrows(BusinessException.class,
                () -> node.handle(ctx, List.of(DataSet.of(COLUMNS, ROWS))));
        assertTrue(e.getMsg().contains("未知列"));
    }

    @Test
    void blankCodeRejectedOnValidate() {
        assertThrows(BusinessException.class, () -> node.validate(Map.of("code", " ")));
    }

    /**
     * 执行脚本节点并返回首个输出数据集
     *
     * @param code   脚本内容
     * @param budget 物化预算
     * @return 输出数据集
     */
    private DataSet run(String code, MaterializeBudget budget) {
        var flow = newFlow(budget);
        var ctx = new NodeContext(flow, "script", "脚本", "builtin:script", Map.of("code", code));
        return node.handle(ctx, List.of(DataSet.of(COLUMNS, ROWS)))[0];
    }

    /**
     * 构造运行上下文
     *
     * @param budget 物化预算
     * @return 运行上下文
     */
    private DataFlowContext newFlow(MaterializeBudget budget) {
        return new DataFlowContext(TriggerContext.manual(1L, "测试", 1L, "127.0.0.1", Map.of()),
                null, Set.of(""), null, budget, null);
    }

    /**
     * 统计数据集行数（消费触发流式执行）
     *
     * @param dataSet 数据集
     * @return 行数
     */
    private long count(DataSet dataSet) {
        long total = 0;
        Iterator<Row> iterator = BatchIterators.toRows(dataSet);
        while (iterator.hasNext()) {
            iterator.next();
            total++;
        }
        return total;
    }
}

package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.node.builtin.VirtualNode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 虚拟节点测试：单入边透传、多入边按序 UNION ALL、列结构一致性校验、空输入。
 *
 * @since 0.0.1
 */
class VirtualNodeTest {

    private static final List<ColumnSchema> COLUMNS = List.of(ColumnSchema.of("id"));

    private final VirtualNode node = new VirtualNode();

    @Test
    void singleInputPassesThrough() {
        var upstream = DataSet.of(COLUMNS, List.of(new Row(new Object[]{1})));

        var outputs = node.handle(context(), List.of(upstream));

        assertSame(upstream, outputs[0]);
    }

    @Test
    void unionsInputsInOrder() {
        var first = DataSet.of(COLUMNS, List.of(new Row(new Object[]{1}), new Row(new Object[]{2})));
        var second = DataSet.of(COLUMNS, List.of(new Row(new Object[]{3})));

        var outputs = node.handle(context(), List.of(first, second));

        assertEquals(COLUMNS, outputs[0].columns());
        assertEquals(List.of(1, 2, 3), ids(outputs[0]));
    }

    @Test
    void columnMismatchRejected() {
        var first = DataSet.of(COLUMNS, List.of(new Row(new Object[]{1})));
        var second = DataSet.of(List.of(ColumnSchema.of("name")), List.of(new Row(new Object[]{"a"})));

        var error = assertThrows(BusinessException.class,
                () -> node.handle(context(), List.of(first, second)));
        assertEquals(true, error.getMsg().contains("列不一致") || error.getMsg().contains("列数不一致"));
    }

    @Test
    void emptyInputsYieldEmptyOutput() {
        var outputs = node.handle(context(), List.of(DataSet.empty(List.of())));
        assertFalse(outputs[0].batches().hasNext());
    }

    private static NodeContext context() {
        var flow = new DataFlowContext(TriggerContext.manual(1L, "测试", 1L, "127.0.0.1", Map.of()),
                null, Set.of(""), null, MaterializeBudget.DEFAULT, null);
        return flow.nodeContext("virtual", "虚拟节点", "builtin:virtual", Map.of());
    }

    private static List<Integer> ids(DataSet dataSet) {
        List<Integer> values = new ArrayList<>();
        Iterator<Row> iterator = BatchIterators.toRows(dataSet);
        while (iterator.hasNext()) {
            values.add((Integer) iterator.next().get(0));
        }
        return values;
    }
}

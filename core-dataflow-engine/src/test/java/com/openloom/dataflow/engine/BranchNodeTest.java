package com.openloom.dataflow.engine;

import com.openloom.dataflow.engine.node.builtin.BranchNode;
import org.junit.jupiter.api.Test;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 分支节点测试：单一可复用输出锚点、上游数据集原样透传（多线广播由引擎按边完成）。
 *
 * @since 0.0.1
 */
class BranchNodeTest {

    private final BranchNode node = new BranchNode();

    @Test
    void exposesSingleReusableOutput() {
        assertEquals(1, node.inputArity());
        assertEquals(1, node.outputArity());
        assertTrue(node.reusableOutputs(), "输出锚点应可复用（连多条线）");
        assertFalse(node.reusableInputs(), "输入锚点不放开复用");
    }

    @Test
    void passesThroughUpstreamDataset() {
        var upstream = DataSet.of(List.of(ColumnSchema.of("id")), List.of(new Row(new Object[]{1})));

        var outputs = node.handle(context(), List.of(upstream));

        assertEquals(1, outputs.length);
        assertSame(upstream, outputs[0], "分支不复制数据，原样交给引擎按边广播");
    }

    @Test
    void emptyInputPassesThrough() {
        var upstream = DataSet.empty(List.of(ColumnSchema.of("id")));

        var outputs = node.handle(context(), List.of(upstream));

        assertEquals(1, outputs.length);
        assertSame(upstream, outputs[0]);
        Iterator<Row> iterator = BatchIterators.toRows(outputs[0]);
        assertFalse(iterator.hasNext());
    }

    private static NodeContext context() {
        var flow = new DataFlowContext(TriggerContext.manual(1L, "测试", 1L, "127.0.0.1", Map.of()),
                null, Set.of(""), null, MaterializeBudget.DEFAULT, null);
        return new NodeContext(flow, "branch", "分支", "builtin:branch", Map.of());
    }
}

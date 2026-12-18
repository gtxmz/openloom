package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.node.builtin.DelayNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 延时等待节点测试：数据透传、试运行不实际等待、等待期间取消即时中止、时长范围校验。
 *
 * @since 0.0.1
 */
class DelayNodeTest {

    private static final List<ColumnSchema> COLUMNS = List.of(ColumnSchema.of("id"));

    private final DelayNode node = new DelayNode();

    @Test
    void passesThroughUpstreamDataset() {
        var upstream = DataSet.of(COLUMNS, List.of(new Row(new Object[]{1})));

        var outputs = node.handle(context(Map.of("durationMs", 100), false), List.of(upstream));

        assertSame(upstream, outputs[0]);
    }

    @Test
    void dryRunSkipsWaiting() {
        long start = System.currentTimeMillis();
        node.handle(context(Map.of("durationMs", 60_000), true), List.of(DataSet.empty(COLUMNS)));
        assertTrue(System.currentTimeMillis() - start < 5_000, "试运行不应实际等待");
    }

    @Test
    void cancelInterruptsWaiting() throws Exception {
        var ctx = context(Map.of("durationMs", 5_000), false);
        Thread canceller = new Thread(() -> {
            try {
                Thread.sleep(200);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            ctx.flow().cancel();
        });
        canceller.setDaemon(true);
        long start = System.currentTimeMillis();
        canceller.start();
        var error = assertThrows(BusinessException.class,
                () -> node.handle(ctx, List.of(DataSet.empty(COLUMNS))));
        assertTrue(error.getMsg().contains("取消"));
        assertTrue(System.currentTimeMillis() - start < 4_000, "取消后应即时中止");
    }

    @Test
    void durationRangeValidated() {
        assertDoesNotThrow(() -> node.validate(Map.of("durationMs", 100)));
        assertDoesNotThrow(() -> node.validate(Map.of("durationMs", 86_400_000)));
        assertThrows(BusinessException.class, () -> node.validate(Map.of("durationMs", 50)));
        assertThrows(BusinessException.class, () -> node.validate(Map.of("durationMs", 86_400_001)));
    }

    private static NodeContext context(Map<String, Object> properties, boolean dryRun) {
        var flow = new DataFlowContext(TriggerContext.manual(1L, "测试", 1L, "127.0.0.1", Map.of()),
                null, Set.of(""), null, MaterializeBudget.DEFAULT, null);
        flow.setDryRun(dryRun);
        return flow.nodeContext("delay", "延时等待", "builtin:delay", properties);
    }
}

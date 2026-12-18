package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 连线通道测试：有序推送与取数、容量背压、EOS 幂等、下游停止、异常传播、列结构握手、
 * 取消唤醒、SPOOL 预算超限。
 *
 * @since 0.0.1
 */
class EdgeChannelTest {

    private static final List<ColumnSchema> COLUMNS = List.of(ColumnSchema.of("id"));

    @Test
    void offerTakeInOrderUntilEos() {
        EdgeChannel channel = channel(4);
        channel.publishColumns(COLUMNS);
        DataSet dataSet = new ChannelDataSet(channel);
        channel.offer(batch(0, 2));
        channel.offer(batch(1, 1));
        channel.finish();

        List<Long> numbers = new ArrayList<>();
        Iterator<Batch> iterator = dataSet.batches();
        while (iterator.hasNext()) {
            numbers.add(iterator.next().number());
        }

        assertEquals(List.of(0L, 1L), numbers);
        assertEquals(3, channel.offeredRows());
        assertEquals(3, dataSet.consumedRows());
        assertTrue(channel.isTerminal());
    }

    @Test
    void capacityBlocksUntilTaken() throws Exception {
        EdgeChannel channel = channel(1);
        assertTrue(channel.offer(batch(0, 1)));
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> second = pool.submit(() -> channel.offer(batch(1, 1)));
            // 容量 1 已满，第二次推送必须阻塞
            assertThrows(TimeoutException.class, () -> second.get(300, TimeUnit.MILLISECONDS));
            assertNotNull(channel.take());
            second.get(5, TimeUnit.SECONDS);
            assertEquals(2, channel.offeredRows());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void finishIsIdempotentAndYieldsEos() {
        EdgeChannel channel = channel(4);
        channel.finish();
        channel.finish();
        // 已结束的边不再接受跳过切换
        channel.finishSkipped();

        assertNull(channel.take());
        assertTrue(channel.isTerminal());
        assertFalse(channel.isSkipped());
    }

    @Test
    void skippedEdgeReadsAsEmpty() {
        EdgeChannel channel = channel(4);
        channel.finishSkipped();

        assertNull(channel.take());
        assertTrue(channel.isSkipped());
        assertFalse(channel.hasSeenData());
    }

    @Test
    void stopClearsQueueAndRejectsOffer() {
        EdgeChannel channel = channel(4);
        assertTrue(channel.offer(batch(0, 2)));
        channel.stop();

        assertNull(channel.take());
        assertFalse(channel.offer(batch(1, 2)));
        assertTrue(channel.isTerminal());
    }

    @Test
    void abortPropagatesToReader() {
        EdgeChannel channel = channel(4);
        channel.abort(new IllegalStateException("boom"));

        BusinessException take = assertThrows(BusinessException.class, channel::take);
        assertTrue(take.getMsg().contains("boom"));
        BusinessException columns = assertThrows(BusinessException.class, channel::awaitColumns);
        assertTrue(columns.getMsg().contains("boom"));
        BusinessException ready = assertThrows(BusinessException.class, channel::awaitReady);
        assertTrue(ready.getMsg().contains("boom"));
    }

    @Test
    void columnsHandshake() throws Exception {
        EdgeChannel channel = channel(4);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<List<ColumnSchema>> future = pool.submit(channel::awaitColumns);
            // 列结构未发布前读取方必须阻塞
            assertThrows(TimeoutException.class, () -> future.get(200, TimeUnit.MILLISECONDS));
            channel.publishColumns(COLUMNS);
            assertEquals(COLUMNS, future.get(5, TimeUnit.SECONDS));
            // 重复发布忽略
            channel.publishColumns(List.of(ColumnSchema.of("other")));
            assertEquals(COLUMNS, channel.awaitColumns());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void cancelBreaksOfferWait() {
        AtomicBoolean canceled = new AtomicBoolean(false);
        EdgeChannel channel = new EdgeChannel("e1", 1, false, null, canceled::get, 0L, null);
        assertTrue(channel.offer(batch(0, 1)));

        canceled.set(true);
        BusinessException e = assertThrows(BusinessException.class, () -> channel.offer(batch(1, 1)));
        assertTrue(e.getMsg().contains("取消"));
    }

    @Test
    void cancelBreaksTakeWait() {
        AtomicBoolean canceled = new AtomicBoolean(false);
        EdgeChannel channel = new EdgeChannel("e1", 1, false, null, canceled::get, 0L, null);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Batch> future = pool.submit(channel::take);
            assertThrows(TimeoutException.class, () -> future.get(200, TimeUnit.MILLISECONDS));
            canceled.set(true);
            Exception e = assertThrows(Exception.class, () -> future.get(5, TimeUnit.SECONDS));
            assertTrue(e.getCause() instanceof BusinessException);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void spoolOverRowsBudgetAborts() {
        EdgeChannel channel = new EdgeChannel("e1", 1, true, new MaterializeBudget(2, 1024L * 1024L),
                () -> false, 0L, null);
        channel.publishColumns(COLUMNS);

        BusinessException e = assertThrows(BusinessException.class, () -> channel.offer(batch(0, 3)));
        assertTrue(e.getMsg().contains("平台上限"));
        assertTrue(channel.isAborted());
        assertThrows(BusinessException.class, channel::take);
    }

    @Test
    void spoolWithinBudgetStillReadsInOrder() {
        EdgeChannel channel = new EdgeChannel("e1", 1, true, new MaterializeBudget(10, 1024L * 1024L),
                () -> false, 0L, null);
        channel.publishColumns(COLUMNS);
        // SPOOL 无界：容量 1 也不阻塞
        assertTrue(channel.offer(batch(0, 2)));
        assertTrue(channel.offer(batch(1, 2)));
        channel.finish();

        assertEquals(0L, channel.take().number());
        assertEquals(1L, channel.take().number());
        assertNull(channel.take());
    }

    @Test
    void channelDataSetCloseStopsEdge() {
        EdgeChannel channel = channel(1);
        DataSet dataSet = new ChannelDataSet(channel);
        dataSet.close();

        assertTrue(channel.isTerminal());
        assertFalse(channel.offer(batch(0, 1)));
    }

    /**
     * 构造默认通道
     *
     * @param capacity 容量
     * @return 通道
     */
    private static EdgeChannel channel(int capacity) {
        return new EdgeChannel("e1", capacity, false, null, () -> false, 0L, null);
    }

    /**
     * 构造单列批
     *
     * @param number 批号
     * @param size   行数
     * @return 批
     */
    private static Batch batch(long number, int size) {
        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            rows.add(new Row(new Object[]{i}));
        }
        return new Batch(number, rows);
    }
}

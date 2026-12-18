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
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 广播数据集测试：多视图独立读取、并发消费、背压限制、等待超时、关闭与取消、上游异常传播。
 *
 * @since 0.0.1
 */
class BroadcastDataSetTest {

    private static final List<ColumnSchema> COLUMNS = List.of(ColumnSchema.of("id"));

    @Test
    void viewsReadIndependently() {
        var broadcast = broadcast(rows(3), MaterializeBudget.DEFAULT, 2, 5_000, new AtomicBoolean(false));

        assertEquals(List.of(0, 1, 2), readIds(broadcast.view()));
        assertEquals(List.of(0, 1, 2), readIds(broadcast.view()));
    }

    @Test
    void fastConsumerWaitsForSlow() throws Exception {
        var broadcast = broadcast(rows(100), new MaterializeBudget(5, 1024 * 1024), 2, 5_000,
                new AtomicBoolean(false));
        Iterator<Row> fast = BatchIterators.toRows(broadcast.view());
        Iterator<Row> slow = BatchIterators.toRows(broadcast.view());

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<List<Integer>> future = pool.submit(() -> drainIds(fast));
            // 快消费者最多领先 5 行，短时间不可能读完
            assertThrows(TimeoutException.class, () -> future.get(400, TimeUnit.MILLISECONDS));
            // 慢消费者持续消费后，快消费者才能推进到结束
            List<Integer> slowIds = drainIds(slow);
            List<Integer> fastIds = future.get(30, TimeUnit.SECONDS);
            assertEquals(100, slowIds.size());
            assertEquals(100, fastIds.size());
            assertEquals(slowIds, fastIds);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void stalledConsumerFailsWithHint() {
        var broadcast = broadcast(rows(100), new MaterializeBudget(5, 1024 * 1024), 2, 300,
                new AtomicBoolean(false));
        Iterator<Row> fast = BatchIterators.toRows(broadcast.view());
        // 慢视图只注册不消费
        BatchIterators.toRows(broadcast.view());

        List<Integer> read = new ArrayList<>();
        BusinessException e = assertThrows(BusinessException.class, () -> {
            while (fast.hasNext()) {
                read.add((Integer) fast.next().values()[0]);
            }
        });
        // 批不可切分：单批 100 行整体越界（预算 5 行），读完这一批后才在下一批上阻塞超时
        assertEquals(100, read.size());
        assertTrue(e.getMsg().contains("滞后"));
    }

    @Test
    void singleOversizedBatchDoesNotDeadlock() {
        // 单批 10 行 > 预算 5 行：允许单批越界，视图消费后即释放，不应等到超时
        var broadcast = broadcast(rows(10), new MaterializeBudget(5, 1024 * 1024), 1, 2_000,
                new AtomicBoolean(false));

        assertEquals(List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9), readIds(broadcast.view()));
    }

    @Test
    void slowViewCloseReleasesWindowForFastView() throws Exception {
        // 预算 25 行、批大小 10：快视图拉满 3 批后阻塞，慢视图读到 20 行即关闭
        var broadcast = new BroadcastDataSet(batchDataSet(100, 10), new MaterializeBudget(25, 1024 * 1024),
                "分支", () -> false, 2, 3_000);
        DataSet fastView = broadcast.view();
        DataSet slowView = broadcast.view();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<List<Integer>> fast = pool.submit(() -> readIds(fastView));
            Iterator<Row> slow = BatchIterators.toRows(slowView);
            for (int i = 0; i < 20 && slow.hasNext(); i++) {
                slow.next();
            }
            slowView.close();

            List<Integer> fastIds = fast.get(10, TimeUnit.SECONDS);
            assertEquals(100, fastIds.size(), "慢视图关闭后应立即释放窗口，快视图不应等到超时");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void closeOfOneViewReleasesUpstreamOnce() {
        AtomicInteger closes = new AtomicInteger();
        DataSet upstream = countingDataSet(rows(10), closes);
        var broadcast = new BroadcastDataSet(upstream, MaterializeBudget.DEFAULT, "分支", () -> false, 2, 5_000);
        DataSet first = broadcast.view();
        DataSet second = broadcast.view();

        assertEquals(10, readIds(first).size());
        BatchIterators.toRows(second);
        second.close();
        assertEquals(1, closes.get());

        first.close();
        assertEquals(1, closes.get());
    }

    @Test
    void cancelBreaksWait() throws Exception {
        AtomicBoolean canceled = new AtomicBoolean(false);
        var broadcast = broadcast(rows(100), new MaterializeBudget(3, 1024 * 1024), 2, 30_000, canceled);
        Iterator<Row> fast = BatchIterators.toRows(broadcast.view());
        BatchIterators.toRows(broadcast.view());

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> future = pool.submit(() -> {
                int count = 0;
                try {
                    while (fast.hasNext()) {
                        fast.next();
                        count++;
                    }
                    return count;
                } catch (BusinessException e) {
                    return -count;
                }
            });
            Thread.sleep(300);
            canceled.set(true);
            Integer result = future.get(5, TimeUnit.SECONDS);
            assertTrue(result < 0, "取消后等待中的消费者应抛业务异常");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void upstreamFailurePropagates() {
        DataSet broken = new DataSet() {
            @Override
            public List<ColumnSchema> columns() {
                return COLUMNS;
            }

            @Override
            public Iterator<Batch> batches() {
                return new Iterator<>() {
                    @Override
                    public boolean hasNext() {
                        throw new IllegalStateException("boom");
                    }

                    @Override
                    public Batch next() {
                        return new Batch(0, List.of(new Row(new Object[]{1})));
                    }
                };
            }

            @Override
            public void close() {
                // 无资源
            }
        };
        var broadcast = new BroadcastDataSet(broken, MaterializeBudget.DEFAULT, "分支", () -> false, 1, 5_000);

        BusinessException e = assertThrows(BusinessException.class, () -> readIds(broadcast.view()));
        assertTrue(e.getMsg().contains("读取上游数据失败"));
    }

    private static BroadcastDataSet broadcast(List<Row> rows, MaterializeBudget budget, int viewCount,
                                              long waitTimeoutMillis, AtomicBoolean canceled) {
        return new BroadcastDataSet(DataSet.of(COLUMNS, rows), budget, "分支",
                canceled::get, viewCount, waitTimeoutMillis);
    }

    private static DataSet countingDataSet(List<Row> rows, AtomicInteger closes) {
        return new DataSet() {
            @Override
            public List<ColumnSchema> columns() {
                return COLUMNS;
            }

            @Override
            public Iterator<Batch> batches() {
                return DataSet.of(COLUMNS, rows).batches();
            }

            @Override
            public long estimatedRows() {
                return rows.size();
            }

            @Override
            public void close() {
                closes.incrementAndGet();
            }
        };
    }

    /**
     * 按固定批大小产出批的数据集（行数非批大小整数倍时末批更短）
     *
     * @param totalRows 总行数
     * @param batchSize 批大小
     * @return 数据集
     */
    private static DataSet batchDataSet(int totalRows, int batchSize) {
        List<Row> rows = rows(totalRows);
        return new DataSet() {
            /**
             * 是否已迭代
             */
            private boolean iterated;

            @Override
            public List<ColumnSchema> columns() {
                return COLUMNS;
            }

            @Override
            public Iterator<Batch> batches() {
                if (iterated) {
                    throw new IllegalStateException("数据流数据集只能消费一次");
                }
                iterated = true;
                return new Iterator<>() {
                    /**
                     * 当前行偏移
                     */
                    private int offset;
                    /**
                     * 下一批批号
                     */
                    private long number;

                    @Override
                    public boolean hasNext() {
                        return offset < rows.size();
                    }

                    @Override
                    public Batch next() {
                        int end = Math.min(rows.size(), offset + batchSize);
                        Batch batch = new Batch(number++, rows.subList(offset, end));
                        offset = end;
                        return batch;
                    }
                };
            }

            @Override
            public void close() {
                // 无资源
            }
        };
    }

    private static List<Row> rows(int count) {
        List<Row> rows = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            rows.add(new Row(new Object[]{i}));
        }
        return rows;
    }

    private static List<Integer> readIds(DataSet dataSet) {
        return drainIds(BatchIterators.toRows(dataSet));
    }

    private static List<Integer> drainIds(Iterator<Row> iterator) {
        List<Integer> ids = new ArrayList<>();
        while (iterator.hasNext()) {
            ids.add((Integer) iterator.next().values()[0]);
        }
        return ids;
    }
}

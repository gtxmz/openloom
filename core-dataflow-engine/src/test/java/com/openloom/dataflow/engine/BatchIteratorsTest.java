package com.openloom.dataflow.engine;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 批迭代工具测试：内存切批、空集、惰性拆行、批内变换、一次性消费。
 *
 * @since 0.0.1
 */
class BatchIteratorsTest {

    private static final List<ColumnSchema> COLUMNS = List.of(ColumnSchema.of("id"));

    @Test
    void ofSlicesRowsIntoDefaultBatches() {
        List<Batch> batches = new ArrayList<>();
        DataSet.of(COLUMNS, rows(501)).batches().forEachRemaining(batches::add);

        assertEquals(2, batches.size());
        assertEquals(0, batches.get(0).number());
        assertEquals(500, batches.get(0).size());
        assertEquals(1, batches.get(1).number());
        assertEquals(1, batches.get(1).size());
    }

    @Test
    void emptyDataSetYieldsNoBatch() {
        assertFalse(DataSet.of(COLUMNS, List.of()).batches().hasNext());
        assertFalse(DataSet.empty(COLUMNS).batches().hasNext());
    }

    @Test
    void toRowsReadsLazilyAndSpansBatches() {
        AtomicInteger batchesPulled = new AtomicInteger();
        Iterator<Batch> source = new Iterator<>() {
            /**
             * 下一批序号
             */
            private int next;

            @Override
            public boolean hasNext() {
                return next < 2;
            }

            @Override
            public Batch next() {
                batchesPulled.incrementAndGet();
                int index = next++;
                return new Batch(index, List.of(
                        new Row(new Object[]{index * 2}),
                        new Row(new Object[]{index * 2 + 1})));
            }
        };
        Iterator<Row> rows = BatchIterators.toRows(source);

        assertEquals(0, batchesPulled.get());
        assertEquals(0, rows.next().get(0));
        assertEquals(1, batchesPulled.get());
        assertEquals(1, rows.next().get(0));
        assertEquals(2, rows.next().get(0));
        assertEquals(2, batchesPulled.get());
        assertEquals(3, rows.next().get(0));
        assertFalse(rows.hasNext());
    }

    @Test
    void transformKeepsBatchNumberAndDropsEmptyBatch() {
        List<Batch> input = List.of(new Batch(7, List.of(
                new Row(new Object[]{1}), new Row(new Object[]{2}))));

        Iterator<Batch> kept = BatchIterators.transform(input.iterator(), rows -> List.of(rows.get(0)));
        Batch batch = kept.next();
        assertEquals(7, batch.number());
        assertEquals(1, batch.size());
        assertFalse(kept.hasNext());

        Iterator<Batch> dropped = BatchIterators.transform(input.iterator(), rows -> List.of());
        assertFalse(dropped.hasNext());
    }

    @Test
    void dataSetCanOnlyBeConsumedOnce() {
        DataSet dataSet = DataSet.of(COLUMNS, rows(2));
        dataSet.batches();

        assertThrows(IllegalStateException.class, dataSet::batches);
    }

    /**
     * 造指定行数的单列行
     *
     * @param count 行数
     * @return 行清单
     */
    private static List<Row> rows(int count) {
        List<Row> rows = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            rows.add(new Row(new Object[]{i}));
        }
        return rows;
    }
}

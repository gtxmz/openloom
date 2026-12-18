package com.openloom.dataflow.engine;

import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.function.UnaryOperator;

/**
 * 批/行视图转换工具：把批惰性拆成行，或对批内行做变换。
 * <p>拆包只做批内下标推进，不构建中间集合；供行级语义节点（循环容器、写入、设置变量等）使用。</p>
 *
 * @since 0.0.1
 */
public final class BatchIterators {

    private BatchIterators() {
    }

    /**
     * 把数据集拆成行迭代器（一次性消费）
     *
     * @param dataSet 数据集
     * @return 行迭代器
     */
    public static Iterator<Row> toRows(DataSet dataSet) {
        return toRows(dataSet.batches());
    }

    /**
     * 把批迭代器拆成行迭代器
     *
     * @param batches 批迭代器
     * @return 行迭代器
     */
    public static Iterator<Row> toRows(Iterator<Batch> batches) {
        return new Iterator<>() {
            /**
             * 当前批
             */
            private Batch current;
            /**
             * 批内下标
             */
            private int index;
            /**
             * 是否已到末尾
             */
            private boolean finished;

            /**
             * 推进到下一个可读行（跳过空批）
             */
            private void advance() {
                while (!finished && (current == null || index >= current.size())) {
                    if (!batches.hasNext()) {
                        finished = true;
                        current = null;
                        return;
                    }
                    current = batches.next();
                    index = 0;
                }
            }

            @Override
            public boolean hasNext() {
                advance();
                return !finished && current != null && index < current.size();
            }

            @Override
            public Row next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                return current.rows().get(index++);
            }
        };
    }

    /**
     * 批内行变换：输入一批行、输出一批新行（长度可变，批号沿用输入批号；空结果批被跳过）
     *
     * @param batches 输入批迭代器
     * @param transform 批内行变换
     * @return 输出批迭代器
     */
    public static Iterator<Batch> transform(Iterator<Batch> batches, UnaryOperator<java.util.List<Row>> transform) {
        return new Iterator<>() {
            /**
             * 预取输出批
             */
            private Batch nextBatch;
            /**
             * 是否已到末尾
             */
            private boolean finished;

            /**
             * 推进到下一个非空输出批
             */
            private void advance() {
                while (!finished && nextBatch == null) {
                    if (!batches.hasNext()) {
                        finished = true;
                        return;
                    }
                    Batch input = batches.next();
                    java.util.List<Row> output = transform.apply(input.rows());
                    if (output != null && !output.isEmpty()) {
                        nextBatch = new Batch(input.number(), output);
                    }
                }
            }

            @Override
            public boolean hasNext() {
                advance();
                return nextBatch != null;
            }

            @Override
            public Batch next() {
                advance();
                if (nextBatch == null) {
                    throw new NoSuchElementException();
                }
                Batch batch = nextBatch;
                nextBatch = null;
                return batch;
            }
        };
    }
}

package com.openloom.dataflow.engine;

import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.function.UnaryOperator;

/**
 * 流式包装数据集：以函数包装上游批迭代器（批内过滤/映射/限行等），全程惰性，close 级联关闭上游。
 * <p>输入一批、输出一批：输出批号沿用输入批号，批内行数可增可减；空输出批被跳过。</p>
 *
 * @since 0.0.1
 */
public final class StreamDataSet implements DataSet {
    /**
     * 上游数据集
     */
    private final DataSet upstream;
    /**
     * 输出列结构
     */
    private final List<ColumnSchema> columns;
    /**
     * 批变换
     */
    private final UnaryOperator<Iterator<Batch>> transformer;
    /**
     * 预估行数（-1=未知）
     */
    private final long estimatedRows;
    /**
     * 是否已迭代
     */
    private boolean iterated;

    /**
     * 构造流式包装数据集
     *
     * @param upstream      上游数据集
     * @param columns       输出列结构
     * @param transformer   批变换
     * @param estimatedRows 预估行数
     */
    public StreamDataSet(DataSet upstream, List<ColumnSchema> columns,
                         UnaryOperator<Iterator<Batch>> transformer, long estimatedRows) {
        this.upstream = upstream;
        this.columns = columns;
        this.transformer = transformer;
        this.estimatedRows = estimatedRows;
    }

    /**
     * 包装上游数据集
     *
     * @param upstream    上游数据集
     * @param columns     输出列结构
     * @param transformer 批变换
     * @return 包装数据集（预估行数继承上游）
     */
    public static DataSet wrap(DataSet upstream, List<ColumnSchema> columns,
                               UnaryOperator<Iterator<Batch>> transformer) {
        return new StreamDataSet(upstream, columns, transformer, upstream.estimatedRows());
    }

    /**
     * 直接包装已取出的批迭代器（节点在 handle 内已消费部分上游批时使用，如限行跳过）
     *
     * @param upstream      上游数据集
     * @param columns       输出列结构
     * @param batches       批迭代器（只消费一次）
     * @param estimatedRows 预估行数
     * @return 包装数据集
     */
    public static DataSet of(DataSet upstream, List<ColumnSchema> columns, Iterator<Batch> batches,
                             long estimatedRows) {
        return new DataSet() {
            /**
             * 是否已迭代
             */
            private boolean iterated;

            @Override
            public List<ColumnSchema> columns() {
                return columns;
            }

            @Override
            public Iterator<Batch> batches() {
                if (iterated) {
                    throw new IllegalStateException("数据流数据集只能消费一次");
                }
                iterated = true;
                return batches;
            }

            @Override
            public long estimatedRows() {
                return estimatedRows;
            }

            @Override
            public long consumedRows() {
                return upstream.consumedRows();
            }

            @Override
            public void close() {
                upstream.close();
            }

            @Override
            public void releaseRows() {
                upstream.releaseRows();
            }
        };
    }

    @Override
    public List<ColumnSchema> columns() {
        return columns;
    }

    @Override
    public Iterator<Batch> batches() {
        if (iterated) {
            throw new IllegalStateException("数据流数据集只能消费一次");
        }
        iterated = true;
        Iterator<Batch> source = transformer.apply(upstream.batches());
        return new Iterator<>() {
            @Override
            public boolean hasNext() {
                return source.hasNext();
            }

            @Override
            public Batch next() {
                if (!source.hasNext()) {
                    throw new NoSuchElementException();
                }
                return source.next();
            }
        };
    }

    @Override
    public long estimatedRows() {
        return estimatedRows;
    }

    @Override
    public long consumedRows() {
        return upstream.consumedRows();
    }

    @Override
    public void close() {
        upstream.close();
    }

    @Override
    public void releaseRows() {
        upstream.releaseRows();
    }
}

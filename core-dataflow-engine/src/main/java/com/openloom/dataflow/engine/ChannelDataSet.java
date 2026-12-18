package com.openloom.dataflow.engine;

import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * 通道数据集：把连线通道 {@link EdgeChannel} 包装成 {@link DataSet}，使节点继续按"拉"的方式
 * 取批，实际从阻塞队列取数；{@link #close()} 等价于关闭本边（下游短路）。
 *
 * <p>这是推模型下节点实现与既有单测零改动的关键适配层：节点只看到 {@link DataSet} 契约。</p>
 *
 * @since 0.0.1
 */
public final class ChannelDataSet implements DataSet {

    /**
     * 边通道
     */
    private final EdgeChannel channel;
    /**
     * 是否已迭代（数据集只能消费一次）
     */
    private boolean iterated;

    /**
     * 构造通道数据集
     *
     * @param channel 边通道
     */
    public ChannelDataSet(EdgeChannel channel) {
        this.channel = channel;
    }

    /**
     * 列结构（阻塞等待上游发布；上游终态未发布时为空清单）
     *
     * @return 列结构
     */
    @Override
    public List<ColumnSchema> columns() {
        return channel.awaitColumns();
    }

    /**
     * 批迭代器（阻塞读取，只能消费一次）
     *
     * @return 批迭代器
     */
    @Override
    public Iterator<Batch> batches() {
        if (iterated) {
            throw new IllegalStateException("数据流数据集只能消费一次");
        }
        iterated = true;
        return new Iterator<>() {
            /**
             * 预取批
             */
            private Batch next;
            /**
             * 是否已到末尾
             */
            private boolean finished;

            /**
             * 预取下一批（EOS 时置结束）
             */
            private void advance() {
                if (next == null && !finished) {
                    next = channel.take();
                    if (next == null) {
                        finished = true;
                    }
                }
            }

            @Override
            public boolean hasNext() {
                advance();
                return next != null;
            }

            @Override
            public Batch next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                Batch batch = next;
                next = null;
                return batch;
            }
        };
    }

    /**
     * 已取出行数（下游实际消费口径）
     *
     * @return 行数
     */
    @Override
    public long consumedRows() {
        return channel.takenRows();
    }

    /**
     * 关闭本边（下游短路，通知上游丢弃后续数据）
     */
    @Override
    public void close() {
        channel.stop();
    }
}

package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * 广播数据集：把同一份上游数据同时提供给多个下游，各下游独立迭代、互不抢占游标。
 * <p>上游游标同一时刻只由“当前需要新批的下游线程”前进一批；已拉取但尚未被所有下游越过的批
 * 保留在共享滑窗中，最慢下游推进后立即丢弃。滑窗行数/字节达到物化预算上限时，拉取方等待
 * 最慢下游推进（整体按最慢分支背压）；等待超过阈值仍无进展则抛明确异常，避免下游调度滞后时
 * 线程池被等待线程占满而无法推进。单批超过预算时允许越界一次（否则批大小大于预算会自锁）。</p>
 * <p>生命周期：每个下游持有一个视图，视图读完或关闭即注销；全部视图关闭后关闭上游。</p>
 *
 * @since 0.0.1
 */
public final class BroadcastDataSet {

    /**
     * 默认等待阈值（毫秒）：滑窗已满且长时间无下游推进时放弃并报错
     */
    public static final long DEFAULT_WAIT_TIMEOUT_MILLIS = 60_000L;

    /**
     * 等待分片（毫秒）：兼顾取消/超时响应与唤醒开销
     */
    private static final long WAIT_SLICE_MILLIS = 200L;

    /**
     * 滑窗数组压缩阈值：头部空洞达到该值且占比过半时压缩
     */
    private static final int COMPACT_THRESHOLD = 256;

    /**
     * 上游数据集（真实游标，只允许单线程前进）
     */
    private final DataSet upstream;

    /**
     * 输出列结构（透传上游）
     */
    private final List<ColumnSchema> columns;

    /**
     * 物化预算（滑窗行数/字节上限）
     */
    private final MaterializeBudget budget;

    /**
     * 节点名称（异常定位）
     */
    private final String nodeName;

    /**
     * 取消检查（运行上下文）
     */
    private final BooleanSupplier canceled;

    /**
     * 视图总数（分支输出端口数）
     */
    private final int viewCount;

    /**
     * 等待超时（毫秒）
     */
    private final long waitTimeoutMillis;

    /**
     * 共享状态锁
     */
    private final Object lock = new Object();

    /**
     * 滑窗：仅保存尚未被所有下游越过的批；head 之前为已丢弃槽位
     */
    private final List<Batch> window = new ArrayList<>();

    /**
     * 滑窗内各槽批的估算字节数（与 {@link #window} 平行，丢弃或压缩时同步）
     */
    private final List<Long> slotBytes = new ArrayList<>();

    /**
     * 滑窗头部已丢弃槽位数
     */
    private int head;

    /**
     * 滑窗内有效行数
     */
    private long windowRows;

    /**
     * 滑窗内有效批的估算字节数
     */
    private long windowBytes;

    /**
     * 已拉取批数（下一个待分配的全局批序号）
     */
    private long pulledBatches;

    /**
     * 已拉取行数（视图 consumedRows 口径）
     */
    private long pulledRows;

    /**
     * 上游批迭代器（惰性创建，仅拉取线程访问）
     */
    private Iterator<Batch> source;

    /**
     * 上游迭代器是否已创建
     */
    private boolean sourceOpened;

    /**
     * 上游是否已耗尽
     */
    private boolean exhausted;

    /**
     * 是否有线程正在锁外拉取批
     */
    private boolean pulling;

    /**
     * 是否已整体关闭（上游已或即将关闭）
     */
    private boolean closed;

    /**
     * 上游拉取失败（传播给所有视图）
     */
    private RuntimeException failure;

    /**
     * 最近一次拉取/消费时间（超时判定基准）
     */
    private long lastProgressMillis = System.currentTimeMillis();

    /**
     * 已注册且未完成的下游视图
     */
    private final Set<View> activeViews = new LinkedHashSet<>();

    /**
     * 已注册视图数（只增不减，用于判断“会注册的视图是否都已注册”）
     */
    private int registeredViews;

    /**
     * 已关闭视图数（视图关闭是幂等的，达到 viewCount 时关闭上游）
     */
    private int closedViews;

    /**
     * 尚未注册且尚未关闭的视图数：大于 0 时后续仍可能有消费者接入，
     * 滑窗不能丢弃任何已拉取批（迟到消费者必须能从头读取）
     */
    private int pending;

    /**
     * 构造广播数据集
     *
     * @param upstream          上游数据集
     * @param budget            物化预算（滑窗上限）
     * @param nodeName          节点名称（异常定位）
     * @param canceled          取消检查（可空）
     * @param viewCount         视图总数（分支输出端口数）
     * @param waitTimeoutMillis 等待超时（毫秒，非正数取默认值）
     */
    public BroadcastDataSet(DataSet upstream, MaterializeBudget budget, String nodeName,
                            BooleanSupplier canceled, int viewCount, long waitTimeoutMillis) {
        this.upstream = upstream;
        this.columns = upstream.columns();
        this.budget = budget == null ? MaterializeBudget.DEFAULT : budget;
        this.nodeName = nodeName == null || nodeName.isBlank() ? "分支" : nodeName;
        this.canceled = canceled == null ? () -> false : canceled;
        this.viewCount = Math.max(1, viewCount);
        this.pending = this.viewCount;
        this.waitTimeoutMillis = waitTimeoutMillis > 0 ? waitTimeoutMillis : DEFAULT_WAIT_TIMEOUT_MILLIS;
    }

    /**
     * 创建一个下游视图（每个输出端口调用一次）
     *
     * @return 独立迭代的下游数据集
     */
    public DataSet view() {
        return new View();
    }

    /**
     * 注册视图（首次取批迭代器时调用）
     *
     * @param view 视图
     */
    private void register(View view) {
        synchronized (lock) {
            if (closed || view.closedView) {
                return;
            }
            if (view.pendingSlot) {
                view.pendingSlot = false;
                pending--;
            }
            view.registered = true;
            registeredViews++;
            activeViews.add(view);
            lock.notifyAll();
        }
    }

    /**
     * 视图取下一批（无更多批返回 null）
     *
     * @param view 视图
     * @return 下一批
     */
    private Batch pullBatch(View view) {
        while (true) {
            Batch ready = null;
            boolean doPull = false;
            boolean needClose = false;
            boolean noMore = false;
            synchronized (lock) {
                if (canceled.getAsBoolean()) {
                    throw new BusinessException("节点[" + nodeName + "]运行已取消，分支数据流中止");
                }
                if (failure != null) {
                    throw failure;
                }
                if (view.position < pulledBatches) {
                    ready = takeLocked(view);
                } else if (exhausted || closed) {
                    needClose = completeLocked(view);
                    noMore = true;
                } else if (pulling || windowFullLocked()) {
                    awaitProgressLocked();
                } else {
                    pulling = true;
                    doPull = true;
                }
            }
            if (needClose) {
                closeUpstream();
            }
            if (ready != null) {
                return ready;
            }
            if (noMore) {
                return null;
            }
            if (doPull) {
                pullOneBatch();
            }
        }
    }

    /**
     * 取走视图当前批并推进进度（调用方须持锁且确认有可用批）
     *
     * @param view 视图
     * @return 批
     */
    private Batch takeLocked(View view) {
        long base = baseLocked();
        Batch batch = window.get(head + (int) (view.position - base));
        view.position++;
        lastProgressMillis = System.currentTimeMillis();
        dropBeforeLocked(minPositionLocked());
        lock.notifyAll();
        return batch;
    }

    /**
     * 标记视图完成（读到末尾或上游关闭）
     *
     * @param view 视图
     * @return 是否需要关闭上游
     */
    private boolean completeLocked(View view) {
        if (view.completed) {
            return false;
        }
        view.completed = true;
        view.registered = false;
        activeViews.remove(view);
        // 慢视图完成后立即释放其已越过的批，避免快视图在 windowFull 上等到超时
        dropBeforeLocked(minPositionLocked());
        boolean needClose = false;
        if (activeViews.isEmpty() && pending == 0) {
            needClose = shutdownLocked();
        }
        lock.notifyAll();
        return needClose;
    }

    /**
     * 锁外拉取一批并写回共享状态
     */
    private void pullOneBatch() {
        Batch batch = null;
        boolean has = false;
        Throwable error = null;
        try {
            if (!sourceOpened) {
                source = upstream.batches();
                sourceOpened = true;
            }
            has = source.hasNext();
            if (has) {
                batch = source.next();
            }
        } catch (Throwable e) {
            error = e;
        }
        boolean needClose = false;
        synchronized (lock) {
            pulling = false;
            if (error != null) {
                failure = new BusinessException("节点[" + nodeName + "]读取上游数据失败："
                        + (error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage()));
                needClose = shutdownLocked();
            } else if (!has) {
                exhausted = true;
            } else {
                long bytes = 0;
                for (Row row : batch.rows()) {
                    bytes += MaterializeBudget.estimateBytes(row);
                }
                window.add(batch);
                slotBytes.add(bytes);
                windowRows += batch.size();
                windowBytes += bytes;
                pulledBatches++;
                pulledRows += batch.size();
            }
            lastProgressMillis = System.currentTimeMillis();
            lock.notifyAll();
        }
        if (needClose) {
            closeUpstream();
        }
    }

    /**
     * 等待下游推进（可取消、带超时）
     */
    private void awaitProgressLocked() {
        long waited = System.currentTimeMillis() - lastProgressMillis;
        if (waited >= waitTimeoutMillis) {
            throw new BusinessException("节点[" + nodeName + "]的分支下游消费滞后：滑窗已满且超过 "
                    + (waitTimeoutMillis / 1000) + " 秒无下游推进；请检查分支下游是否存在长时间阻塞的节点");
        }
        try {
            lock.wait(Math.min(WAIT_SLICE_MILLIS, waitTimeoutMillis - waited));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException("节点[" + nodeName + "]的分支数据等待被中断");
        }
    }

    /**
     * 丢弃最慢下游已越过的批
     *
     * @param minPosition 所有活跃下游的最小已消费批序号
     */
    private void dropBeforeLocked(long minPosition) {
        long cursor = baseLocked();
        while (head < window.size() && cursor < minPosition) {
            windowRows -= window.get(head).size();
            windowBytes -= slotBytes.get(head);
            window.set(head, null);
            slotBytes.set(head, 0L);
            head++;
            cursor++;
        }
        if (head >= COMPACT_THRESHOLD && head * 2 >= window.size()) {
            window.subList(0, head).clear();
            slotBytes.subList(0, head).clear();
            head = 0;
        }
    }

    /**
     * 所有活跃下游的最小已消费批序号（无活跃下游时取已拉取批数）；
     * 仍有未注册视图时按 0 计，保证迟到消费者能从头读取
     *
     * @return 最小批序号
     */
    private long minPositionLocked() {
        long min = Long.MAX_VALUE;
        for (View view : activeViews) {
            min = Math.min(min, view.position);
        }
        if (pending > 0) {
            min = 0;
        }
        return min == Long.MAX_VALUE ? pulledBatches : min;
    }

    /**
     * 滑窗有效首批（head 处）对应的全局批序号
     *
     * @return 全局批序号
     */
    private long baseLocked() {
        return pulledBatches - (window.size() - head);
    }

    /**
     * 滑窗是否已达到预算上限（至少保留一批；允许单批越界，避免批大于预算时自锁）
     *
     * @return 达到返回 true
     */
    private boolean windowFullLocked() {
        return window.size() - head > 0 && (windowRows >= budget.maxRows() || windowBytes >= budget.maxBytes());
    }

    /**
     * 标记整体关闭并清空滑窗
     *
     * @return 是否为本次首次关闭（需要调用方锁外关闭上游）
     */
    private boolean shutdownLocked() {
        if (closed) {
            return false;
        }
        closed = true;
        window.clear();
        slotBytes.clear();
        head = 0;
        windowRows = 0;
        windowBytes = 0;
        return true;
    }

    /**
     * 关闭真实上游（只在首次关闭时调用）
     */
    private void closeUpstream() {
        try {
            upstream.close();
        } catch (Exception ignored) {
            // 释放失败不影响收尾
        }
    }

    /**
     * 下游视图：独立读位 + 一次性批迭代
     */
    private final class View implements DataSet {

        /**
         * 已消费的批序号（全局）
         */
        private long position;

        /**
         * 是否已注册为活跃视图
         */
        private boolean registered;

        /**
         * 是否已读完
         */
        private boolean completed;

        /**
         * 批迭代器是否已取出（数据集只能消费一次）
         */
        private boolean iterated;

        /**
         * 视图是否已关闭
         */
        private boolean closedView;

        /**
         * 该视图是否仍占用“待接入”名额（首次注册或关闭时释放一次）
         */
        private boolean pendingSlot = true;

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
            register(this);
            return new Iterator<>() {
                /**
                 * 预取批
                 */
                private Batch pending;

                /**
                 * 是否有预取批
                 */
                private boolean hasPending;

                /**
                 * 是否已到末尾
                 */
                private boolean finished;

                @Override
                public boolean hasNext() {
                    if (hasPending) {
                        return true;
                    }
                    if (finished) {
                        return false;
                    }
                    Batch batch = pullBatch(View.this);
                    if (batch == null) {
                        finished = true;
                        return false;
                    }
                    pending = batch;
                    hasPending = true;
                    return true;
                }

                @Override
                public Batch next() {
                    if (!hasNext()) {
                        throw new NoSuchElementException();
                    }
                    hasPending = false;
                    Batch batch = pending;
                    pending = null;
                    return batch;
                }
            };
        }

        @Override
        public long estimatedRows() {
            return -1;
        }

        @Override
        public long consumedRows() {
            synchronized (lock) {
                return pulledRows;
            }
        }

        @Override
        public void close() {
            boolean needClose = false;
            synchronized (lock) {
                if (closedView) {
                    return;
                }
                closedView = true;
                if (pendingSlot) {
                    pendingSlot = false;
                    pending--;
                }
                registered = false;
                activeViews.remove(this);
                closedViews++;
                dropBeforeLocked(minPositionLocked());
                if (closedViews >= viewCount || (activeViews.isEmpty() && pending == 0)) {
                    needClose = shutdownLocked();
                }
                lock.notifyAll();
            }
            if (needClose) {
                closeUpstream();
            }
        }
    }
}

package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * 连线通道：推模型下节点之间的边载体。上游节点把批 {@link #offer(Batch)} 入有界队列，
 * 下游节点经 {@link ChannelDataSet} 按批阻塞取出；队列满时阻塞上游，实现最慢下游背压。
 *
 * <p>状态机：OPEN → FINISHED（上游正常结束）/ SKIPPED（上游跳过）/ STOPPED（下游短路）/
 * ABORTED（上游异常或预算超限）。终态后唤醒全部等待方；ABORTED 时等待方抛出 {@link BusinessException}
 * 传递失败原因。</p>
 *
 * <p>线程安全：所有公开方法以本对象为监视器同步；阻塞等待按 200ms 切片轮询取消标志，
 * 保证取消、停止与异常能及时唤醒阻塞方。</p>
 *
 * @since 0.0.1
 */
public final class EdgeChannel {

    /**
     * 等待切片（毫秒）：阻塞等待按片轮询取消标志与状态变化
     */
    private static final long WAIT_SLICE_MILLIS = 200L;

    /**
     * 默认队列容量（批）
     */
    public static final int DEFAULT_CAPACITY = 4;

    /**
     * 通道状态
     */
    private enum State {
        /**
         * 开放：可持续推送与读取
         */
        OPEN,
        /**
         * 上游正常结束（已推完全部批）
         */
        FINISHED,
        /**
         * 上游跳过（下游视为空流）
         */
        SKIPPED,
        /**
         * 下游短路（已停止读取，队列清空）
         */
        STOPPED,
        /**
         * 上游异常或预算超限（毒丸，等待方抛出失败）
         */
        ABORTED
    }

    /**
     * 连线ID（异常与日志定位）
     */
    private final String edgeId;
    /**
     * 队列容量（批）
     */
    private final int capacity;
    /**
     * 是否 SPOOL 模式（无界缓存 + 物化预算记账，用于同源多端口直连同一目标）
     */
    private final boolean spool;
    /**
     * 物化预算（SPOOL 记账；非 SPOOL 未使用）
     */
    private final MaterializeBudget budget;
    /**
     * 取消标志（运行上下文提供，可空）
     */
    private final BooleanSupplier canceled;
    /**
     * 停滞告警阈值（毫秒，非正数关闭）
     */
    private final long stallMillis;
    /**
     * 停滞告警回调（可空）
     */
    private final Consumer<String> stallHandler;

    /**
     * 待取批队列
     */
    private final Deque<Batch> queue = new ArrayDeque<>();
    /**
     * 当前状态
     */
    private State state = State.OPEN;
    /**
     * 失败原因（ABORTED 时非空，可空）
     */
    private Throwable failure;
    /**
     * 列结构（上游发布前为空）
     */
    private List<ColumnSchema> columns;
    /**
     * 累计推送行数
     */
    private long offeredRows;
    /**
     * 累计取出行数
     */
    private long takenRows;
    /**
     * SPOOL 缓存行数（记账）
     */
    private long spoolRows;
    /**
     * SPOOL 缓存字节数（记账）
     */
    private long spoolBytes;
    /**
     * SPOOL 批级字节记账（推送时算一次，取出时按批扣除；必须按引用比较，Batch 为 record 默认哈希会深扫行）
     */
    private final Map<Batch, Long> spoolBytesByBatch = new IdentityHashMap<>();
    /**
     * 最近一次有进展的时间（推送或取出，停滞告警用）
     */
    private long lastProgressMillis = System.currentTimeMillis();
    /**
     * 最近一次停滞告警的时间（告警节流用）
     */
    private long lastStallNotifyMillis;

    /**
     * 构造通道
     *
     * @param edgeId       连线ID
     * @param capacity     队列容量（批，非正数回退默认值）
     * @param spool        是否 SPOOL 模式
     * @param budget       物化预算（SPOOL 记账，可空取默认）
     * @param canceled     取消标志（可空）
     * @param stallMillis  停滞告警阈值（毫秒，非正数关闭）
     * @param stallHandler 停滞告警回调（可空）
     */
    public EdgeChannel(String edgeId, int capacity, boolean spool, MaterializeBudget budget,
                       BooleanSupplier canceled, long stallMillis, Consumer<String> stallHandler) {
        this.edgeId = edgeId;
        this.capacity = capacity > 0 ? capacity : DEFAULT_CAPACITY;
        this.spool = spool;
        this.budget = budget == null ? MaterializeBudget.DEFAULT : budget;
        this.canceled = canceled;
        this.stallMillis = stallMillis;
        this.stallHandler = stallHandler;
    }

    /**
     * 构造默认通道（有界容量、非 SPOOL、无收敛告警）
     *
     * @param edgeId   连线ID
     * @param canceled 取消标志（可空）
     * @return 通道
     */
    public static EdgeChannel of(String edgeId, BooleanSupplier canceled) {
        return new EdgeChannel(edgeId, DEFAULT_CAPACITY, false, null, canceled, 0L, null);
    }

    /**
     * 连线ID
     *
     * @return 连线ID
     */
    public String edgeId() {
        return edgeId;
    }

    /**
     * 发布列结构（上游节点首个出端口调用一次；幂等，后续调用忽略）
     *
     * @param columns 列结构（空值归一为空清单）
     */
    public void publishColumns(List<ColumnSchema> columns) {
        synchronized (this) {
            if (this.columns != null) {
                return;
            }
            this.columns = columns == null ? List.of() : List.copyOf(columns);
            notifyAll();
        }
    }

    /**
     * 等待列结构发布（下游节点取列时调用；上游终态仍未发布时返回空清单）
     *
     * @return 列结构
     * @throws BusinessException 已取消或上游异常终止
     */
    public List<ColumnSchema> awaitColumns() {
        synchronized (this) {
            while (columns == null) {
                if (state == State.ABORTED) {
                    throw abortedException();
                }
                if (state != State.OPEN) {
                    return List.of();
                }
                waitSlice();
            }
            return columns;
        }
    }

    /**
     * 推送一批到通道（队列满时阻塞等待下游取走；下游停止后丢弃并返回 false）
     *
     * @param batch 批
     * @return true=已推送；false=边已终止（下游停止或上游结束）
     * @throws BusinessException 已取消、上游异常或 SPOOL 超预算
     */
    public boolean offer(Batch batch) {
        if (batch == null || batch.size() == 0) {
            synchronized (this) {
                return state == State.OPEN;
            }
        }
        synchronized (this) {
            while (true) {
                if (state == State.ABORTED) {
                    throw abortedException();
                }
                if (state != State.OPEN) {
                    return false;
                }
                if (spool) {
                    return spoolOffer(batch);
                }
                if (queue.size() < capacity) {
                    queue.addLast(batch);
                    offeredRows += batch.size();
                    touch();
                    notifyAll();
                    return true;
                }
                waitSlice();
            }
        }
    }

    /**
     * 取出一批（无数据时阻塞；到达终态且无数据返回 null 表示 EOS）
     *
     * @return 批；null=流已结束
     * @throws BusinessException 已取消或上游异常终止
     */
    public Batch take() {
        synchronized (this) {
            while (true) {
                if (!queue.isEmpty()) {
                    Batch batch = queue.removeFirst();
                    takenRows += batch.size();
                    if (spool) {
                        spoolRows -= batch.size();
                        Long bytes = spoolBytesByBatch.remove(batch);
                        spoolBytes -= bytes == null ? 0L : bytes;
                    }
                    touch();
                    notifyAll();
                    return batch;
                }
                if (state == State.ABORTED) {
                    throw abortedException();
                }
                if (state != State.OPEN) {
                    return null;
                }
                waitSlice();
            }
        }
    }

    /**
     * 等待首批到达或流终止（条件分支选路前调用）
     *
     * @return true=已有数据可读；false=流已终止且从未有数据
     * @throws BusinessException 已取消或上游异常终止
     */
    public boolean awaitReady() {
        synchronized (this) {
            while (queue.isEmpty()) {
                if (state == State.ABORTED) {
                    throw abortedException();
                }
                if (state != State.OPEN) {
                    return false;
                }
                waitSlice();
            }
            return true;
        }
    }

    /**
     * 上游正常结束（队列中剩余批仍可被读取）
     */
    public void finish() {
        terminate(State.FINISHED);
    }

    /**
     * 上游跳过（下游读取为空流）
     */
    public void finishSkipped() {
        terminate(State.SKIPPED);
    }

    /**
     * 下游短路关闭本边（清空队列，上游后续推送被丢弃）
     */
    public void stop() {
        synchronized (this) {
            if (state != State.OPEN) {
                return;
            }
            state = State.STOPPED;
            queue.clear();
            spoolRows = 0;
            spoolBytes = 0;
            spoolBytesByBatch.clear();
            notifyAll();
        }
    }

    /**
     * 上游异常终止（毒丸：等待方抛出失败原因，队列清空）
     *
     * @param failure 失败原因（可空）
     */
    public void abort(Throwable failure) {
        synchronized (this) {
            if (state != State.OPEN) {
                return;
            }
            state = State.ABORTED;
            this.failure = failure;
            queue.clear();
            spoolRows = 0;
            spoolBytes = 0;
            spoolBytesByBatch.clear();
            notifyAll();
        }
    }

    /**
     * 是否已终止（含正常结束/跳过/停止/异常）
     *
     * @return 已终止返回 true
     */
    public boolean isTerminal() {
        synchronized (this) {
            return state != State.OPEN;
        }
    }

    /**
     * 是否上游跳过
     *
     * @return 跳过返回 true
     */
    public boolean isSkipped() {
        synchronized (this) {
            return state == State.SKIPPED;
        }
    }

    /**
     * 是否上游异常终止
     *
     * @return 异常终止返回 true
     */
    public boolean isAborted() {
        synchronized (this) {
            return state == State.ABORTED;
        }
    }

    /**
     * 是否曾有批到达（条件分支区分空流与未消费）
     *
     * @return 曾推送过批返回 true
     */
    public boolean hasSeenData() {
        synchronized (this) {
            return offeredRows > 0;
        }
    }

    /**
     * 累计推送行数
     *
     * @return 行数
     */
    public long offeredRows() {
        synchronized (this) {
            return offeredRows;
        }
    }

    /**
     * 累计取出行数（下游实际消费口径）
     *
     * @return 行数
     */
    public long takenRows() {
        synchronized (this) {
            return takenRows;
        }
    }

    /**
     * 切换终止状态（仅 OPEN 时生效，重复调用忽略）
     *
     * @param terminal 目标终态
     */
    private void terminate(State terminal) {
        synchronized (this) {
            if (state != State.OPEN) {
                return;
            }
            state = terminal;
            notifyAll();
        }
    }

    /**
     * SPOOL 推送（无界缓存，按物化预算记账；超限转为异常终止）
     *
     * @param batch 批
     * @return true（已缓存）
     */
    private boolean spoolOffer(Batch batch) {
        long bytes = 0;
        for (Row row : batch.rows()) {
            bytes += MaterializeBudget.estimateBytes(row);
        }
        if (spoolRows + batch.size() > budget.maxRows() || spoolBytes + bytes > budget.maxBytes()) {
            abortForBudget();
        }
        queue.addLast(batch);
        spoolBytesByBatch.merge(batch, bytes, Long::sum);
        spoolRows += batch.size();
        spoolBytes += bytes;
        offeredRows += batch.size();
        touch();
        notifyAll();
        return true;
    }

    /**
     * SPOOL 超预算：置异常终止并抛出明确异常（不静默截断）
     */
    private void abortForBudget() {
        state = State.ABORTED;
        failure = new BusinessException("连线[" + edgeId + "]多路输入直连同一目标，需缓存全部数据，已超过平台上限 "
                + budget.maxRows() + " 行 / " + (budget.maxBytes() / (1024 * 1024)) + " MB；"
                + "请在目标节点前增加过滤或限行缩小数据范围");
        queue.clear();
        spoolRows = 0;
        spoolBytes = 0;
        spoolBytesByBatch.clear();
        notifyAll();
        throw abortedException();
    }

    /**
     * 阻塞等待一个切片：先检查取消标志与停滞告警，再等待状态变化
     *
     * @throws BusinessException 已取消
     */
    private void waitSlice() {
        if (canceled != null && canceled.getAsBoolean()) {
            throw new BusinessException("数据流运行已取消");
        }
        long now = System.currentTimeMillis();
        if (stallMillis > 0 && stallHandler != null
                && now - lastProgressMillis >= stallMillis
                && now - lastStallNotifyMillis >= stallMillis) {
            lastStallNotifyMillis = now;
            stallHandler.accept("连线[" + edgeId + "]下游停滞超过 " + (stallMillis / 1000) + " 秒，上游等待中");
        }
        try {
            wait(WAIT_SLICE_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException("数据流运行已取消");
        }
    }

    /**
     * 记录进展时间（推送或取出）
     */
    private void touch() {
        lastProgressMillis = System.currentTimeMillis();
    }

    /**
     * 构造异常终止的异常（调用方须持锁）
     *
     * @return 异常
     */
    private BusinessException abortedException() {
        if (failure instanceof BusinessException business) {
            return business;
        }
        String text = failure == null ? "上游异常终止" : failureText(failure);
        return new BusinessException("连线[" + edgeId + "]上游节点执行失败: " + text);
    }

    /**
     * 异常文本（空消息兜底类名）
     *
     * @param e 异常
     * @return 可展示文本
     */
    private static String failureText(Throwable e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }
}

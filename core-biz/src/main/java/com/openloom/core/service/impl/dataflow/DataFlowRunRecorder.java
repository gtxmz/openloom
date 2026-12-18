package com.openloom.core.service.impl.dataflow;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.utils.JsonUtils;
import com.openloom.dataflow.engine.DataFlowRunListener;
import com.openloom.dataflow.engine.DfNodeSpec;
import com.openloom.dataflow.engine.NodeRunState;
import com.openloom.dataflow.spi.DfLogLevelEnum;
import com.openloom.dataflow.spi.DfNodeRunStatusEnum;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.domain.dataflow.SysDataFlowRunEntity;
import com.openloom.core.domain.dataflow.SysDataFlowRunLogEntity;
import com.openloom.core.domain.dataflow.SysDataFlowRunNodeEntity;
import com.openloom.core.kernel.security.LoginType;
import com.openloom.core.kernel.security.UserInfo;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * 数据处理流运行中落库器：把引擎回调增量写入运行实例/节点记录/日志表，供运行监控页实时展示。
 *
 * <p>落库按「批」而非按「事件」组织：节点线程只把事件放进 run 级缓冲（日志 / 节点状态合并表 /
 * 运行行合并补丁），单个虚拟线程在日志满 {@value #LOG_BATCH_SIZE} 条、距上次写出满
 * {@value #DRAIN_INTERVAL_MILLIS} 毫秒或被 {@link #flush()} 催促时统一写出——日志合并为一次批量
 * INSERT，节点开始/终态按 (runId,nodeId) 合并为一次 UPDATE，心跳、当前节点与变量快照合并为一次
 * 运行行 UPDATE 并按 {@value #HEARTBEAT_MIN_INTERVAL_MILLIS} 毫秒降频，把 SQL 次数从「事件数」降到
 * 「批次数」。</p>
 * <p>事件按「状态」与「日志」两类对待：状态类事件（运行行、节点行、节点终态、当前节点、变量快照、心跳）
 * 进入锁内的无界合并缓冲——缓冲不设容量上限、不做 offer 丢弃，且同一节点只合并保留最后一个状态，
 * 因此节点终态不会因日志洪峰或队列满而丢失；只有日志事件受 {@value #MAX_LOGS} 条数上限约束，超出部分
 * 丢弃并计数（{@link #droppedLogs()}），关闭时告警，不改变业务成功/失败状态。</p>
 * <p>写出顺序固定为「运行行 → 节点行 → 节点状态 UPDATE → 日志」，且运行行与节点行来自同一缓冲快照：
 * {@link #insertRunRow} 在引擎启动前入队，首批含节点行的快照必然同时携带运行行，故节点行一定晚于运行行落库。</p>
 * <p>运行结束须调用 {@link #flush()} 排空、{@link #close()} 收尾。{@link #close()} 不用线程中断收尾：
 * 关闭后消费者把缓冲写尽自然退出，只按关闭等待常量（默认 10 秒）有界等待，超时告警
 * 「运行记录不完整」而不再丢弃剩余写库任务。</p>
 *
 * @since 0.0.1
 */
@XSlf4j
public class DataFlowRunRecorder implements DataFlowRunListener {
    /**
     * 单次运行日志条数上限（超出后写一条截断提示并停止写入）
     */
    private static final int MAX_LOGS = 2000;
    /**
     * 日志批量写出阈值（条）：达到即立刻落库，不等周期
     */
    private static final int LOG_BATCH_SIZE = 200;
    /**
     * 单批 INSERT 的最大行数（日志一次最多提交这么多行）
     */
    private static final int LOG_CHUNK_SIZE = 200;
    /**
     * 写出周期（毫秒）：缓冲不足阈值时最多等待这么久再落库，兼顾实时性与往返次数
     */
    private static final long DRAIN_INTERVAL_MILLIS = 200L;
    /**
     * 心跳写库最小间隔（毫秒）：心跳事件降频，运行行更新不与节点事件同频
     */
    private static final long HEARTBEAT_MIN_INTERVAL_MILLIS = 5_000L;
    /**
     * 变量集合值保留行数上限
     */
    private static final int MAX_ARRAY_ROWS = 100;
    /**
     * 单值字符串直接持有的最大字符数（超出替换为截断标记，不再逐值序列化判大小）
     */
    private static final int MAX_VALUE_CHARS = 8 * 1024;
    /**
     * 变量快照整包上限（字节），超出逐级收缩
     */
    private static final int MAX_VARS_BYTES = 256 * 1024;
    /**
     * 收缩模式下单个值摘要长度（字符）
     */
    private static final int SHRUNK_SUMMARY_CHARS = 500;
    /**
     * 单条日志正文长度上限（字符）
     */
    private static final int MAX_LOG_CHARS = 4000;
    /**
     * 排空等待上限（毫秒，默认 10 秒）：可用系统属性 openloom.dataflow.recorder.flushTimeoutMillis 覆盖
     */
    private static final long FLUSH_TIMEOUT_MILLIS = millisProperty(
            "openloom.dataflow.recorder.flushTimeoutMillis", 10_000L);
    /**
     * 关闭时等待消费者写尽缓冲的上限（毫秒，默认 10 秒）：超时只告警不再中断线程，
     * 避免中断把队列里剩余的节点终态与日志一起丢掉；可用系统属性
     * openloom.dataflow.recorder.closeTimeoutMillis 覆盖
     */
    private static final long CLOSE_DRAIN_TIMEOUT_MILLIS = millisProperty(
            "openloom.dataflow.recorder.closeTimeoutMillis", 10_000L);

    private final EasyEntityQuery db;
    private final Long runId;
    private final Long compId;
    /**
     * 触发操作人ID（异步写线程回填登录身份）
     */
    private final Long operatorId;
    /**
     * 触发用户信息（异步写线程回填登录身份）
     */
    private final UserInfo userInfo;
    /**
     * 节点ID → 节点级记录ID（onPlan 预插后填充，事件用）
     */
    private final Map<String, Long> nodeRowIds = new ConcurrentHashMap<>();
    /**
     * 实际走通连线ID（结束时由运行服务统一写入运行实例）
     */
    private final Set<String> activeEdges = ConcurrentHashMap.newKeySet();
    /**
     * 缓冲锁：所有待写缓冲与写入代次都在锁内读写，DB 往返一律在锁外执行
     */
    private final Object lock = new Object();
    /**
     * 待插入的运行行（须先于节点行落库）
     */
    private SysDataFlowRunEntity pendingRunRow;
    /**
     * 待插入的节点行（onPlan 一次构造完毕）
     */
    private final List<SysDataFlowRunNodeEntity> pendingNodeRows = new ArrayList<>();
    /**
     * 待写日志（按 run 聚合，达到 {@value #LOG_BATCH_SIZE} 或周期到即整批落库）
     */
    private final List<SysDataFlowRunLogEntity> pendingLogs = new ArrayList<>();
    /**
     * 待写节点状态：按节点ID合并（开始/终态合并为一次 UPDATE）
     */
    private final Map<String, NodeStatePatch> pendingNodeStates = new LinkedHashMap<>();
    /**
     * 待写变量快照（浅拷贝，按最后事件合并）
     */
    private Map<String, Object> pendingVars;
    /**
     * 待写当前节点ID
     */
    private String pendingCurrentNodeId;
    /**
     * 待写当前节点名称
     */
    private String pendingCurrentNodeName;
    /**
     * 最近一次事件携带的心跳时刻
     */
    private LocalDateTime pendingHeartbeatAt;
    /**
     * 是否被 flush 催促立即写出
     */
    private boolean flushRequested;
    /**
     * 入队代次（每次有新事件自增，flush 按此判定是否已全部落库）
     */
    private long enqueuedSeq;
    /**
     * 已落库代次
     */
    private volatile long writtenSeq;
    /**
     * 上次写出时刻（毫秒）
     */
    private long lastDrainAt = System.currentTimeMillis();
    /**
     * 消费者线程（懒启动）
     */
    private volatile Thread worker;
    /**
     * 是否已关闭
     */
    private volatile boolean closed;
    /**
     * 已受理日志条数（跨线程计数，用于条数上限判定）
     */
    private final AtomicInteger logCount = new AtomicInteger();
    /**
     * 因条数上限被丢弃的日志条数（运行收尾告警用；日志可丢，状态事件不可丢）
     */
    private final AtomicLong droppedLogs = new AtomicLong();
    /**
     * 运行行异步写入失败标志（运行收尾检查后告警）
     */
    private final AtomicBoolean runRowFailed = new AtomicBoolean(false);
    /**
     * 上次心跳落库时刻（毫秒，仅消费者线程访问）
     */
    private long lastHeartbeatWrittenAt;
    /**
     * 不可变值键级序列化缓存：值引用未变时复用上次 JSON 片段，避免大变量流每次回调整包重复序列化
     * （集合/对象可能被就地修改，不缓存，始终重新序列化）
     */
    private final Map<String, Object> lastImmutableValues = new HashMap<>();
    private final Map<String, String> immutableValueJson = new HashMap<>();

    /**
     * 构造落库器
     *
     * @param db     数据访问入口
     * @param runId  运行实例ID
     * @param compId 公司/租户ID（日志表按租户隔离）
     */
    public DataFlowRunRecorder(EasyEntityQuery db, Long runId, Long compId) {
        this.db = db;
        this.runId = runId;
        this.compId = compId;
        Long loginId = null;
        UserInfo info = null;
        try {
            loginId = AuthSupport.getLoginId();
        } catch (Exception ignored) {
            // 无登录态（内部触发）时为空
        }
        try {
            info = AuthSupport.getUserInfo();
        } catch (Exception ignored) {
            // 容器未就绪时为空
        }
        this.operatorId = loginId;
        this.userInfo = info;
    }

    @Override
    public void onPlan(List<List<DfNodeSpec>> layers) {
        var rows = new ArrayList<SysDataFlowRunNodeEntity>();
        int seq = 0;
        for (List<DfNodeSpec> layer : layers) {
            var nodes = new ArrayList<>(layer);
            // 与引擎执行序号同规则：层内按节点ID排序
            nodes.sort(Comparator.comparing(DfNodeSpec::getId));
            for (DfNodeSpec node : nodes) {
                seq++;
                var row = new SysDataFlowRunNodeEntity();
                row.setId(IdUtils.getId());
                row.setRunId(runId);
                row.setNodeId(node.getId());
                row.setNodeType(node.getType());
                row.setNodeName(node.getName());
                row.setSeq(seq);
                row.setStatus(DfNodeRunStatusEnum.PENDING);
                row.setAttempt(0);
                rows.add(row);
                nodeRowIds.put(node.getId(), row.getId());
            }
        }
        var at = LocalDateTime.now();
        int total = rows.size();
        synchronized (lock) {
            if (closed) {
                warnClosedStateEvent("onPlan", null);
                return;
            }
            pendingNodeRows.addAll(rows);
            pendingHeartbeatAt = at;
            addLogLocked(null, null, DfLogLevelEnum.INFO, "开始执行，共 " + total + " 个可执行节点", at);
            signalLocked();
        }
    }

    @Override
    public void onNodeStart(String nodeId, String nodeName, String nodeType, int seq) {
        var at = LocalDateTime.now();
        synchronized (lock) {
            if (closed) {
                warnClosedStateEvent("onNodeStart", nodeId);
                return;
            }
            // 开始事件与紧随其后的终态在同一个缓冲窗口内合并为一次 UPDATE
            pendingNodeStates.put(nodeId, new NodeStatePatch(nodeRowIds.get(nodeId), nodeId, seq, nodeName,
                    DfNodeRunStatusEnum.RUNNING, at, null, null, null, null, null, null, null));
            pendingCurrentNodeId = nodeId;
            pendingCurrentNodeName = nodeName;
            pendingHeartbeatAt = at;
            addLogLocked(nodeId, nodeName, DfLogLevelEnum.INFO, "开始执行【" + nodeName + "】", at);
            signalLocked();
        }
    }

    @Override
    public void onNodeState(NodeRunState state) {
        var at = LocalDateTime.now();
        synchronized (lock) {
            if (closed) {
                warnClosedStateEvent("onNodeState", state.nodeId());
                return;
            }
            // 同一节点只保留最后一个状态，周期写出时一次 UPDATE 落最终态
            pendingNodeStates.put(state.nodeId(), new NodeStatePatch(nodeRowIds.get(state.nodeId()),
                    state.nodeId(), state.seq(), state.nodeName(), state.status(), state.startedAt(),
                    state.endedAt(), state.durationMs(),
                    state.rowsIn() < 0 ? null : state.rowsIn(), state.rowsOut() < 0 ? null : state.rowsOut(),
                    state.attempt(), state.errorMessage(), state.samplePayloadId()));
            pendingHeartbeatAt = at;
            switch (state.status()) {
                case SUCCESS -> addLogLocked(state.nodeId(), state.nodeName(), DfLogLevelEnum.INFO,
                        "执行成功" + (state.rowsOut() >= 0 ? "（输出 " + state.rowsOut() + " 行）" : "")
                                + (state.durationMs() == null ? "" : "，耗时 " + state.durationMs() + "ms"), at);
                case FAILED -> addLogLocked(state.nodeId(), state.nodeName(), DfLogLevelEnum.ERROR,
                        "执行失败：" + (state.errorMessage() == null ? "未知错误" : state.errorMessage()), at);
                case SKIPPED -> addLogLocked(state.nodeId(), state.nodeName(), DfLogLevelEnum.WARN,
                        "跳过：" + (state.errorMessage() == null ? "未执行" : state.errorMessage()), at);
                default -> {
                }
            }
            signalLocked();
        }
    }

    @Override
    public void onEdgeActivated(String edgeId) {
        if (edgeId != null) {
            activeEdges.add(edgeId);
        }
    }

    @Override
    public void onHeartbeat() {
        var at = LocalDateTime.now();
        synchronized (lock) {
            if (closed) {
                return;
            }
            // 心跳只更新待写状态，实际写库由消费者按最小间隔降频
            pendingHeartbeatAt = at;
            signalLocked();
        }
    }

    @Override
    public boolean cancelRequested() {
        try {
            // 取消状态由运行表承载（集群可见），本机与其它节点发起的取消同一口径；运行线程无会话租户，跳过租户过滤
            var row = db.queryable(SysDataFlowRunEntity.class)
                    .configure(c -> c.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                    .whereById(runId)
                    .firstOrNull();
            return row != null && DfRunStatusEnum.CANCELED == row.getStatus();
        } catch (Exception e) {
            log.warn("数据流取消状态查询失败：runId={}", runId, e);
            return false;
        }
    }

    @Override
    public void onRunLog(String message) {
        log(DfLogLevelEnum.WARN, message);
    }

    @Override
    public void onLog(String nodeId, String nodeName, String message) {
        var at = LocalDateTime.now();
        synchronized (lock) {
            if (closed) {
                return;
            }
            addLogLocked(nodeId, nodeName, DfLogLevelEnum.INFO, message, at);
            signalLocked();
        }
    }

    @Override
    public void onVars(Map<String, Object> vars) {
        // 浅拷贝在调用线程完成（弱一致快照），序列化与落库交给异步线程
        var copy = new LinkedHashMap<String, Object>(vars);
        synchronized (lock) {
            if (closed) {
                warnClosedStateEvent("onVars", null);
                return;
            }
            pendingVars = copy;
            signalLocked();
        }
    }

    /**
     * 异步写入 RUNNING 运行行：须在引擎启动前调用，保证先于节点行落库（写出顺序固定为运行行→节点行）
     * <p>在调用线程复制快照，避免收尾阶段对原实体的修改污染队列中的待写数据。</p>
     *
     * @param run 运行记录
     */
    public void insertRunRow(SysDataFlowRunEntity run) {
        var copy = new SysDataFlowRunEntity();
        copy.setId(run.getId());
        copy.setOwnerType(run.getOwnerType());
        copy.setOwnerId(run.getOwnerId());
        copy.setOwnerVersion(run.getOwnerVersion());
        copy.setTriggerType(run.getTriggerType());
        copy.setStatus(run.getStatus());
        copy.setStartedAt(run.getStartedAt());
        copy.setOperatorId(run.getOperatorId());
        copy.setOperatorName(run.getOperatorName());
        copy.setTriggerIp(run.getTriggerIp());
        copy.setInputParams(run.getInputParams());
        copy.setTaskLogId(run.getTaskLogId());
        copy.setCompId(run.getCompId());
        copy.setGraphSnapshot(run.getGraphSnapshot());
        synchronized (lock) {
            if (closed) {
                // 运行行是运行记录的前提：关闭后才到的运行行必须留痕，不能静默丢弃
                warnClosedStateEvent("insertRunRow", null);
                runRowFailed.set(true);
                return;
            }
            pendingRunRow = copy;
            signalLocked();
        }
    }

    /**
     * 运行行是否写入失败（运行收尾时检查，业务状态不因此改变）
     *
     * @return 写入失败返回 true
     */
    public boolean runRowFailed() {
        return runRowFailed.get();
    }

    /**
     * 写一条系统级日志（无节点归属）
     *
     * @param level   日志级别
     * @param message 日志正文
     */
    public void log(DfLogLevelEnum level, String message) {
        var at = LocalDateTime.now();
        synchronized (lock) {
            if (closed) {
                return;
            }
            addLogLocked(null, null, level, message, at);
            signalLocked();
        }
    }

    /**
     * 排空写库缓冲（运行结束、读取运行汇总前调用）：催促消费者立即写出并等待本调用之前的全部事件落库
     */
    public void flush() {
        Thread current = worker;
        if (current == null) {
            return;
        }
        long target;
        synchronized (lock) {
            flushRequested = true;
            target = enqueuedSeq;
            lock.notifyAll();
        }
        long deadline = System.currentTimeMillis() + FLUSH_TIMEOUT_MILLIS;
        synchronized (lock) {
            while (writtenSeq < target) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) {
                    log.warn("数据流运行记录排空超时（{}ms）：runId={}", FLUSH_TIMEOUT_MILLIS, runId);
                    return;
                }
                try {
                    lock.wait(Math.min(remaining, 100L));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    /**
     * 收尾：排空后停止消费者线程（须在全部回调结束后调用；关闭后剩余缓冲会先写尽再退出）。
     * <p>不中断消费者：关闭只置 closed 标记并唤醒，消费者把缓冲写尽后自行退出，这里按
     * {@code CLOSE_DRAIN_TIMEOUT_MILLIS}（默认 10 秒，可配置）有界等待；超时仅告警「运行记录不完整」，
     * 剩余写库任务仍由消费者继续写，不丢弃。</p>
     */
    public void close() {
        if (closed) {
            return;
        }
        flush();
        Thread current;
        synchronized (lock) {
            closed = true;
            current = worker;
            lock.notifyAll();
        }
        if (current != null) {
            try {
                current.join(CLOSE_DRAIN_TIMEOUT_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (current.isAlive()) {
                long unwritten;
                synchronized (lock) {
                    unwritten = enqueuedSeq - writtenSeq;
                }
                log.error("数据流运行记录不完整：关闭等待 {}ms 后仍有 {} 个事件批次未落库，"
                        + "消费者线程继续自行排空（runId={}）", CLOSE_DRAIN_TIMEOUT_MILLIS, unwritten, runId);
            } else {
                // 线程已正常退出才释放引用；仍在写库时保留引用，后续 flush 仍按代次等待
                worker = null;
            }
        }
        long dropped = droppedLogs.get();
        if (dropped > 0) {
            log.warn("数据流运行记录日志已截断：runId={} 丢弃 {} 条（单次运行上限 {} 条，节点状态不受影响）",
                    runId, dropped, MAX_LOGS);
        }
    }

    /**
     * 因日志条数上限被丢弃的日志条数（运行收尾告警用；不改变业务成功/失败状态）
     *
     * @return 丢弃条数
     */
    public long droppedLogs() {
        return droppedLogs.get();
    }

    /**
     * 实际走通连线ID的 JSON 数组（结束汇总时写入运行实例）
     *
     * @return 连线ID JSON 数组
     */
    public String activeEdgesJson() {
        return JsonUtils.serialize(new ArrayList<>(activeEdges));
    }

    /**
     * 追加一条日志到 run 级缓冲（须在锁内调用）：超过条数上限后只写一条截断提示，后续日志丢弃并计数
     *
     * @param nodeId   节点ID
     * @param nodeName 节点名称
     * @param level    日志级别
     * @param message  日志正文
     * @param at       事件发生时刻
     */
    private void addLogLocked(String nodeId, String nodeName, DfLogLevelEnum level, String message,
                              LocalDateTime at) {
        int accepted = logCount.incrementAndGet();
        if (accepted > MAX_LOGS) {
            if (accepted == MAX_LOGS + 1) {
                pendingLogs.add(logRow(null, null, DfLogLevelEnum.WARN,
                        "单次运行日志超过 " + MAX_LOGS + " 条，后续日志已截断", at));
            } else {
                // 日志允许有界丢弃，但必须可观测：计数后由 close() 统一告警（不改业务状态）
                droppedLogs.incrementAndGet();
            }
            return;
        }
        pendingLogs.add(logRow(nodeId, nodeName, level, message, at));
    }

    /**
     * 状态类事件在关闭后到达时的告警：节点终态/变量快照等不允许静默丢弃，至少留下可追溯痕迹
     *
     * @param event  事件名
     * @param nodeId 节点ID（运行级事件为空）
     */
    private void warnClosedStateEvent(String event, String nodeId) {
        log.warn("数据流运行记录器已关闭，丢弃迟到的状态事件（运行记录可能不完整）：runId={} event={} nodeId={}",
                runId, event, nodeId);
    }

    /**
     * 标记有新事件待写：代次自增、确保消费者已启动并唤醒它（须在锁内调用）
     */
    private void signalLocked() {
        enqueuedSeq++;
        ensureWorkerLocked();
        lock.notifyAll();
    }

    /**
     * 懒启动消费者线程（须在锁内调用；线程启动后先阻塞等锁，不会与当前临界区交错）
     */
    private void ensureWorkerLocked() {
        if (worker != null || closed) {
            return;
        }
        worker = Thread.ofVirtual().name("df-run-recorder-" + runId).start(this::drainLoop);
    }

    /**
     * 消费者主循环：缓冲达到批量阈值、周期到、被 flush 催促或已关闭时搬空缓冲并整批落库
     */
    private void drainLoop() {
        bindIdentity();
        try {
            while (true) {
                Pending pending;
                long target;
                synchronized (lock) {
                    while (true) {
                        if (closed && !hasPendingLocked()) {
                            return;
                        }
                        long now = System.currentTimeMillis();
                        boolean due = hasPendingLocked() && (closed || flushRequested
                                || pendingLogs.size() >= LOG_BATCH_SIZE
                                || now - lastDrainAt >= DRAIN_INTERVAL_MILLIS);
                        if (due) {
                            target = enqueuedSeq;
                            pending = takePendingLocked();
                            flushRequested = false;
                            lastDrainAt = now;
                            break;
                        }
                        long waitMillis = hasPendingLocked()
                                ? Math.max(1L, DRAIN_INTERVAL_MILLIS - (now - lastDrainAt)) : 0L;
                        try {
                            // wait(0) 为无限等待，等到新事件或被关闭唤醒
                            lock.wait(waitMillis);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            if (!hasPendingLocked()) {
                                return;
                            }
                            // 被中断不清空缓冲：先写尽当前待写内容再退出等待循环，避免丢节点终态与日志
                            target = enqueuedSeq;
                            pending = takePendingLocked();
                            flushRequested = false;
                            lastDrainAt = System.currentTimeMillis();
                            break;
                        }
                    }
                }
                try {
                    writePending(pending);
                } catch (Throwable e) {
                    // 单批异常不能杀死消费者：记录后继续推进代次，避免 flush 永久等待
                    log.warn("数据流运行记录批量写出异常：runId={}", runId, e);
                }
                synchronized (lock) {
                    if (target > writtenSeq) {
                        writtenSeq = target;
                    }
                    lock.notifyAll();
                }
            }
        } finally {
            try {
                AuthSupport.clear();
            } catch (Exception ignored) {
                // 清理失败不影响收尾
            }
        }
    }

    /**
     * 缓冲是否有待写内容（须在锁内调用）
     *
     * @return 有待写内容返回 true
     */
    private boolean hasPendingLocked() {
        return pendingRunRow != null || !pendingNodeRows.isEmpty() || !pendingLogs.isEmpty()
                || !pendingNodeStates.isEmpty() || pendingVars != null
                || pendingCurrentNodeId != null || pendingHeartbeatAt != null;
    }

    /**
     * 搬空当前缓冲（须在锁内调用）：返回本次要写出的内容快照
     *
     * @return 待写内容
     */
    private Pending takePendingLocked() {
        var pending = new Pending(pendingRunRow, new ArrayList<>(pendingNodeRows), new ArrayList<>(pendingLogs),
                new LinkedHashMap<>(pendingNodeStates), pendingVars,
                pendingCurrentNodeId, pendingCurrentNodeName, pendingHeartbeatAt);
        pendingRunRow = null;
        pendingNodeRows.clear();
        pendingLogs.clear();
        pendingNodeStates.clear();
        pendingVars = null;
        pendingCurrentNodeId = null;
        pendingCurrentNodeName = null;
        pendingHeartbeatAt = null;
        return pending;
    }

    /**
     * 整批落库：运行行 → 节点行（批量 INSERT）→ 节点状态（合并后逐个 UPDATE）→ 日志（分块批量 INSERT）
     * → 运行行合并更新（心跳降频、当前节点、变量快照）；各段独立容错，单段失败不跳过后续段
     *
     * @param pending 待写内容
     */
    private void writePending(Pending pending) {
        if (pending.runRow() != null) {
            try {
                if (db.insertable(pending.runRow()).executeRows() == 0) {
                    runRowFailed.set(true);
                    log.warn("数据流运行记录异步写入未生效（插入 0 行）：runId={}", runId);
                }
            } catch (RuntimeException e) {
                runRowFailed.set(true);
                log.warn("数据流运行记录插入失败：runId={}", runId, e);
            }
        }
        if (!pending.nodeRows().isEmpty()) {
            try {
                db.insertable(pending.nodeRows()).batch().executeRows();
            } catch (RuntimeException e) {
                log.warn("数据流节点记录批量插入失败（{} 行）：runId={}", pending.nodeRows().size(), runId, e);
            }
        }
        for (NodeStatePatch patch : pending.nodeStates().values()) {
            try {
                writeNodeState(patch);
            } catch (RuntimeException e) {
                log.warn("数据流节点状态更新失败：runId={} nodeId={}", runId, patch.nodeId(), e);
            }
        }
        if (!pending.logs().isEmpty()) {
            for (int from = 0; from < pending.logs().size(); from += LOG_CHUNK_SIZE) {
                int to = Math.min(from + LOG_CHUNK_SIZE, pending.logs().size());
                try {
                    db.insertable(pending.logs().subList(from, to)).batch().executeRows();
                } catch (RuntimeException e) {
                    log.warn("数据流运行日志批量写入失败（{} 行）：runId={}", to - from, runId, e);
                }
            }
        }
        writeRunRowPatch(pending);
    }

    /**
     * 合并更新运行行：当前节点与变量快照随批写出，心跳按 {@value #HEARTBEAT_MIN_INTERVAL_MILLIS} 降频
     *
     * @param pending 待写内容
     */
    private void writeRunRowPatch(Pending pending) {
        String snapshot = pending.vars() == null ? null : buildVarsSnapshot(pending.vars());
        long now = System.currentTimeMillis();
        boolean heartbeatDue = pending.heartbeatAt() != null
                && (closed || now - lastHeartbeatWrittenAt >= HEARTBEAT_MIN_INTERVAL_MILLIS);
        boolean touchCurrentNode = pending.currentNodeId() != null || pending.currentNodeName() != null;
        if (snapshot == null && !heartbeatDue && !touchCurrentNode) {
            return;
        }
        try {
            db.updatable(SysDataFlowRunEntity.class)
                    .whereById(runId)
                    .setColumns(r -> {
                        if (pending.heartbeatAt() != null) {
                            r.heartbeatAt().set(pending.heartbeatAt());
                        }
                        if (pending.currentNodeId() != null) {
                            r.currentNodeId().set(pending.currentNodeId());
                        }
                        if (pending.currentNodeName() != null) {
                            r.currentNodeName().set(pending.currentNodeName());
                        }
                        if (snapshot != null) {
                            r.varsSnapshot().set(snapshot);
                        }
                    })
                    .executeRows();
            lastHeartbeatWrittenAt = now;
        } catch (RuntimeException e) {
            log.warn("数据流运行行更新失败：runId={}", runId, e);
        }
    }

    /**
     * 单节点状态更新（缓冲里已按节点合并，一次 UPDATE 落最终态）
     *
     * @param patch 节点状态补丁
     */
    private void writeNodeState(NodeStatePatch patch) {
        Long rowId = patch.rowId() != null ? patch.rowId() : findNodeRowId(patch.nodeId());
        if (rowId == null) {
            return;
        }
        final var id = rowId;
        db.updatable(SysDataFlowRunNodeEntity.class)
                .whereById(id)
                .setColumns(n -> {
                    if (patch.seq() != null) {
                        n.seq().set(patch.seq());
                    }
                    if (patch.nodeName() != null) {
                        n.nodeName().set(patch.nodeName());
                    }
                    if (patch.status() != null) {
                        n.status().set(patch.status());
                    }
                    if (patch.startedAt() != null) {
                        n.startedAt().set(patch.startedAt());
                    }
                    if (patch.endedAt() != null) {
                        n.endedAt().set(patch.endedAt());
                    }
                    if (patch.durationMs() != null) {
                        n.durationMs().set(patch.durationMs());
                    }
                    if (patch.rowsIn() != null) {
                        n.rowsIn().set(patch.rowsIn());
                    }
                    if (patch.rowsOut() != null) {
                        n.rowsOut().set(patch.rowsOut());
                    }
                    if (patch.attempt() != null) {
                        n.attempt().set(patch.attempt());
                    }
                    if (patch.errorMessage() != null) {
                        n.errorMessage().set(patch.errorMessage());
                    }
                    if (patch.samplePayloadId() != null) {
                        n.samplePayloadId().set(patch.samplePayloadId());
                    }
                })
                .executeRows();
    }

    /**
     * 回填异步写线程的登录/租户身份（与节点线程同口径）
     */
    private void bindIdentity() {
        try {
            if (operatorId != null) {
                AuthSupport.setLoginId(operatorId, LoginType.PC);
            }
            if (compId != null) {
                AuthSupport.setCompId(compId);
            }
            if (userInfo != null) {
                AuthSupport.setUserInfo(userInfo, false);
            }
        } catch (Exception e) {
            log.warn("数据流运行记录线程身份回填失败：runId={}", runId, e);
        }
    }

    /**
     * 按运行+节点查找节点记录ID（预插缓存缺失时兜底）
     *
     * @param nodeId 节点ID
     * @return 节点记录ID；不存在时 null
     */
    private Long findNodeRowId(String nodeId) {
        var row = db.queryable(SysDataFlowRunNodeEntity.class)
                .where(n -> {
                    n.runId().eq(runId);
                    n.nodeId().eq(nodeId);
                })
                .firstOrNull();
        if (row == null || row.getId() == null) {
            return null;
        }
        nodeRowIds.put(nodeId, row.getId());
        return row.getId();
    }

    /**
     * 构造一条日志行
     *
     * @param nodeId   节点ID
     * @param nodeName 节点名称
     * @param level    日志级别
     * @param message  日志正文
     * @param at       事件发生时刻（调用线程捕获）
     * @return 日志行
     */
    private SysDataFlowRunLogEntity logRow(String nodeId, String nodeName, DfLogLevelEnum level, String message,
                                           LocalDateTime at) {
        var row = new SysDataFlowRunLogEntity();
        row.setId(IdUtils.getId());
        row.setRunId(runId);
        row.setCompId(compId);
        row.setNodeId(nodeId);
        row.setNodeName(nodeName);
        row.setLevel(level);
        row.setMessage(abbreviate(message, MAX_LOG_CHARS));
        row.setCreatedAt(at);
        return row;
    }

    /**
     * 待写内容快照（消费者线程独占）
     */
    private record Pending(SysDataFlowRunEntity runRow, List<SysDataFlowRunNodeEntity> nodeRows,
                           List<SysDataFlowRunLogEntity> logs, Map<String, NodeStatePatch> nodeStates,
                           Map<String, Object> vars, String currentNodeId, String currentNodeName,
                           LocalDateTime heartbeatAt) {
    }

    /**
     * 节点状态补丁：字段为 null 表示本次不更新该列
     */
    private record NodeStatePatch(Long rowId, String nodeId, Integer seq, String nodeName,
                                  DfNodeRunStatusEnum status, LocalDateTime startedAt, LocalDateTime endedAt,
                                  Integer durationMs, Long rowsIn, Long rowsOut, Integer attempt,
                                  String errorMessage, Long samplePayloadId) {
    }

    /**
     * 按运行结束时的最终变量构建快照（复用运行期截断口径）
     *
     * @param vars 运行上下文最终变量（调用方保证运行已结束、无并发修改）
     * @return 快照 JSON
     */
    public String snapshotOf(Map<String, Object> vars) {
        return buildVarsSnapshot(vars);
    }

    /**
     * 构建变量快照：逐值裁剪后按键拼接 JSON，不可变值（字符串/数值/布尔/枚举/null）引用未变时复用上次片段；
     * 整包超限时整体收缩为类型摘要。逐键序列化避免大变量流每次回调整包重序列化
     *
     * @param vars 变量通道浅拷贝
     * @return 快照 JSON
     */
    private synchronized String buildVarsSnapshot(Map<String, Object> vars) {
        var parts = new LinkedHashMap<String, String>(Math.max(16, vars.size()));
        vars.forEach((name, value) -> {
            if (name == null) {
                return;
            }
            var cached = isImmutableValue(value) ? immutableValueJson.get(name) : null;
            if (cached == null || lastImmutableValues.get(name) != value) {
                cached = valueJson(value);
                if (isImmutableValue(value)) {
                    lastImmutableValues.put(name, value);
                    immutableValueJson.put(name, cached);
                }
            }
            parts.put(name, cached);
        });
        // 变量删除后清理残留缓存，避免键无限增长
        lastImmutableValues.keySet().retainAll(parts.keySet());
        immutableValueJson.keySet().retainAll(parts.keySet());
        var json = "{" + parts.entrySet().stream()
                .map(entry -> safeSerialize(entry.getKey()) + ":" + entry.getValue())
                .collect(Collectors.joining(",")) + "}";
        if (byteLength(json) <= MAX_VARS_BYTES) {
            return json;
        }
        // 整包超限：值统一换为类型摘要，并打整包截断标记
        lastImmutableValues.clear();
        immutableValueJson.clear();
        var shrunk = new LinkedHashMap<String, Object>(vars.size() + 1);
        vars.forEach((name, value) -> {
            if (name != null) {
                shrunk.put(name, shrinkValue(value));
            }
        });
        shrunk.put("__truncated__", true);
        return JsonUtils.serialize(shrunk);
    }

    /**
     * 单值 JSON 片段：裁剪后序列化，不可序列化类型退化为字符串字面量，保证拼接结果仍是合法 JSON
     *
     * @param value 变量值
     * @return JSON 片段
     */
    private String valueJson(Object value) {
        try {
            return JsonUtils.serialize(trimValue(value));
        } catch (Exception e) {
            return safeSerialize(String.valueOf(value));
        }
    }

    /**
     * 是否为不可变值类型（引用不变即可视为值不变，可安全复用序列化片段）
     *
     * @param value 变量值
     * @return 不可变返回 true
     */
    private static boolean isImmutableValue(Object value) {
        return value == null || value instanceof String || value instanceof Number
                || value instanceof Boolean || value instanceof Character || value instanceof Enum<?>;
    }

    /**
     * 单值轻量裁剪：超长字符串/超大集合就地替换，不做序列化（大对象交由整包上限兜底）
     */
    private Object trimValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof CharSequence text && text.length() > MAX_VALUE_CHARS) {
            var holder = new LinkedHashMap<String, Object>();
            holder.put("__truncated__", true);
            holder.put("__type__", value.getClass().getSimpleName());
            holder.put("__preview__", abbreviate(text.toString(), MAX_VALUE_CHARS / 4));
            return holder;
        }
        if (value instanceof Collection<?> collection && collection.size() > MAX_ARRAY_ROWS) {
            var holder = new LinkedHashMap<String, Object>();
            holder.put("__truncated__", true);
            holder.put("__total__", collection.size());
            holder.put("rows", new ArrayList<>(collection).subList(0, MAX_ARRAY_ROWS));
            return holder;
        }
        if (value instanceof Object[] array && array.length > MAX_ARRAY_ROWS) {
            var holder = new LinkedHashMap<String, Object>();
            holder.put("__truncated__", true);
            holder.put("__total__", array.length);
            holder.put("rows", java.util.Arrays.asList(array).subList(0, MAX_ARRAY_ROWS));
            return holder;
        }
        return value;
    }

    /**
     * 收缩模式单值：只保留类型与摘要
     */
    private Object shrinkValue(Object value) {
        if (value == null) {
            return null;
        }
        var holder = new LinkedHashMap<String, Object>();
        holder.put("__type__", value.getClass().getSimpleName());
        if (value instanceof Collection<?> collection) {
            holder.put("__size__", collection.size());
            holder.put("__preview__", abbreviate(safeSerialize(new ArrayList<>(collection).subList(0,
                    Math.min(5, collection.size()))), SHRUNK_SUMMARY_CHARS));
        } else {
            holder.put("__preview__", abbreviate(safeSerialize(value), SHRUNK_SUMMARY_CHARS));
        }
        return holder;
    }

    /**
     * 序列化（失败时回退 toString，避免未知类型中断快照）
     */
    private String safeSerialize(Object value) {
        try {
            return JsonUtils.serialize(value);
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }

    /**
     * 字符截断
     */
    private static String abbreviate(String text, int maxChars) {
        if (text == null || text.length() <= maxChars) {
            return text;
        }
        return text.substring(0, maxChars) + "…(已截断)";
    }

    /**
     * UTF-8 字节长度
     */
    private static int byteLength(String text) {
        return text == null ? 0 : text.getBytes(StandardCharsets.UTF_8).length;
    }

    /**
     * 读取毫秒常量：允许用系统属性覆盖默认值（非正数/无法解析时回退默认值），
     * 便于运维在库慢的实例上放宽排空与关闭等待，无需改代码重发版
     *
     * @param key          系统属性名
     * @param defaultValue 默认毫秒数
     * @return 生效毫秒数（恒为正数）
     */
    private static long millisProperty(String key, long defaultValue) {
        try {
            var value = System.getProperty(key);
            if (value == null || value.isBlank()) {
                return defaultValue;
            }
            long parsed = Long.parseLong(value.trim());
            return parsed > 0 ? parsed : defaultValue;
        } catch (RuntimeException e) {
            return defaultValue;
        }
    }
}

package com.openloom.dataflow.engine;

import com.openloom.dataflow.spi.DataflowGateways;
import com.openloom.dataflow.spi.DfNodeRunStatusEnum;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import com.openloom.core.kernel.security.UserInfo;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 一次运行（或一次子流程执行）的作用域：装配连线通道、按拓扑序启动节点虚拟线程、统一收口失败/取消/完成。
 *
 * <p>推模型下的线程模型：每个节点一个虚拟线程，节点之间只通过 {@link EdgeChannel} 传递数据；
 * 主协调线程只做等待、心跳与取消收口，不参与数据搬运。</p>
 *
 * @since 0.0.1
 */
@Slf4j
final class RunScope {
    /**
     * 心跳间隔（毫秒）：协调线程周期回调，避免长节点误报"疑似中断"
     */
    private static final long HEARTBEAT_MILLIS = 5_000L;
    /**
     * 等待切片（毫秒）：完成等待与取消检查粒度
     */
    private static final long SLICE_MILLIS = 200L;
    /**
     * 收尾等待宽限（毫秒）：取消/失败后等待节点线程自行退出的上限
     */
    private final long shutdownGraceMillis;
    /**
     * 取消/超时后放弃等待节点线程的最小宽限（毫秒）：外部调用卡住时也要保证运行记录能收口
     */
    private static final long ABANDON_GRACE_MILLIS = 30_000L;
    /**
     * 变量快照回调节流间隔（毫秒）
     */
    private static final long VARS_THROTTLE_MILLIS = 300L;

    /**
     * 执行引擎（写票据、状态构造、行数汇总）
     */
    private final DataFlowEngine engine;
    /**
     * 执行计划
     */
    private final DataFlowEngine.Plan plan;
    /**
     * 运行上下文
     */
    private final DataFlowContext ctx;
    /**
     * 运行监听器（子流程为空）
     */
    private final DataFlowRunListener listener;
    /**
     * 子流程嵌套深度（顶层为 0）
     */
    private final int depth;
    /**
     * 子流程当前迭代的输入数据集（顶层为空）
     */
    private final DataSet nestedInput;
    /**
     * 循环迭代上下文（顶层为空）
     */
    private final DataFlowContext.LoopIteration loopIteration;
    /**
     * 通道队列容量（批）
     */
    private final int queueCapacity;
    /**
     * 停滞告警阈值（毫秒，非正数关闭）
     */
    private final long stallMillis;
    /**
     * 连线ID → 通道
     */
    private final Map<String, EdgeChannel> channels = new LinkedHashMap<>();
    /**
     * 节点ID → 节点终态（节点线程写入）
     */
    private final Map<String, NodeRunState> states = new ConcurrentHashMap<>();
    /**
     * 已上报终态的节点ID（下游"开始执行"日志门闩用）
     */
    private final Set<String> terminalNodes = ConcurrentHashMap.newKeySet();
    /**
     * 待触发的下游开始回调（节点ID → 等待的上游集合与回调）
     */
    private final Map<String, PendingStart> pendingStarts = new ConcurrentHashMap<>();
    /**
     * 首个失败节点（任何失败策略都记录，用于运行终态判定）
     */
    private final AtomicReference<NodeRunState> firstFailure = new AtomicReference<>();
    /**
     * 致命失败（ABORT 策略：已中止全部通道）
     */
    private final AtomicReference<Throwable> fatal = new AtomicReference<>();
    /**
     * 取消收口标记（避免重复停止全部通道）
     */
    private final AtomicBoolean cancelHandled = new AtomicBoolean();
    /**
     * 最近一次变量快照回调时间（节流）
     */
    private final AtomicLong lastVarsNotify = new AtomicLong(0L);
    /**
     * 最近一次快照的变量版本（无变更时跳过快照）
     */
    private final AtomicLong lastVarsVersion = new AtomicLong(-1L);
    /**
     * 节点虚拟线程执行器（外部传入则复用，否则每次运行独立并在结束时关闭）
     */
    private final ExecutorService executor;
    /**
     * 是否拥有执行器（拥有者负责收尾关闭）
     */
    private final boolean ownsExecutor;
    /**
     * 完成闩（节点数）
     */
    private final CountDownLatch latch;
    /**
     * 按拓扑序展开的节点清单（层内按ID排序，序号即执行序号）
     */
    private final List<DfNodeSpec> orderedNodes;
    /**
     * 节点ID → 执行序号
     */
    private final Map<String, Integer> seqMap = new HashMap<>();
    /**
     * 触发操作人ID快照
     */
    private final Long operatorId;
    /**
     * 触发租户ID快照
     */
    private final Long compId;
    /**
     * 触发用户信息快照（可空）
     */
    private final UserInfo userInfo;

    /**
     * 构造运行作用域（可复用外部执行器）
     *
     * @param engine      执行引擎
     * @param plan        执行计划
     * @param ctx         运行上下文
     * @param listener    运行监听器（可空）
     * @param depth       子流程嵌套深度（顶层为 0）
     * @param nestedInput 子流程当前迭代输入（顶层为空）
     * @param loopIteration 循环迭代上下文（顶层为空）
     * @param sharedExecutor 外部执行器（可空；可空时本次运行自建并在结束时关闭）
     */
    RunScope(DataFlowEngine engine, DataFlowEngine.Plan plan, DataFlowContext ctx,
             DataFlowRunListener listener, int depth, DataSet nestedInput,
             DataFlowContext.LoopIteration loopIteration, ExecutorService sharedExecutor) {
        this.engine = engine;
        this.plan = plan;
        this.ctx = ctx;
        this.listener = listener;
        this.depth = depth;
        this.nestedInput = nestedInput;
        this.loopIteration = loopIteration;
        this.executor = sharedExecutor == null ? Executors.newVirtualThreadPerTaskExecutor() : sharedExecutor;
        this.ownsExecutor = sharedExecutor == null;
        this.queueCapacity = ctx.getEdgeQueueCapacity();
        this.stallMillis = ctx.getEdgeStallMillis();
        this.shutdownGraceMillis = ctx.getCancelGraceMillis();
        this.orderedNodes = orderNodes(plan.layers());
        this.latch = new CountDownLatch(orderedNodes.size());
        for (DfNodeSpec node : orderedNodes) {
            seqMap.put(node.getId(), seqMap.size() + 1);
        }
        TriggerContext trigger = ctx.getTrigger();
        this.operatorId = trigger == null ? null : trigger.operatorId();
        this.compId = trigger == null ? null : trigger.compId();
        this.userInfo = captureUserInfo();
    }

    /**
     * 执行本次运行并汇总结果
     *
     * @return 运行汇总结果
     */
    RunOutcome execute() {
        buildChannels();
        for (DfNodeSpec node : orderedNodes) {
            executor.execute(new NodeRunner(this, node, seqMap.get(node.getId())));
        }
        awaitAll();
        List<NodeRunState> result = new ArrayList<>(orderedNodes.size());
        for (DfNodeSpec node : orderedNodes) {
            NodeRunState state = states.get(node.getId());
            if (state != null) {
                result.add(state);
            }
        }
        if (listener != null) {
            try {
                listener.onVars(ctx.vars());
            } catch (Exception e) {
                log.warn("数据流最终变量快照回调失败", e);
            }
        }
        DataFlowEngine.RowsTally tally = engine.tally(ctx, result);
        NodeRunState failure = firstFailure.get();
        DfRunStatusEnum status;
        String message = failure == null ? null : failure.errorMessage();
        if (ctx.isTimedOut()) {
            // 运行级超时优先于其它收口口径：超时原因写入 errorMessage 便于定位卡死节点
            status = DfRunStatusEnum.FAILED;
            message = ctx.timeoutMessage();
        } else if (ctx.isCanceled()) {
            status = DfRunStatusEnum.CANCELED;
        } else if (failure != null) {
            status = DfRunStatusEnum.FAILED;
        } else if (result.stream().anyMatch(state -> state.status() == DfNodeRunStatusEnum.WAITING_PLUGIN)) {
            // 无失败节点但存在等待插件的节点：运行挂起等待插件启用，启用后重跑即可
            status = DfRunStatusEnum.WAITING_PLUGIN;
            message = result.stream().filter(state -> state.status() == DfNodeRunStatusEnum.WAITING_PLUGIN)
                    .map(NodeRunState::errorMessage).filter(m -> m != null && !m.isBlank())
                    .findFirst().orElse("运行中节点等待插件装载");
        } else {
            status = DfRunStatusEnum.SUCCESS;
        }
        return new RunOutcome(status, message,
                failure == null ? null : failure.nodeId(), tally.states(), tally.rowsRead(),
                tally.rowsWritten());
    }

    /**
     * 装配连线通道：同源同端口直连同一目标节点的第 2..n 条边自动 SPOOL（消除顺序读多输入的死锁）
     */
    private void buildChannels() {
        List<DfEdgeSpec> edges = plan.edges();
        Map<String, Integer> groupCount = new HashMap<>();
        for (DfEdgeSpec edge : edges) {
            groupCount.merge(spoolKey(edge), 1, Integer::sum);
        }
        Map<String, Integer> seen = new HashMap<>();
        for (DfEdgeSpec edge : edges) {
            String key = spoolKey(edge);
            boolean spool = groupCount.getOrDefault(key, 0) > 1 && seen.merge(key, 1, Integer::sum) > 1;
            channels.put(edge.getId(), new EdgeChannel(edge.getId(), queueCapacity, spool, ctx.getBudget(),
                    ctx::isCanceled, stallMillis,
                    message -> log.warn("数据流运行[{}] {}", ctx.getRunId(), message)));
        }
    }

    /**
     * SPOOL 分组键：源节点 + 源端口 + 目标节点
     *
     * @param edge 连线
     * @return 分组键
     */
    private static String spoolKey(DfEdgeSpec edge) {
        return edge.getSource() + '\u0000' + edge.sourcePortOrDefault() + '\u0000' + edge.getTarget();
    }

    /**
     * 等待全部节点线程结束：切片轮询取消与运行级超时、周期心跳并检查外部取消，收尾统一关闭执行器。
     * <p>取消或超时后只再等待宽限期，超过即放弃等待：节点卡在外部调用时也要保证运行记录能收口，
     * 不出现永久 RUNNING 的运行实例与悬挂的调度线程。</p>
     */
    private void awaitAll() {
        long lastHeartbeat = System.currentTimeMillis();
        long giveUpAt = 0L;
        while (true) {
            try {
                if (latch.await(SLICE_MILLIS, TimeUnit.MILLISECONDS)) {
                    break;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            if (ctx.checkRunTimeout()) {
                log.warn("数据流运行[{}] {}", ctx.getRunId(), ctx.timeoutMessage());
                runLog(ctx.timeoutMessage());
            }
            if (ctx.isCanceled() && cancelHandled.compareAndSet(false, true)) {
                stopAll();
                // 取消收口后给节点线程留出退出宽限，过期即放弃等待
                giveUpAt = System.currentTimeMillis() + Math.max(shutdownGraceMillis, ABANDON_GRACE_MILLIS);
            }
            long now = System.currentTimeMillis();
            if (giveUpAt > 0 && now >= giveUpAt) {
                log.warn("数据流运行[{}] 取消/超时后仍有 {} 个节点未退出，放弃等待", ctx.getRunId(), latch.getCount());
                runLog("取消/超时后仍有节点未退出，运行记录按收口状态结束");
                break;
            }
            if (listener != null && now - lastHeartbeat >= HEARTBEAT_MILLIS) {
                lastHeartbeat = now;
                try {
                    // 外部（含集群其它节点）取消：状态已落库，运行循环按心跳周期回读
                    if (!ctx.isCanceled() && listener.cancelRequested()) {
                        ctx.cancel();
                        runLog("收到外部取消请求，正在中止运行");
                    }
                    listener.onHeartbeat();
                } catch (Exception e) {
                    log.warn("数据流运行心跳回调失败", e);
                }
            }
        }
        if (ownsExecutor) {
            executor.shutdown();
            try {
                if (!executor.awaitTermination(shutdownGraceMillis, TimeUnit.MILLISECONDS)) {
                    executor.shutdownNow();
                }
            } catch (InterruptedException e) {
                executor.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
        // 防御：节点线程异常退出未写状态时补一条跳过记录，保证运行记录完整
        for (DfNodeSpec node : orderedNodes) {
            states.computeIfAbsent(node.getId(),
                    id -> engine.skippedState(node, seqMap.get(node.getId()), "节点未产生执行结果"));
        }
    }

    /**
     * 停止全部通道（取消收口：未终止的通道置停止态，唤醒阻塞方）
     */
    private void stopAll() {
        for (EdgeChannel channel : channels.values()) {
            channel.stop();
        }
    }

    /**
     * 运行级日志：内存快照 + 落库回调（超时/外部取消等无节点归属的收口信息）
     *
     * @param message 日志正文
     */
    private void runLog(String message) {
        ctx.log(message);
        if (listener == null) {
            return;
        }
        try {
            listener.onRunLog(message);
        } catch (Exception e) {
            log.warn("数据流运行级日志回调失败", e);
        }
    }

    /**
     * 按连线ID取通道
     *
     * @param edgeId 连线ID
     * @return 通道
     */
    EdgeChannel channel(String edgeId) {
        EdgeChannel channel = channels.get(edgeId);
        if (channel == null) {
            throw new IllegalStateException("连线通道未装配: " + edgeId);
        }
        return channel;
    }

    /**
     * 记录节点终态
     *
     * @param state 节点终态
     */
    void putState(NodeRunState state) {
        states.put(state.nodeId(), state);
    }

    /**
     * 节点终态已上报：触发所有"上游均已成终态"的挂起开始回调。
     * <p>由终态节点线程在成功日志入队之后调用，保证日志顺序为"上游执行成功 → 下游开始执行"。</p>
     *
     * @param nodeId 终态节点ID
     */
    void onNodeTerminal(String nodeId) {
        terminalNodes.add(nodeId);
        for (Map.Entry<String, PendingStart> entry : pendingStarts.entrySet()) {
            PendingStart pending = entry.getValue();
            if (terminalNodes.containsAll(pending.upstreams())
                    && pendingStarts.remove(entry.getKey(), pending)) {
                pending.callback().run();
            }
        }
    }

    /**
     * 挂起下游开始回调：全部上游节点终态后再执行（对齐"上游执行成功 → 下游开始执行"的日志顺序）
     *
     * @param nodeId    下游节点ID
     * @param upstreams 需等待的上游节点ID
     * @param callback  开始回调
     */
    void deferStart(String nodeId, Set<String> upstreams, Runnable callback) {
        PendingStart pending = new PendingStart(Set.copyOf(upstreams), callback);
        pendingStarts.put(nodeId, pending);
        if (terminalNodes.containsAll(pending.upstreams()) && pendingStarts.remove(nodeId, pending)) {
            callback.run();
        }
    }

    /**
     * 清理未执行的挂起开始回调（节点自身已结束，不再补记开始）
     *
     * @param nodeId 节点ID
     */
    void cancelStart(String nodeId) {
        pendingStarts.remove(nodeId);
    }

    /**
     * 节点是否已上报终态
     *
     * @param nodeId 节点ID
     * @return 已终态返回 true
     */
    boolean isTerminal(String nodeId) {
        return terminalNodes.contains(nodeId);
    }

    /**
     * 记录首个失败节点
     *
     * @param state 失败节点终态
     */
    void recordFailure(NodeRunState state) {
        firstFailure.compareAndSet(null, state);
    }

    /**
     * 中止全部通道（ABORT 策略：首个失败即整体中止，等待方收到异常）
     *
     * @param failure 失败原因
     */
    void fail(Throwable failure) {
        if (fatal.compareAndSet(null, failure)) {
            for (EdgeChannel channel : channels.values()) {
                channel.abort(failure);
            }
        }
    }

    /**
     * 节流派发变量快照（多节点并发终态时避免逐条落库；变量无变更时跳过）
     */
    void notifyVars() {
        if (listener == null) {
            return;
        }
        long version = ctx.varsVersion();
        long notifiedVersion = lastVarsVersion.get();
        if (version == notifiedVersion) {
            return;
        }
        long now = System.currentTimeMillis();
        long last = lastVarsNotify.get();
        if (now - last < VARS_THROTTLE_MILLIS) {
            return;
        }
        if (lastVarsNotify.compareAndSet(last, now) && lastVarsVersion.compareAndSet(notifiedVersion, version)) {
            try {
                listener.onVars(ctx.vars());
            } catch (Exception e) {
                log.warn("数据流变量快照回调失败", e);
            }
        }
    }

    /**
     * 节点线程启动时绑定执行上下文：子流程输入/深度/迭代上下文 + 触发身份快照
     */
    void bindThread() {
        ctx.setNestedDepth(depth);
        ctx.setNestedInput(nestedInput);
        ctx.setLoopIteration(loopIteration);
        if (operatorId == null && compId == null) {
            return;
        }
        try {
            DataflowGateways.identity().bind(operatorId, compId, userInfo);
        } catch (Exception e) {
            log.warn("数据流节点线程身份回填失败: operatorId={}", operatorId, e);
        }
    }

    /**
     * 节点线程结束时清理线程上下文（虚拟线程即弃，清理仅防误用）
     */
    void unbindThread() {
        ctx.setNestedDepth(0);
        ctx.setNestedInput(null);
        ctx.setLoopIteration(null);
        try {
            DataflowGateways.identity().clear();
        } catch (Exception ignored) {
            // 清理失败不影响收尾
        }
    }

    /**
     * 节点线程结束计数
     */
    void countDown() {
        latch.countDown();
    }

    /**
     * 捕获触发用户信息快照（容器未就绪/无登录态时为空）
     *
     * @return 用户信息，可空
     */
    private static UserInfo captureUserInfo() {
        try {
            return DataflowGateways.identity().captureUser();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 按拓扑序展开节点（层内按ID排序，保证执行序号稳定）
     *
     * @param layers 拓扑分层
     * @return 节点清单
     */
    private static List<DfNodeSpec> orderNodes(List<List<DfNodeSpec>> layers) {
        List<DfNodeSpec> ordered = new ArrayList<>();
        for (List<DfNodeSpec> layer : layers) {
            List<DfNodeSpec> nodes = new ArrayList<>(layer);
            nodes.sort(Comparator.comparing(DfNodeSpec::getId));
            ordered.addAll(nodes);
        }
        return List.copyOf(ordered);
    }

    /**
     * 执行引擎
     *
     * @return 引擎
     */
    DataFlowEngine engine() {
        return engine;
    }

    /**
     * 执行计划
     *
     * @return 计划
     */
    DataFlowEngine.Plan plan() {
        return plan;
    }

    /**
     * 运行上下文
     *
     * @return 上下文
     */
    DataFlowContext ctx() {
        return ctx;
    }

    /**
     * 运行监听器（可空）
     *
     * @return 监听器
     */
    DataFlowRunListener listener() {
        return listener;
    }

    /**
     * 子流程嵌套深度
     *
     * @return 深度（顶层为 0）
     */
    int depth() {
        return depth;
    }

    /**
     * 失败策略
     *
     * @return ABORT/SKIP/SKIP_BRANCH
     */
    String failurePolicy() {
        String policy = plan.failurePolicy();
        return policy == null ? "ABORT" : policy.trim().toUpperCase();
    }

    /**
     * 当前致命失败（ABORT 策略已中止）
     *
     * @return 失败原因，可空
     */
    Throwable fatal() {
        return fatal.get();
    }

    /**
     * 挂起的下游开始回调
     *
     * @param upstreams 需等待的上游节点ID
     * @param callback  开始回调
     */
    private record PendingStart(Set<String> upstreams, Runnable callback) {
    }
}

package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.JsonUtils;
import com.openloom.core.kernel.plugin.PluginDrainRegistry;
import com.openloom.core.kernel.plugin.PluginNodeUnavailableException;
import com.openloom.dataflow.engine.node.EdgeRouter;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.spi.DfNodeRunStatusEnum;
import lombok.extern.slf4j.Slf4j;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 节点执行体（每节点一个虚拟线程）：等入边就绪 → 选路/取写票据 → 调节点 handle →
 * 逐批推送出边（内存型节点整表一批）→ 上报终态 → 结束出边、读空输入。
 *
 * <p>节点实现仍按"拉"的方式读入边（{@link ChannelDataSet} 从阻塞队列取数），
 * 引擎按"推"的方式把输出批分发给下游通道；某个下游慢就自然阻塞本线程（背压）。</p>
 * <p>"开始执行"回调与计时起点对齐真正开始处理数据的时刻：源节点在读取自身数据前触发；
 * 流式节点在首次从入边取到数据批时触发；内存型节点在全部输入到齐（数据备齐）时触发；
 * 声明 {@link NodeHandler#startsBeforeHandle()} 的节点在进入 handle 前触发（自身动作不依赖逐批数据）。
 * 计时起点固定在请求开始的时刻，开始日志事件仍按"上游成功优先"门闩入队。
 * 空流与直接跳过的节点不记开始。</p>
 * <p>出边的结束信号在终态上报之后才发出：下游只能在收到数据后开始执行，保证日志里
 * "上游执行成功"先于"下游开始执行"。</p>
 *
 * @since 0.0.1
 */
@Slf4j
final class NodeRunner implements Runnable {
    /**
     * 试运行样例最大行数
     */
    private static final int SAMPLE_ROWS = 20;

    /**
     * 运行作用域
     */
    private final RunScope scope;
    /**
     * 节点定义
     */
    private final DfNodeSpec node;
    /**
     * 执行序号
     */
    private final int seq;
    /**
     * 节点处理器（插件节点未装载时为 null）
     */
    private final NodeHandler handler;
    /**
     * 插件节点不可用原因（handler 为 null 时非空）
     */
    private final PluginNodeUnavailableException pluginUnavailable;
    /**
     * 入边（按目标端口排序）
     */
    private final List<DfEdgeSpec> inEdges;
    /**
     * 出边（定义顺序）
     */
    private final List<DfEdgeSpec> outEdges;
    /**
     * 节点显示名
     */
    private final String nodeName;
    /**
     * 执行开始状态锁
     */
    private final Object startLock = new Object();
    /**
     * 入边就绪时刻（尚未取到数据时的计时兜底）
     */
    private volatile LocalDateTime readyAt;
    /**
     * 入边就绪毫秒
     */
    private volatile long readyMillis;
    /**
     * 是否已请求开始执行（失败节点据此补记开始日志）
     */
    private boolean startRequested;
    /**
     * 开始执行请求时刻（计时起点；不随开始日志入队延迟）
     */
    private LocalDateTime startRequestedAt;
    /**
     * 开始执行请求毫秒
     */
    private long startRequestedMillis;
    /**
     * 是否已发出开始执行日志
     */
    private boolean startEmitted;
    /**
     * 入边通道（终态上报后读空）
     */
    private List<EdgeChannel> inChannels = List.of();
    /**
     * 待收尾的出边通道：节点终态上报后再发结束信号，保证"上游成功"日志先于"下游开始"
     */
    private final List<EdgeChannel> pendingFinish = new ArrayList<>();

    /**
     * 构造节点执行体
     *
     * @param scope 运行作用域
     * @param node  节点定义
     * @param seq   执行序号
     */
    NodeRunner(RunScope scope, DfNodeSpec node, int seq) {
        this.scope = scope;
        this.node = node;
        this.seq = seq;
        NodeHandler resolved = null;
        PluginNodeUnavailableException unavailable = null;
        try {
            resolved = scope.engine().registry().get(node.getType());
        } catch (PluginNodeUnavailableException e) {
            //插件节点未装载：不中断整次运行，节点上报等待插件，下游按跳过传播
            unavailable = e;
        }
        this.handler = resolved;
        this.pluginUnavailable = unavailable;
        List<DfEdgeSpec> incoming = new ArrayList<>(scope.plan().incoming().getOrDefault(node.getId(), List.of()));
        incoming.sort(Comparator.comparingInt(DfEdgeSpec::targetPortOrDefault));
        this.inEdges = incoming;
        this.outEdges = scope.plan().outgoing().getOrDefault(node.getId(), List.of());
        this.nodeName = node.getName() == null || node.getName().isBlank()
                ? (handler != null ? handler.displayName() : node.getType()) : node.getName();
    }

    /**
     * 节点线程主流程：异常绝不外抛、finally 必计数
     */
    @Override
    public void run() {
        scope.bindThread();
        try {
            if (handler == null) {
                NodeRunState state = waitingPluginState();
                scope.putState(state);
                if (scope.listener() != null) {
                    scope.listener().onNodeState(state);
                }
                scope.notifyVars();
                scope.onNodeTerminal(node.getId());
                return;
            }
            NodeRunState state = execute();
            scope.putState(state);
            if (state.status() == DfNodeRunStatusEnum.FAILED) {
                scope.recordFailure(state);
            }
            if (startRequested) {
                // 失败/跳过路径补记开始，保证开始日志先于终态日志（成功路径此时通常已记录）
                emitStart();
            }
            if (scope.listener() != null) {
                scope.listener().onNodeState(state);
            }
            scope.notifyVars();
            scope.onNodeTerminal(node.getId());
        } catch (Throwable e) {
            log.error("数据流节点线程异常: {} ({})", nodeName, node.getType(), e);
            NodeRunState state = scope.engine().failedState(node, nodeName, seq, executionStart(),
                    executionStartMillis(), 0, errorText(e));
            scope.putState(state);
            scope.recordFailure(state);
            if (startRequested) {
                emitStart();
            }
            if (scope.listener() != null) {
                scope.listener().onNodeState(state);
            }
            scope.notifyVars();
            scope.onNodeTerminal(node.getId());
        } finally {
            scope.cancelStart(node.getId());
            finishPending();
            drainInputs(inChannels);
            scope.unbindThread();
            scope.countDown();
        }
    }

    /**
     * 插件节点未装载：停止入边、出边标记跳过（下游按空流跳过传播），上报等待插件终态
     *
     * @return 节点终态
     */
    private NodeRunState waitingPluginState() {
        List<EdgeChannel> channels = new ArrayList<>(inEdges.size());
        for (DfEdgeSpec edge : inEdges) {
            channels.add(scope.channel(edge.getId()));
        }
        this.inChannels = channels;
        stopInputs(channels);
        skipOutEdges();
        return scope.engine().waitingPluginState(node, nodeName, seq, pluginUnavailable.getMessage());
    }

    /**
     * 终态上报后结束出边：下游在此之前只能消费数据，收不到 EOS，
     * 保证日志顺序"上游执行成功"先于"下游开始执行"
     */
    private void finishPending() {
        for (EdgeChannel channel : pendingFinish) {
            channel.finish();
        }
        pendingFinish.clear();
    }

    /**
     * 执行节点：等待入边就绪并判定跳过 → 真正取到数据时记录开始执行 → 选路/写票据 → handle → 推送 → 收尾
     *
     * @return 节点终态
     */
    private NodeRunState execute() {
        List<EdgeChannel> inChannels = new ArrayList<>(inEdges.size());
        for (DfEdgeSpec edge : inEdges) {
            inChannels.add(scope.channel(edge.getId()));
        }
        this.inChannels = inChannels;
        boolean allSkipped = !inChannels.isEmpty();
        try {
            for (EdgeChannel channel : inChannels) {
                boolean ready = channel.awaitReady();
                if (ready || !channel.isSkipped()) {
                    allSkipped = false;
                }
            }
        } catch (RuntimeException e) {
            return failureState(e, inChannels);
        }
        if (scope.ctx().isCanceled()) {
            return skipState(scope.ctx().isTimedOut() ? "运行已超时" : "运行已取消", inChannels);
        }
        if (allSkipped) {
            return skipState("上游失败或条件分支未选中该路径", inChannels);
        }
        List<EdgeChannel> liveChannels = new ArrayList<>(inChannels.size());
        for (EdgeChannel channel : inChannels) {
            if (!channel.isSkipped()) {
                liveChannels.add(channel);
            }
        }
        if (!inChannels.isEmpty() && liveChannels.size() < inChannels.size() && !handler.reusableInputs()) {
            return skipState("条件分支未选中该路径", inChannels);
        }
        readyAt = LocalDateTime.now();
        readyMillis = System.currentTimeMillis();
        List<DataSet> inputs = new ArrayList<>(liveChannels.size());
        if (handler.memResident() && !liveChannels.isEmpty()) {
            // 内存型节点：全部输入到齐（各入边耗尽）才开始处理，与"等全部数据具备后才执行"一致
            AtomicInteger remaining = new AtomicInteger(liveChannels.size());
            for (EdgeChannel channel : liveChannels) {
                inputs.add(new FirstBatchHookDataSet(new ChannelDataSet(channel), () -> {
                    if (remaining.decrementAndGet() == 0) {
                        markStarted();
                    }
                }, true));
            }
        } else {
            for (EdgeChannel channel : liveChannels) {
                inputs.add(new FirstBatchHookDataSet(new ChannelDataSet(channel), this::markStarted, false));
            }
        }
        if (inChannels.isEmpty() || handler.startsBeforeHandle()) {
            // 源节点没有上游可等；声明节点在进入 handle 前开始自身工作（等待/外部发送）
            markStarted();
        }
        NodeContext nodeCtx = scope.ctx().nodeContext(node.getId(), nodeName, node.getType(),
                node.getProperties() == null ? Map.of() : node.getProperties(), !outEdges.isEmpty());
        // 截止检查：等上游期间已取消/超时则不再启动本节点的处理，避免超时后仍发起大查询
        if (scope.ctx().isCanceled()) {
            return skipState(scope.ctx().isTimedOut() ? "运行已超时，节点未执行" : "运行已取消，节点未执行", inChannels);
        }
        return runHandler(nodeCtx, inputs, inChannels);
    }

    /**
     * 请求记录开始执行：首次请求即固定计时起点；开始日志是否立即入队由上游终态门闩决定
     */
    private void markStarted() {
        synchronized (startLock) {
            if (startRequested) {
                return;
            }
            startRequested = true;
            startRequestedAt = LocalDateTime.now();
            startRequestedMillis = System.currentTimeMillis();
        }
        requestStartLog();
    }

    /**
     * 请求入队开始日志：上游节点均已成终态时立即生效，否则挂起到上游终态之后（日志因果顺序）；
     * 只推迟日志事件，不回退计时起点
     */
    private void requestStartLog() {
        if (scope.listener() == null) {
            emitStart();
            return;
        }
        Set<String> upstreams = new LinkedHashSet<>();
        for (DfEdgeSpec edge : inEdges) {
            upstreams.add(edge.getSource());
        }
        if (upstreams.stream().allMatch(scope::isTerminal)) {
            emitStart();
            return;
        }
        scope.deferStart(node.getId(), upstreams, this::emitStart);
    }

    /**
     * 入队开始执行日志：首次生效，不改变计时起点
     */
    private void emitStart() {
        synchronized (startLock) {
            if (startEmitted) {
                return;
            }
            startEmitted = true;
        }
        if (scope.listener() != null) {
            scope.listener().onNodeStart(node.getId(), nodeName, node.getType(), seq);
        }
    }

    /**
     * 执行计时起点：已真正开始取开始时刻；尚未取到数据时退化为入边就绪时刻，再否则当前时刻
     *
     * @return 计时起点
     */
    private LocalDateTime executionStart() {
        synchronized (startLock) {
            if (startRequested) {
                return startRequestedAt;
            }
            return readyAt != null ? readyAt : LocalDateTime.now();
        }
    }

    /**
     * 执行计时起点毫秒
     *
     * @return 计时起点毫秒
     */
    private long executionStartMillis() {
        synchronized (startLock) {
            if (startRequested) {
                return startRequestedMillis;
            }
            return readyAt != null ? readyMillis : System.currentTimeMillis();
        }
    }

    /**
     * 调用节点处理器并发布结果
     *
     * @param nodeCtx    节点上下文
     * @param inputs     节点输入（跳过边已剔除）
     * @param inChannels 全部入边通道（收尾读空用）
     * @return 节点终态
     */
    private NodeRunState runHandler(NodeContext nodeCtx, List<DataSet> inputs, List<EdgeChannel> inChannels) {
        DataFlowEngine.WriteTicket ticket = null;
        String owner = scope.engine().registry().ownerOf(node.getType());
        if (owner != null) {
            PluginDrainRegistry.enter(owner);
        }
        try {
            String selectedEdgeId = null;
            if (handler instanceof EdgeRouter router && !outEdges.isEmpty()) {
                selectedEdgeId = router.route(nodeCtx, outEdges);
                String hitEdgeId = selectedEdgeId;
                if (hitEdgeId == null
                        || outEdges.stream().noneMatch(edge -> hitEdgeId.equals(edge.getId()))) {
                    throw new BusinessException("节点[" + nodeName + "]选路结果无效: " + selectedEdgeId);
                }
            }
            if (handler.write()) {
                // 等待票据期间按切片响应运行取消，超过排队上限即失败（不再无限排队）
                ticket = scope.engine().acquireWriteTicket(handler, nodeCtx.properties(), nodeCtx);
            }
            DataSet[] outputs = handler.handle(nodeCtx, inputs);
            if (outputs == null) {
                outputs = new DataSet[0];
            }
            if (outputs.length != handler.outputArity()) {
                throw new BusinessException("节点[" + nodeName + "]输出数量应为 " + handler.outputArity()
                        + "，实际 " + outputs.length);
            }
            for (int i = 0; i < outputs.length; i++) {
                DataSet output = outputs[i] == null ? DataSet.empty(List.of()) : outputs[i];
                outputs[i] = handler.memResident() ? intoSingleBatch(output, nodeCtx) : output;
            }
            if (handler.memResident()) {
                // 内存型节点已完成全部输入物化，兜底补记开始（正常路径在输入耗尽时已触发）
                markStarted();
            }
            scope.ctx().putNodeResult(node.getId(), Arrays.asList(outputs));
            long pushed = publishOutputs(outputs, selectedEdgeId);
            Long sampleId = null;
            if (outEdges.isEmpty() && outputs.length > 0) {
                DrainResult drained = drainLeaf(outputs[0], nodeCtx);
                pushed = drained.rows();
                sampleId = drained.sampleId();
                if (!scope.ctx().isPreview()) {
                    closeQuietly(outputs[0]);
                    releaseRows(outputs[0]);
                }
            }
            long rowsIn = nodeCtx.reportedRowsIn() >= 0 ? nodeCtx.reportedRowsIn() : takenRows(inChannels);
            long rowsOut = nodeCtx.reportedRowsOut() >= 0 ? nodeCtx.reportedRowsOut() : pushed;
            return successState(executionStart(), executionStartMillis(), rowsIn, rowsOut, sampleId);
        } catch (Throwable e) {
            return failureState(e, inChannels);
        } finally {
            scope.engine().releaseWriteTicket(ticket);
            if (owner != null) {
                PluginDrainRegistry.exit(owner);
            }
        }
    }

    /**
     * 内存型节点输出整体交付：把整份输出收集为单批（受物化预算约束），下游一次拿到全部数据，
     * 与「内存」标识的语义一致（读完全部上游才产出，产出即整表就绪）
     *
     * @param output  节点输出
     * @param nodeCtx 节点上下文
     * @return 单批数据集
     */
    private DataSet intoSingleBatch(DataSet output, NodeContext nodeCtx) {
        List<ColumnSchema> columns = output.columns();
        List<Row> rows = output.materializedRows();
        if (rows == null) {
            rows = Materializer.collect(output, nodeCtx.budget(), nodeName);
        }
        closeQuietly(output);
        output.releaseRows();
        return DataSet.whole(columns, rows);
    }

    /**
     * 逐端口推送输出：列结构握手 → 逐批分发给该端口全部出边 → 结束；选路节点只推命中边
     *
     * @param outputs        节点输出
     * @param selectedEdgeId 选路命中边ID（非选路节点为 null）
     * @return 首输出端口被读取的行数
     */
    private long publishOutputs(DataSet[] outputs, String selectedEdgeId) {
        if (outEdges.isEmpty() || outputs.length == 0) {
            return 0;
        }
        Map<Integer, List<DfEdgeSpec>> byPort = new LinkedHashMap<>();
        for (DfEdgeSpec edge : outEdges) {
            byPort.computeIfAbsent(edge.sourcePortOrDefault(), key -> new ArrayList<>()).add(edge);
        }
        long portZeroRows = 0;
        for (Map.Entry<Integer, List<DfEdgeSpec>> entry : byPort.entrySet()) {
            int port = entry.getKey();
            if (port < 0 || port >= outputs.length) {
                continue;
            }
            DataSet output = outputs[port];
            List<DfEdgeSpec> targets = new ArrayList<>();
            for (DfEdgeSpec edge : entry.getValue()) {
                if (selectedEdgeId != null && port == 0 && !edge.getId().equals(selectedEdgeId)) {
                    scope.channel(edge.getId()).finishSkipped();
                } else {
                    targets.add(edge);
                }
            }
            if (targets.isEmpty()) {
                closeQuietly(output);
                releaseRows(output);
                continue;
            }
            List<ColumnSchema> columns = output.columns();
            for (DfEdgeSpec edge : targets) {
                scope.channel(edge.getId()).publishColumns(columns);
                if (scope.listener() != null) {
                    scope.listener().onEdgeActivated(edge.getId());
                }
            }
            long rows = pushBatches(output, targets);
            for (DfEdgeSpec edge : targets) {
                pendingFinish.add(scope.channel(edge.getId()));
            }
            releaseRows(output);
            if (port == 0) {
                portZeroRows = rows;
            }
        }
        for (int i = 0; i < outputs.length; i++) {
            if (!byPort.containsKey(i)) {
                closeQuietly(outputs[i]);
                releaseRows(outputs[i]);
            }
        }
        return portZeroRows;
    }

    /**
     * 把输出逐批分发给全部目标边（同一只读批引用分发多队列；全部目标停止则提前结束）
     *
     * @param output  输出数据集
     * @param targets 目标出边
     * @return 被读取的行数
     */
    private long pushBatches(DataSet output, List<DfEdgeSpec> targets) {
        List<EdgeChannel> live = new ArrayList<>(targets.size());
        for (DfEdgeSpec edge : targets) {
            live.add(scope.channel(edge.getId()));
        }
        long rows = 0;
        Iterator<Batch> iterator = output.batches();
        while (!live.isEmpty() && iterator.hasNext()) {
            Batch batch = iterator.next();
            for (Iterator<EdgeChannel> it = live.iterator(); it.hasNext(); ) {
                if (!it.next().offer(batch)) {
                    it.remove();
                }
            }
            rows += batch.size();
        }
        if (!live.isEmpty()) {
            closeQuietly(output);
        }
        return rows;
    }

    /**
     * 叶子节点收尾：采样（试运行）与抽干合并在一次迭代内完成；预览模式保留可读
     *
     * @param output  叶子输出
     * @param nodeCtx 节点上下文
     * @return 抽干行数与样例ID
     */
    private DrainResult drainLeaf(DataSet output, NodeContext nodeCtx) {
        if (scope.ctx().isPreview()) {
            return new DrainResult(0, null);
        }
        boolean sample = scope.ctx().isDryRun();
        List<Map<String, Object>> sampleRows = new ArrayList<>();
        long rows = 0;
        List<ColumnSchema> columns = output.columns();
        Iterator<Row> iterator = BatchIterators.toRows(output);
        while (iterator.hasNext()) {
            Row row = iterator.next();
            if (sample && sampleRows.size() < SAMPLE_ROWS) {
                Map<String, Object> map = new LinkedHashMap<>();
                for (int i = 0; i < columns.size() && i < row.size(); i++) {
                    map.put(columns.get(i).name(), row.get(i));
                }
                sampleRows.add(map);
            }
            rows++;
        }
        Long sampleId = null;
        if (sample && !sampleRows.isEmpty()) {
            try {
                sampleId = nodeCtx.storeSample(JsonUtils.serialize(sampleRows));
            } catch (Exception e) {
                log.warn("数据流样例落盘失败: {}", node.getId(), e);
            }
        }
        return new DrainResult(rows, sampleId);
    }

    /**
     * 读空未结束的入边通道：节点成功但未消费全部输入时，避免上游永久阻塞
     *
     * @param inChannels 全部入边通道
     */
    private void drainInputs(List<EdgeChannel> inChannels) {
        for (EdgeChannel channel : inChannels) {
            if (channel.isSkipped()) {
                continue;
            }
            try {
                while (channel.take() != null) {
                    // 丢弃未消费的剩余批，驱动上游结束
                }
            } catch (BusinessException ignored) {
                // 上游已异常/取消终止，状态由上游节点记录
            }
        }
    }

    /**
     * 失败收口：取消/上游失败按跳过处理；自身失败按失败策略处理出边
     *
     * @param e          异常
     * @param inChannels 入边通道（停止用）
     * @return 节点终态
     */
    private NodeRunState failureState(Throwable e, List<EdgeChannel> inChannels) {
        // 已完整推送的端口先正常结束（数据已交下游，不能被后续失败清空队列）
        finishPending();
        boolean canceled = scope.ctx().isCanceled();
        boolean upstreamFailed = !canceled && scope.fatal() != null;
        if (canceled || upstreamFailed) {
            stopInputs(inChannels);
            skipOutEdges();
            return scope.engine().skippedState(node, seq, canceled ? "运行已取消" : "上游失败已跳过");
        }
        log.warn("数据流节点执行失败: {} ({})", nodeName, node.getType(), e);
        String policy = scope.failurePolicy();
        if ("SKIP".equals(policy)) {
            finishOutEdges();
        } else if ("SKIP_BRANCH".equals(policy)) {
            skipOutEdges();
        } else {
            abortOutEdges(e);
            scope.fail(e);
        }
        stopInputs(inChannels);
        return scope.engine().failedState(node, nodeName, seq, executionStart(), executionStartMillis(),
                takenRows(inChannels), errorText(e));
    }

    /**
     * 构造跳过终态：停止入边、标记出边跳过
     *
     * @param message    跳过原因
     * @param inChannels 入边通道
     * @return 节点终态
     */
    private NodeRunState skipState(String message, List<EdgeChannel> inChannels) {
        stopInputs(inChannels);
        skipOutEdges();
        return scope.engine().skippedState(node, seq, message);
    }

    /**
     * 停止全部入边（下游短路：上游后续推送被丢弃）
     *
     * @param inChannels 入边通道
     */
    private void stopInputs(List<EdgeChannel> inChannels) {
        for (EdgeChannel channel : inChannels) {
            channel.stop();
        }
    }

    /**
     * 全部出边标记跳过（下游按空流已跳过传播）
     */
    private void skipOutEdges() {
        for (DfEdgeSpec edge : outEdges) {
            scope.channel(edge.getId()).finishSkipped();
        }
    }

    /**
     * 全部出边正常结束（SKIP 策略：失败节点向下游发布空流）
     */
    private void finishOutEdges() {
        for (DfEdgeSpec edge : outEdges) {
            scope.channel(edge.getId()).finish();
        }
    }

    /**
     * 全部出边异常终止（ABORT 策略：下游等待方收到失败原因）
     *
     * @param failure 失败原因
     */
    private void abortOutEdges(Throwable failure) {
        for (DfEdgeSpec edge : outEdges) {
            scope.channel(edge.getId()).abort(failure);
        }
    }

    /**
     * 入边已消费行数合计
     *
     * @param inChannels 入边通道
     * @return 行数
     */
    private static long takenRows(List<EdgeChannel> inChannels) {
        long total = 0;
        for (EdgeChannel channel : inChannels) {
            total += channel.takenRows();
        }
        return total;
    }

    /**
     * 构造成功终态
     *
     * @param start       开始时间
     * @param startMillis 开始毫秒
     * @param rowsIn      输入行数
     * @param rowsOut     输出行数
     * @param sampleId    样例ID（可空）
     * @return 节点终态
     */
    private NodeRunState successState(LocalDateTime start, long startMillis, long rowsIn, long rowsOut,
                                      Long sampleId) {
        LocalDateTime end = LocalDateTime.now();
        return new NodeRunState(node.getId(), node.getType(), nodeName, seq, DfNodeRunStatusEnum.SUCCESS,
                start, end, (int) (System.currentTimeMillis() - startMillis), rowsIn, rowsOut, 1, null, sampleId);
    }

    /**
     * 静默关闭数据集（释放失败不影响收尾）
     *
     * @param dataSet 数据集
     */
    private static void closeQuietly(DataSet dataSet) {
        try {
            dataSet.close();
        } catch (Exception ignored) {
            // 释放失败不影响收尾
        }
    }

    /**
     * 推完产物后释放行数据（预览模式跳过：节点产物需供回读展示）
     *
     * @param dataSet 数据集
     */
    private void releaseRows(DataSet dataSet) {
        if (scope.ctx().isPreview()) {
            return;
        }
        try {
            dataSet.releaseRows();
        } catch (Exception ignored) {
            // 释放失败不影响收尾
        }
    }

    /**
     * 异常文本（空消息兜底类名）
     *
     * @param e 异常
     * @return 可展示文本
     */
    private static String errorText(Throwable e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }

    /**
     * 叶子抽干结果
     *
     * @param rows     抽干行数
     * @param sampleId 样例ID（可空）
     */
    private record DrainResult(long rows, Long sampleId) {
    }

    /**
     * 入边数据集包装：按节点类型决定"开始执行"触发点——流式节点在首次真正取到一批数据时回调，
     * 内存型节点在全部输入耗尽（数据到齐）时回调；空流与跳过路径不触发
     */
    private static final class FirstBatchHookDataSet implements DataSet {
        /**
         * 被包装数据集
         */
        private final DataSet delegate;
        /**
         * 触发回调
         */
        private final Runnable onTrigger;
        /**
         * true=输入耗尽时触发；false=首次取到数据批时触发
         */
        private final boolean triggerOnExhaust;
        /**
         * 是否已触发
         */
        private boolean triggered;

        /**
         * 构造入边数据集包装
         *
         * @param delegate        被包装数据集
         * @param onTrigger       触发回调
         * @param triggerOnExhaust true=输入耗尽时触发；false=首次取到数据批时触发
         */
        FirstBatchHookDataSet(DataSet delegate, Runnable onTrigger, boolean triggerOnExhaust) {
            this.delegate = delegate;
            this.onTrigger = onTrigger;
            this.triggerOnExhaust = triggerOnExhaust;
        }

        /**
         * 列结构（委托；列结构握手不代表已开始处理数据）
         *
         * @return 列结构
         */
        @Override
        public List<ColumnSchema> columns() {
            return delegate.columns();
        }

        /**
         * 批迭代器（委托；按触发模式在首次取数或输入耗尽时回调一次）
         *
         * @return 批迭代器
         */
        @Override
        public Iterator<Batch> batches() {
            Iterator<Batch> iterator = delegate.batches();
            return new Iterator<>() {
                @Override
                public boolean hasNext() {
                    boolean has = iterator.hasNext();
                    if (!has && triggerOnExhaust) {
                        trigger();
                    }
                    return has;
                }

                @Override
                public Batch next() {
                    Batch batch = iterator.next();
                    if (!triggerOnExhaust) {
                        trigger();
                    }
                    return batch;
                }
            };
        }

        /**
         * 回调只触发一次
         */
        private void trigger() {
            if (!triggered) {
                triggered = true;
                onTrigger.run();
            }
        }

        @Override
        public long estimatedRows() {
            return delegate.estimatedRows();
        }

        @Override
        public long consumedRows() {
            return delegate.consumedRows();
        }

        @Override
        public void close() {
            delegate.close();
        }

        @Override
        public void releaseRows() {
            delegate.releaseRows();
        }
    }
}

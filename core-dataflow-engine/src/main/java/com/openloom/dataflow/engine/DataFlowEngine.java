package com.openloom.dataflow.engine;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.NodeRegistry;
import com.openloom.dataflow.spi.DfNodeRunStatusEnum;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * 数据流执行引擎：推模型调度——每个节点一个虚拟线程，节点之间只经连线通道（{@link EdgeChannel}）
 * 传递数据批；上游读一批主动交给下游，下游慢则自然反压上游线程。
 * <p>三通道模型：数据集只在连线间流动（{@link DataSet}），变量只在 {@link DataFlowContext#vars()}，
 * 触发上下文由 {@link TriggerContext} 承载；引擎不感知入口形态（API/定时/手动）。</p>
 * <p>失败策略：ABORT（默认，整体中止）/ SKIP（失败节点向下游发布空流继续）/ SKIP_BRANCH（失败节点下游整支跳过）。
 * 取消按通道等待切片轮询生效。</p>
 *
 * @since 0.0.1
 */
@Slf4j
@Component
public class DataFlowEngine {
    /**
     * 顶层运行共享虚拟线程执行器：虚拟线程执行器无常驻线程，进程级复用以省去每次运行的创建与关闭
     */
    private static final ExecutorService RUN_EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();
    /**
     * 写节点全局排他锁：目标可静态确定时持共享读锁（多个写节点可并行），
     * 目标无法确定时持排他写锁（与所有写节点串行）
     */
    private final ReentrantReadWriteLock globalWriteLock = new ReentrantReadWriteLock();
    /**
     * 写节点按目标互斥的许可表：同键单许可排队串行，不同键并行执行；
     * 条目带引用计数，最后一个使用者释放后移除，避免目标表多时永久累积
     */
    private final Map<String, PermitEntry> writePermits = new ConcurrentHashMap<>();
    /**
     * 写节点等待互斥票据的轮询切片（毫秒）：等待期间按该粒度检查运行取消与超时，
     * 使排队中的写节点能随运行取消退出，而不是只能等线程中断
     */
    private static final long WRITE_WAIT_SLICE_MILLIS = 200L;
    /**
     * 节点注册表
     */
    @Inject
    private NodeRegistry registry;
    /**
     * 属性 schema 规则执行器（与前端属性面板同源）
     */
    @Inject
    private SchemaRuleValidator schemaRuleValidator;

    /**
     * 节点注册表（服务层下发 nodeTypes 元数据用）
     *
     * @return 注册表
     */
    public NodeRegistry registry() {
        return registry;
    }

    /**
     * 校验定义合法性（类型已注册、配置合法、连线 arity 匹配、无环）
     *
     * @param definition 数据流定义
     * @throws BusinessException 不合法时
     */
    public void validate(DfDefinition definition) {
        validate(definition, false);
    }

    /**
     * 校验定义合法性（携带子流程嵌套信息：循环容器内部流程与主图规则可不同）
     *
     * @param definition 数据流定义
     * @param nested     是否位于循环容器内部流程
     * @throws BusinessException 不合法时
     */
    public void validate(DfDefinition definition, boolean nested) {
        buildPlan(definition, nested, null);
    }

    /**
     * 执行数据流
     *
     * @param definition 数据流定义（已发布版本快照或草稿）
     * @param ctx        运行上下文（含触发身份/变量/限额/授权数据源）
     * @return 运行汇总结果
     */
    public RunOutcome run(DfDefinition definition, DataFlowContext ctx) {
        return run(definition, ctx, null);
    }

    /**
     * 执行数据流（带运行监听器：计划/节点开始/节点终态/连线走通/变量更新回调）
     *
     * @param definition 数据流定义（已发布版本快照或草稿）
     * @param ctx        运行上下文（含触发身份/变量/限额/授权数据源）
     * @param listener   运行监听器，可空
     * @return 运行汇总结果
     */
    public RunOutcome run(DfDefinition definition, DataFlowContext ctx, DataFlowRunListener listener) {
        return run(compile(definition), definition, ctx, listener);
    }

    /**
     * 执行数据流（复用已编译计划：跳过二次结构校验与拓扑排序）
     *
     * @param plan       已编译执行计划（须与定义对应）
     * @param definition 数据流定义（已发布版本快照或草稿）
     * @param ctx        运行上下文（含触发身份/变量/限额/授权数据源）
     * @param listener   运行监听器，可空
     * @return 运行汇总结果
     */
    public RunOutcome run(Plan plan, DfDefinition definition, DataFlowContext ctx, DataFlowRunListener listener) {
        long tStart = System.currentTimeMillis();
        injectPredefinedVars(definition, ctx);
        long tInject = System.currentTimeMillis();
        ctx.attachListener(listener);
        if (listener != null) {
            listener.onPlan(plan.layers());
        }
        long tPlanDone = System.currentTimeMillis();
        var scope = new RunScope(this, plan, ctx, listener, 0, null, null, RUN_EXECUTOR);
        long tScope = System.currentTimeMillis();
        RunOutcome outcome = scope.execute();
        // 性能埋点：引擎启动各段与执行耗时（DEBUG 级别按需开启）
        log.debug("[DF-PERF] engine inject={}ms planCb={}ms scopeInit={}ms execute={}ms",
                tInject - tStart, tPlanDone - tInject, tScope - tPlanDone,
                System.currentTimeMillis() - tScope);
        return outcome;
    }

    /**
     * 统计运行读写行数并回填流式节点输出行数。
     * <p>流式节点在 handle 返回时行数未知（rowsOut=-1），须在数据实际消费完成后调用本方法重算；
     * 运行结束汇总与接口输出提取后的重算共用同一口径。</p>
     *
     * @param ctx    运行上下文（节点产物须未释放）
     * @param states 节点执行结果
     * @return 行数汇总与回填后的节点结果
     */
    public RowsTally tally(DataFlowContext ctx, List<NodeRunState> states) {
        long rowsRead = 0;
        long rowsWritten = 0;
        List<NodeRunState> filled = new ArrayList<>(states.size());
        for (NodeRunState state : states) {
            NodeRunState current = state;
            if (state.status() == DfNodeRunStatusEnum.SUCCESS) {
                NodeHandler handler = registry.contains(state.nodeType()) ? registry.get(state.nodeType()) : null;
                long rows = state.rowsOut();
                if (handler != null && rows < 0) {
                    // 惰性数据源未预知行数：取主输出已消费计数（产物释放前有效）
                    List<DataSet> outputs = ctx.nodeResult(state.nodeId());
                    if (outputs != null && !outputs.isEmpty()) {
                        rows = outputs.getFirst().consumedRows();
                        current = new NodeRunState(state.nodeId(), state.nodeType(), state.nodeName(),
                                state.seq(), state.status(), state.startedAt(), state.endedAt(),
                                state.durationMs(), state.rowsIn(), rows, state.attempt(),
                                state.errorMessage(), state.samplePayloadId());
                    }
                }
                if (handler != null && rows > 0) {
                    if ("read".equals(handler.group())) {
                        rowsRead += rows;
                    } else if (handler.write()) {
                        rowsWritten += rows;
                    }
                }
            }
            filled.add(current);
        }
        return new RowsTally(rowsRead, rowsWritten, List.copyOf(filled));
    }

    /**
     * 编译执行计划（校验定义合法性并做拓扑分层；循环容器在进入迭代前编译一次供复用）
     *
     * @param definition 数据流定义
     * @return 执行计划
     * @throws BusinessException 定义不合法时
     */
    public Plan compile(DfDefinition definition) {
        return compile(definition, false);
    }

    /**
     * 编译执行计划（携带子流程嵌套信息：循环容器内部流程与主图规则可不同）
     *
     * @param definition 数据流定义
     * @param nested     是否位于循环容器内部流程
     * @return 执行计划
     * @throws BusinessException 定义不合法时
     */
    public Plan compile(DfDefinition definition, boolean nested) {
        return buildPlan(definition, nested, null);
    }

    /**
     * 收集模式构建执行计划（问题逐条记录、不中断，供 AI 生成与画布校验使用）
     *
     * @param definition 数据流定义
     * @param nested     是否位于循环容器内部流程
     * @param collector  问题收集器（非 null）
     * @return 执行计划；存在问题时返回 null
     */
    public Plan buildPlanCollect(DfDefinition definition, boolean nested, ValidationReport.Collector collector) {
        return buildPlan(definition, nested, collector);
    }

    /**
     * 注入节点预定义变量：在拓扑调度之前执行，下游节点无需连线即可按变量名引用。
     *
     * @param definition 数据流定义
     * @param ctx        运行上下文
     */
    private void injectPredefinedVars(DfDefinition definition, DataFlowContext ctx) {
        for (DfNodeSpec node : definition.getNodes()) {
            NodeHandler handler = registry.contains(node.getType()) ? registry.get(node.getType()) : null;
            if (handler == null) {
                continue;
            }
            Map<String, Object> vars = handler.predefinedVars(
                    node.getProperties() == null ? Map.of() : node.getProperties());
            if (vars == null || vars.isEmpty()) {
                continue;
            }
            for (Map.Entry<String, Object> entry : vars.entrySet()) {
                if (entry.getKey() == null || entry.getKey().isBlank()) {
                    continue;
                }
                ctx.setVar(entry.getKey().trim(), entry.getValue());
            }
        }
    }

    /**
     * 写节点按目标许可条目：单许可信号量 + 使用者引用计数（归零即从表中移除）
     */
    private static final class PermitEntry {
        private final Semaphore permit = new Semaphore(1);
        private final java.util.concurrent.atomic.AtomicInteger refs = new java.util.concurrent.atomic.AtomicInteger();
    }

    /**
     * 写节点互斥票据：全局锁 + 按目标许可（非按目标的节点无许可）
     *
     * @param lock  全局锁（读锁=可并行，写锁=独占）
     * @param key   目标许可键（非按目标时为空）
     * @param entry 目标许可条目（非按目标时为空）
     */
    record WriteTicket(Lock lock, String key, PermitEntry entry) {
    }

    /**
     * 获取写节点互斥票据：目标可静态确定时持共享读锁并占据该目标的单许可；
     * 目标无法确定时持排他写锁，与所有写节点串行。
     * <p>子流程（循环容器内部流程）内的写节点与主图写节点走同一套加锁规则：循环容器本身不是写节点，
     * 父节点也不持票据，因此不存在读→写锁升级；「目标无法确定」的嵌套写节点同样持全局写锁，
     * 保证「与所有写节点串行」的语义不被子流程插队破坏。</p>
     * <p>等待按 {@link #WRITE_WAIT_SLICE_MILLIS} 切片重试：每片检查运行取消与排队超时
     * （{@link DataFlowContext#getWriteLockTimeoutMillis()}），超时抛业务异常使节点失败，
     * 避免运行取消失效时写节点无限排队、虚拟线程与连接一起滞留。</p>
     *
     * @param handler    节点处理器
     * @param properties 节点配置
     * @param nodeCtx    节点上下文（取消标记与排队超时来源）
     * @return 互斥票据
     * @throws InterruptedException 等待期间线程被中断
     */
    WriteTicket acquireWriteTicket(NodeHandler handler, Map<String, Object> properties, NodeContext nodeCtx)
            throws InterruptedException {
        String nodeName = nodeCtx.nodeName();
        long timeoutMillis = nodeCtx.flow().getWriteLockTimeoutMillis();
        long deadline = timeoutMillis > 0 ? System.currentTimeMillis() + timeoutMillis : Long.MAX_VALUE;
        String key = handler.writeMutexKey(properties);
        if (key == null || key.isBlank()) {
            if (globalWriteLock.getReadHoldCount() > 0) {
                // 已持读锁的线程再申请写锁会自锁：明确失败而非静默降级或永久等待
                throw new BusinessException("节点[" + nodeName + "]无法申请全局写锁：当前线程已持有全局读锁，"
                        + "写节点内部不允许再执行目标不可确定的写节点");
            }
            Lock lock = globalWriteLock.writeLock();
            if (!awaitLock(lock, deadline, nodeCtx, nodeName, "全局写锁（写入目标无法静态确定）")) {
                throw writeWaitTimeout(nodeName, "全局写锁（写入目标无法静态确定）", timeoutMillis);
            }
            return new WriteTicket(lock, null, null);
        }
        Lock lock = globalWriteLock.readLock();
        if (!awaitLock(lock, deadline, nodeCtx, nodeName, "全局读锁")) {
            throw writeWaitTimeout(nodeName, "全局读锁", timeoutMillis);
        }
        PermitEntry entry = null;
        try {
            entry = writePermits.compute(key, (k, old) -> {
                PermitEntry current = old == null ? new PermitEntry() : old;
                current.refs.incrementAndGet();
                return current;
            });
            if (!awaitPermit(entry, deadline, nodeCtx, nodeName, key)) {
                throw writeWaitTimeout(nodeName, "目标[" + key + "]写许可", timeoutMillis);
            }
            return new WriteTicket(lock, key, entry);
        } catch (RuntimeException | InterruptedException e) {
            if (entry != null) {
                // 未拿到许可：只退还引用计数，不能释放从未获取的信号量
                dropPermitRef(key, entry);
            }
            lock.unlock();
            throw e;
        }
    }

    /**
     * 按切片等待全局锁：每片先检查运行取消，再按剩余时间尝试加锁
     *
     * @param lock     全局锁
     * @param deadline 排队截止时刻（{@link Long#MAX_VALUE} 表示不限）
     * @param nodeCtx  节点上下文
     * @param nodeName 节点名称（错误信息）
     * @param what     等待对象说明（错误信息）
     * @return 取到锁返回 true；超过截止时刻返回 false
     * @throws InterruptedException 等待期间线程被中断
     */
    private boolean awaitLock(Lock lock, long deadline, NodeContext nodeCtx, String nodeName, String what)
            throws InterruptedException {
        while (true) {
            checkWaitCanceled(nodeCtx, nodeName, what);
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0) {
                return false;
            }
            if (lock.tryLock(Math.min(remaining, WRITE_WAIT_SLICE_MILLIS), TimeUnit.MILLISECONDS)) {
                return true;
            }
        }
    }

    /**
     * 按切片等待目标许可：每片先检查运行取消，再按剩余时间尝试获取
     *
     * @param entry    目标许可条目
     * @param deadline 排队截止时刻
     * @param nodeCtx  节点上下文
     * @param nodeName 节点名称（错误信息）
     * @param key      目标许可键
     * @return 取到许可返回 true；超过截止时刻返回 false
     * @throws InterruptedException 等待期间线程被中断
     */
    private boolean awaitPermit(PermitEntry entry, long deadline, NodeContext nodeCtx, String nodeName, String key)
            throws InterruptedException {
        String what = "目标[" + key + "]写许可";
        while (true) {
            checkWaitCanceled(nodeCtx, nodeName, what);
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0) {
                return false;
            }
            if (entry.permit.tryAcquire(Math.min(remaining, WRITE_WAIT_SLICE_MILLIS), TimeUnit.MILLISECONDS)) {
                return true;
            }
        }
    }

    /**
     * 排队期间响应运行取消：取消后不再等待，直接失败退出
     *
     * @param nodeCtx  节点上下文
     * @param nodeName 节点名称
     * @param what     等待对象说明
     */
    private void checkWaitCanceled(NodeContext nodeCtx, String nodeName, String what) {
        if (nodeCtx.isCanceled()) {
            throw new BusinessException("节点[" + nodeName + "]运行已取消，停止等待" + what);
        }
    }

    /**
     * 构造写节点排队超时异常（节点失败而非无限等待）
     *
     * @param nodeName      节点名称
     * @param what          等待对象说明
     * @param timeoutMillis 排队超时（毫秒）
     * @return 业务异常
     */
    private BusinessException writeWaitTimeout(String nodeName, String what, long timeoutMillis) {
        return new BusinessException("节点[" + nodeName + "]等待" + what + "超时（已等待 "
                + (timeoutMillis > 0 ? timeoutMillis + " 毫秒" : "超过上限")
                + "），已按失败结束以避免无限排队；可调整配置项 " + ConfigKey.DATAFLOW_WRITE_LOCK_TIMEOUT_SECONDS);
    }

    /**
     * 归还目标许可并递减引用计数，最后一个使用者释放后移除表项（重建条目等价于全新单许可）
     *
     * @param key   目标许可键
     * @param entry 目标许可条目
     */
    private void releasePermitRef(String key, PermitEntry entry) {
        entry.permit.release();
        dropPermitRef(key, entry);
    }

    /**
     * 仅递减许可条目引用计数（未取到许可时的回滚路径：不得释放从未获取的信号量）
     *
     * @param key   目标许可键
     * @param entry 目标许可条目
     */
    private void dropPermitRef(String key, PermitEntry entry) {
        writePermits.computeIfPresent(key, (k, current) -> {
            if (current != entry) {
                return current;
            }
            return current.refs.decrementAndGet() <= 0 ? null : current;
        });
    }

    /**
     * 释放写节点互斥票据（先还目标许可，再放全局锁）
     *
     * @param ticket 票据（可空）
     */
    void releaseWriteTicket(WriteTicket ticket) {
        if (ticket == null) {
            return;
        }
        if (ticket.entry() != null) {
            releasePermitRef(ticket.key(), ticket.entry());
        }
        if (ticket.lock() != null) {
            ticket.lock().unlock();
        }
    }

    /**
     * 构造节点失败结果
     *
     * @param node        节点定义
     * @param nodeName    节点名称
     * @param seq         序号
     * @param start       开始时间
     * @param startMillis 开始毫秒
     * @param rowsIn      输入行数
     * @param message     错误信息
     * @return 节点结果
     */
    NodeRunState failedState(DfNodeSpec node, String nodeName, int seq, LocalDateTime start,
                                     long startMillis, long rowsIn, String message) {
        return new NodeRunState(node.getId(), node.getType(), nodeName, seq, DfNodeRunStatusEnum.FAILED,
                start, LocalDateTime.now(), (int) (System.currentTimeMillis() - startMillis),
                rowsIn, -1, 1, message, null);
    }

    /**
     * 构造节点等待插件结果（插件节点未装载；不按失败传播，下游按跳过处理）
     *
     * @param node    节点定义
     * @param nodeName 节点名称
     * @param seq     序号
     * @param message 原因
     * @return 节点结果
     */
    NodeRunState waitingPluginState(DfNodeSpec node, String nodeName, int seq, String message) {
        LocalDateTime now = LocalDateTime.now();
        return new NodeRunState(node.getId(), node.getType(), nodeName, seq, DfNodeRunStatusEnum.WAITING_PLUGIN,
                now, now, 0, -1, -1, 0, message, null);
    }

    /**
     * 构造节点跳过结果
     *
     * @param node    节点定义
     * @param seq     序号
     * @param message 跳过原因
     * @return 节点结果
     */
    NodeRunState skippedState(DfNodeSpec node, int seq, String message) {        LocalDateTime now = LocalDateTime.now();
        String name = node.getName() == null || node.getName().isBlank() ? node.getType() : node.getName();
        return new NodeRunState(node.getId(), node.getType(), name, seq, DfNodeRunStatusEnum.SKIPPED,
                now, now, 0, -1, -1, 0, message, null);
    }

    /**
     * 异常文本（空消息兜底类名）
     *
     * @param e 异常
     * @return 可展示文本
     */
    private String errorText(Throwable e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }

    /**
     * 构建并校验执行计划（拓扑分层）
     *
     * @param definition 数据流定义
     * @param nested     是否位于循环容器内部流程
     * @param collector  问题收集器（null=抛异常模式；非 null=收集模式，问题逐条记录）
     * @return 执行计划（收集模式存在问题时返回 null）
     * @throws BusinessException 定义不合法时（仅抛异常模式）
     */
    private Plan buildPlan(DfDefinition definition, boolean nested, ValidationReport.Collector collector) {
        if (definition == null || definition.getNodes() == null || definition.getNodes().isEmpty()) {
            fail(collector, ValidationReport.CODE_STRUCTURE, null, null, "数据流定义为空：至少需要一个节点");
            return null;
        }
        Map<String, DfNodeSpec> byId = new LinkedHashMap<>();
        for (DfNodeSpec node : definition.getNodes()) {
            if (node.getId() == null || node.getId().isBlank()) {
                fail(collector, ValidationReport.CODE_STRUCTURE, null, null, "数据流存在未设置ID的节点");
                continue;
            }
            if (byId.putIfAbsent(node.getId(), node) != null) {
                fail(collector, ValidationReport.CODE_STRUCTURE, node.getId(), null,
                        "数据流节点ID重复: " + node.getId());
                continue;
            }
            if (node.getType() == null || node.getType().isBlank()) {
                fail(collector, ValidationReport.CODE_STRUCTURE, node.getId(), null,
                        "节点[" + node.getId() + "]未设置类型");
                continue;
            }
            if (!registry.contains(node.getType())) {
                fail(collector, ValidationReport.CODE_STRUCTURE, node.getId(), null,
                        "未知的数据流节点类型[" + node.getType() + "]，请检查定义或确认对应扩展已装载");
                continue;
            }
            NodeHandler handler = registry.get(node.getType());
            // schema 规则先执行：required/visibleWhen/字段规则与前端属性面板同源
            schemaRuleValidator.validateCollect(node, handler, collector);
            try {
                handler.validate(node.getProperties() == null ? Map.of() : node.getProperties(), nested);
            } catch (RuntimeException e) {
                if (collector == null) {
                    throw e;
                }
                collector.add(ValidationReport.CODE_PROPERTY, node.getId(), null, ValidationReport.describe(e));
            }
        }
        List<DfEdgeSpec> edges = definition.getEdges() == null ? List.of() : definition.getEdges();
        Map<String, List<DfEdgeSpec>> incoming = new LinkedHashMap<>();
        Map<String, List<DfEdgeSpec>> outgoing = new LinkedHashMap<>();
        for (DfEdgeSpec edge : edges) {
            DfNodeSpec source = byId.get(edge.getSource());
            DfNodeSpec target = byId.get(edge.getTarget());
            if (source == null || target == null) {
                fail(collector, ValidationReport.CODE_STRUCTURE, null, null, "连线[" + edge.getId() + "]端点不存在: "
                        + edge.getSource() + " → " + edge.getTarget());
                continue;
            }
            if (!registry.contains(source.getType()) || !registry.contains(target.getType())) {
                // 端点类型未注册已在节点遍历时记录问题，跳过避免级联误报
                continue;
            }
            if (registry.get(source.getType()).decorative() || registry.get(target.getType()).decorative()) {
                fail(collector, ValidationReport.CODE_STRUCTURE, null, null, "装饰节点不支持连线: 连线[" + edge.getId() + "] "
                        + displayName(source) + " → " + displayName(target));
                continue;
            }
            int sourcePort = edge.sourcePortOrDefault();
            int targetPort = edge.targetPortOrDefault();
            int outArity = registry.get(source.getType()).outputArity();
            int inArity = registry.get(target.getType()).inputArity();
            if (sourcePort < 0 || sourcePort >= outArity) {
                fail(collector, ValidationReport.CODE_STRUCTURE, edge.getSource(), null,
                        "连线[" + edge.getId() + "]输出端口越界: 节点[" + edge.getSource()
                                + "]输出端口数=" + outArity);
                continue;
            }
            if (targetPort < 0 || targetPort >= inArity) {
                fail(collector, ValidationReport.CODE_STRUCTURE, edge.getTarget(), null,
                        "连线[" + edge.getId() + "]输入端口越界: 节点[" + edge.getTarget()
                                + "]输入端口数=" + inArity);
                continue;
            }
            incoming.computeIfAbsent(edge.getTarget(), key -> new ArrayList<>()).add(edge);
            outgoing.computeIfAbsent(edge.getSource(), key -> new ArrayList<>()).add(edge);
        }
        // 装饰节点（备注说明等）不参与拓扑与执行
        List<DfNodeSpec> execNodes = new ArrayList<>();
        for (DfNodeSpec node : definition.getNodes()) {
            if (node.getType() != null && registry.contains(node.getType())
                    && !registry.get(node.getType()).decorative()) {
                execNodes.add(node);
            }
        }
        if (execNodes.isEmpty()) {
            fail(collector, ValidationReport.CODE_STRUCTURE, null, null,
                    "数据流没有可执行节点（备注说明等装饰节点不参与执行）");
            return null;
        }
        for (DfNodeSpec node : execNodes) {
            NodeHandler handler = registry.get(node.getType());
            int actualIn = incoming.getOrDefault(node.getId(), List.of()).size();
            if (handler.reusableInputs() && handler.inputArity() > 0) {
                if (actualIn < 1) {
                    fail(collector, ValidationReport.CODE_STRUCTURE, node.getId(), null,
                            "节点[" + displayName(node) + "]至少需要 1 条输入连线，实际 " + actualIn);
                }
            } else if (actualIn != handler.inputArity()) {
                fail(collector, ValidationReport.CODE_STRUCTURE, node.getId(), null,
                        "节点[" + displayName(node) + "]输入连线数应为 "
                                + handler.inputArity() + "，实际 " + actualIn);
            }
            int actualOut = outgoing.getOrDefault(node.getId(), List.of()).size();
            if (!handler.reusableOutputs() && actualOut > handler.outputArity()) {
                fail(collector, ValidationReport.CODE_STRUCTURE, node.getId(), null,
                        "节点[" + displayName(node) + "]输出连线数不能超过 "
                                + handler.outputArity() + "，实际 " + actualOut);
            }
        }
        List<List<DfNodeSpec>> layers = kahnLayers(execNodes, incoming, outgoing);
        int processed = layers.stream().mapToInt(List::size).sum();
        if (processed < execNodes.size()) {
            fail(collector, ValidationReport.CODE_STRUCTURE, null, null,
                    "数据流存在环路，无法执行（节点数=" + execNodes.size()
                            + "，可拓扑节点=" + processed + "）");
            return null;
        }
        if (collector != null && !collector.isEmpty()) {
            return null;
        }
        return new Plan(layers, incoming, outgoing, List.copyOf(edges), definition.getFailurePolicy());
    }

    /**
     * 记录或抛出问题（collector 为 null 时按原语义抛业务异常，非 null 时记录后继续）
     *
     * @param collector 问题收集器（null=抛异常模式）
     * @param code      问题分类
     * @param nodeId    节点ID
     * @param field     属性名
     * @param message   问题说明
     */
    private void fail(ValidationReport.Collector collector, String code, String nodeId, String field, String message) {
        if (collector == null) {
            throw new BusinessException(message);
        }
        collector.add(code, nodeId, field, message);
    }

    /**
     * Kahn 拓扑分层
     *
     * @param nodes    节点清单
     * @param incoming 入边表
     * @param outgoing 出边表
     * @return 各层节点
     */
    private List<List<DfNodeSpec>> kahnLayers(List<DfNodeSpec> nodes,
                                              Map<String, List<DfEdgeSpec>> incoming,
                                              Map<String, List<DfEdgeSpec>> outgoing) {
        Map<String, Integer> indegree = new HashMap<>();
        for (DfNodeSpec node : nodes) {
            indegree.put(node.getId(), incoming.getOrDefault(node.getId(), List.of()).size());
        }
        List<DfNodeSpec> current = new ArrayList<>();
        for (DfNodeSpec node : nodes) {
            if (indegree.get(node.getId()) == 0) {
                current.add(node);
            }
        }
        List<List<DfNodeSpec>> layers = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        while (!current.isEmpty()) {
            layers.add(List.copyOf(current));
            List<DfNodeSpec> next = new ArrayList<>();
            for (DfNodeSpec node : current) {
                visited.add(node.getId());
                for (DfEdgeSpec edge : outgoing.getOrDefault(node.getId(), List.of())) {
                    int left = indegree.merge(edge.getTarget(), -1, Integer::sum);
                    if (left == 0) {
                        next.add(nodeById(nodes, edge.getTarget()));
                    }
                }
            }
            current = next;
        }
        return layers;
    }

    /**
     * 按ID取节点
     *
     * @param nodes 节点清单
     * @param id    节点ID
     * @return 节点
     */
    private DfNodeSpec nodeById(List<DfNodeSpec> nodes, String id) {
        for (DfNodeSpec node : nodes) {
            if (node.getId().equals(id)) {
                return node;
            }
        }
        throw new BusinessException("节点不存在: " + id);
    }

    /**
     * 节点展示名
     *
     * @param node 节点
     * @return 名称或ID
     */
    private String displayName(DfNodeSpec node) {
        return node.getName() == null || node.getName().isBlank() ? node.getId() : node.getName();
    }

    /**
     * 执行计划
     *
     * @param layers        拓扑分层
     * @param incoming      入边表
     * @param outgoing      出边表
     * @param edges         连线清单（通道装配用）
     * @param failurePolicy 失败策略
     */
    public record Plan(List<List<DfNodeSpec>> layers,
                Map<String, List<DfEdgeSpec>> incoming,
                Map<String, List<DfEdgeSpec>> outgoing,
                List<DfEdgeSpec> edges,
                String failurePolicy) {
    }

    /**
     * 行数汇总结果
     *
     * @param rowsRead    读取总行数
     * @param rowsWritten 写入总行数
     * @param states      回填输出行数后的节点结果
     */
    public record RowsTally(long rowsRead, long rowsWritten, List<NodeRunState> states) {
    }
}

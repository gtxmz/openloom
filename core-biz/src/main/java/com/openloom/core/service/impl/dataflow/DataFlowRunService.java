package com.openloom.core.service.impl.dataflow;

import com.openloom.dataflow.spi.DfRunStatusEnum;
import com.openloom.dataflow.spi.DfOwnerTypeEnum;
import com.openloom.dataflow.spi.DfLogLevelEnum;
import com.openloom.dataflow.spi.DfNodeRunStatusEnum;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.dataflow.engine.*;
import com.openloom.dataflow.engine.node.NodeScene;
import com.openloom.dataflow.engine.node.builtin.DfApiOutNode;
import com.openloom.core.dataflow.engine.DfTableColumnsEnricher;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.domain.dataflow.*;
import com.openloom.core.domain.dataflow.proxy.SysDataFlowRunEntityProxy;
import com.openloom.core.domain.dyapi.SysDyApiEntity;
import com.openloom.core.kernel.security.LoginType;
import com.openloom.core.domain.task.SysTaskEntity;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.cluster.ILeaderService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.dataflow.IDataFlowRunService;
import com.openloom.core.service.impl.log.PayloadStore;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.constant.JobName;
import com.openloom.core.utils.ContextUtils;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Destroy;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.scheduling.ScheduledAnno;
import org.noear.solon.scheduling.scheduled.manager.IJobManager;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 数据处理流运行服务：统一执行入口（动态接口/定时任务/试运行共用），负责上下文装配、运行记录落库与取消。
 *
 * @since 0.0.1
 */
@Component
@XSlf4j
public class DataFlowRunService extends BaseService<SysDataFlowRunEntity, SysDataFlowRunEntityProxy>
        implements IDataFlowRunService, TableSyncProvider {
    /**
     * 需要随启动期自动同步表结构的实体
     */
    public static final Class<?>[] SYNC_TABLES = {SysDataFlowRunEntity.class, SysDataFlowRunNodeEntity.class,
            SysDataFlowRunLogEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    /**
     * 运行日志查询上限（与落库器单次运行日志上限一致）
     */
    private static final int RUN_LOG_LIMIT = 2000;
    /**
     * 失联判定：心跳停止超过该秒数视为节点已中断（运行中心跳 5 秒一次，与前端"疑似中断"60 秒口径一致）
     */
    private static final int STALE_HEARTBEAT_SECONDS = 60;
    /**
     * 运行失联回收周期（每分钟一次）：启动回收一次后由该任务周期回收卡死/其它节点中断的运行记录
     */
    private static final String RECLAIM_CRON = "0 0/1 * * * ? *";
    /**
     * 节点预览的虚拟节点ID
     */
    private static final String PREVIEW_NODE_ID = "preview";
    /**
     * 节点预览默认行数
     */
    private static final int PREVIEW_DEFAULT_ROWS = 50;
    /**
     * 节点预览最大行数
     */
    private static final int PREVIEW_MAX_ROWS = 200;
    /**
     * 节点预览默认超时（秒）
     */
    private static final int PREVIEW_DEFAULT_TIMEOUT = 15;
    /**
     * 节点预览最大超时（秒）
     */
    private static final int PREVIEW_MAX_TIMEOUT = 60;
    /**
     * 试运行样例最大行数（与引擎样例落盘口径一致）
     */
    private static final int SAMPLE_ROWS = 20;
    /**
     * 异步运行线程池（API 入口 asyncEnabled / 超时转后台）：有界队列 + 拒绝即报繁忙，
     * 队列长度与拒绝计数随日志输出（懒创建，停机时由 {@link #shutdownAsyncPool()} 收口）
     */
    private volatile ThreadPoolExecutor asyncPool;
    /**
     * 运行调优键：物化预算与推模型通道参数（每次运行一次批量读取）
     */
    private static final List<String> RUN_SETTING_KEYS = List.of(
            ConfigKey.DATAFLOW_MATERIALIZE_MAX_ROWS,
            ConfigKey.DATAFLOW_MATERIALIZE_MAX_MB,
            ConfigKey.DATAFLOW_EDGE_QUEUE_CAPACITY,
            ConfigKey.DATAFLOW_EDGE_STALL_SECONDS,
            ConfigKey.DATAFLOW_CANCEL_GRACE_SECONDS,
            ConfigKey.DATAFLOW_WRITE_COMMIT_ROWS,
            ConfigKey.DATAFLOW_RUN_TIMEOUT_SECONDS,
            ConfigKey.DATAFLOW_WRITE_LOCK_TIMEOUT_SECONDS);
    /**
     * 异步运行池默认队列容量（有界：积压上限可控，超限直接拒绝而不是无界堆积运行上下文）
     */
    private static final int ASYNC_QUEUE_DEFAULT_CAPACITY = 256;
    /**
     * 异步运行池队列容量上限（防止误配置成事实上的无界队列）
     */
    private static final int ASYNC_QUEUE_MAX_CAPACITY = 10_000;
    /**
     * 异步运行池停机等待在跑运行结束的时长（秒），超时强制中断
     */
    private static final int ASYNC_SHUTDOWN_GRACE_SECONDS = 30;
    /**
     * 停机标记：置位后不再接收新的异步运行
     */
    private volatile boolean asyncAccepting = true;
    /**
     * 异步运行拒绝计数（队列满或停机后拒绝的调用次数）
     */
    private final AtomicLong asyncRejected = new AtomicLong();
    /**
     * 执行引擎
     */
    @Inject
    private DataFlowEngine engine;
    /**
     * 定义校验器（结构 + 场景规则）
     */
    @Inject
    private DefinitionValidator validator;
    /**
     * 正文转存（试运行样例、超大输出摘要）
     */
    @Inject
    private PayloadStore payloadStore;
    /**
     * 参数配置（物化预算上限从平台配置读取，数据库值优先）
     */
    @Inject
    private IConfigService configService;
    /**
     * 定时任务管理器（运行失联回收任务注册）
     */
    @Inject
    private IJobManager jobManager;
    /**
     * 集群主节点服务（运行失联回收仅由主节点执行）
     */
    @Inject
    private ILeaderService leaderService;
    /**
     * 运行中实例：运行ID → 上下文（取消请求按此发出取消标记）
     */
    private final Map<Long, DataFlowContext> activeRuns = new ConcurrentHashMap<>();

    /**
     * 启动回收：心跳已停止超过 {@link #STALE_HEARTBEAT_SECONDS} 秒的 RUNNING 运行记录标为失败，
     * 并注册分钟级回收任务（集群仅主节点注册），避免只在启动时回收一次。
     * 按心跳而非全表判定，集群下不会误杀其他节点正在运行的实例（其心跳每 5 秒刷新一次）。
     */
    @Init
    public void reclaimInterruptedRuns() {
        reclaimOnce();
        registerReclaimJob();
    }

    /**
     * 注册分钟级回收任务：所有节点统一注册，是否执行由协调层按 LEADER_ONLY 认领决定，进程内只注册一次
     */
    private void registerReclaimJob() {
        try {
            if (jobManager.jobExists(JobName.DATAFLOW_RUN_RECLAIM)) {
                return;
            }
            var scheduled = new ScheduledAnno()
                    .name(JobName.DATAFLOW_RUN_RECLAIM)
                    .cron(RECLAIM_CRON)
                    .enable(true)
                    .zone("Asia/Shanghai");
            jobManager.jobAdd(JobName.DATAFLOW_RUN_RECLAIM, scheduled, _ -> reclaimOnce());
        } catch (Exception e) {
            log.warn("注册数据流运行回收任务失败", e);
        }
    }

    /**
     * 回收一轮失联运行：心跳超时的 RUNNING 记录置 FAILED 并释放运行记录，防止永久 RUNNING；
     * 本机仍持有运行上下文的（节点卡死但调度线程仍在）一并置取消标记，让节点线程尽快退出
     */
    private void reclaimOnce() {
        try {
            // 仅主节点执行回收，避免多节点同时扫描/更新相互覆盖
            if (!leaderService.isLeader()) {
                return;
            }
            var now = LocalDateTime.now();
            var deadline = now.minusSeconds(STALE_HEARTBEAT_SECONDS);
            var staleIds = db.queryable(SysDataFlowRunEntity.class)
                    .configure(c -> c.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                    .where(r -> {
                        r.status().eq(DfRunStatusEnum.RUNNING);
                        r.and(() -> {
                            r.heartbeatAt().lt(deadline);
                            r.or(() -> {
                                // 无心跳的遗留行（升级前/极早期中断）以开始时间判断，避免误杀刚落库、心跳尚未产生的实例
                                r.heartbeatAt().isNull();
                                r.startedAt().lt(deadline);
                            });
                        });
                    })
                    .select(r -> r.id())
                    .toList();
            if (staleIds.isEmpty()) {
                return;
            }
            var rows = db.updatable(SysDataFlowRunEntity.class)
                    .where(r -> r.id().in(staleIds))
                    .where(r -> r.status().eq(DfRunStatusEnum.RUNNING))
                    .setColumns(r -> {
                        r.status().set(DfRunStatusEnum.FAILED);
                        r.endedAt().set(now);
                        r.errorMessage().set("运行心跳超时（节点已中断或卡死），已由回收任务标记失败");
                        r.currentNodeId().set((String) null);
                        r.currentNodeName().set((String) null);
                    })
                    .executeRows();
            for (Long id : staleIds) {
                var ctx = activeRuns.get(id);
                if (ctx != null) {
                    // 本机残留上下文：取消后节点在批次边界退出，线程不悬挂
                    ctx.cancel();
                }
            }
            if (rows > 0) {
                log.warn("回收中断的数据流运行实例 {} 条", rows);
            }
        } catch (Exception e) {
            log.warn("回收遗留数据流运行实例失败", e);
        }
    }

    @Override
    public SysDataFlowTestResultDTO testRun(SysDataFlowTestRunDTO dto) {
        AssertUtils.notEmpty(dto.getDefinition(), "数据处理流定义不能为空");
        var definition = validator.validate(enrichFlowForRun(dto.getDefinition()), parseScene(dto.getScene()));
        var user = AuthSupport.getUserInfo();
        var trigger = TriggerContext.manual(AuthSupport.getLoginId(), user == null ? null : user.getName(),
                AuthSupport.getCompId(), ContextUtils.getIp(), dto.getInputVars());
        var samples = new LinkedHashMap<String, String>();
        var sink = (DataFlowContext.SampleSink) (nodeId, text) -> {
            var fileId = payloadStore.write(PayloadStore.LogType.DF,
                    dto.getId() == null ? 0L : dto.getId(), null, LocalDateTime.now(), PayloadStore.Field.BODY, text);
            // 小样例直接内联随结果返回，超阈值只落盘（避免试运行响应过大）
            if (!payloadStore.thresholdHit(text)) {
                samples.put(nodeId, text);
            }
            return fileId;
        };
        var settings = configService.getStrings(RUN_SETTING_KEYS);
        var ctx = new DataFlowContext(trigger, null, validator.collectDatasourceRefs(definition),
                RunLimits.forTestRun(), budgetOf(settings), sink);
        applyRunTuning(ctx, settings);
        ctx.setDryRun(true);
        long start = System.currentTimeMillis();
        RunOutcome outcome;
        ApiOutPreview apiOutPreview = null;
        Map<String, List<SysDataFlowPreviewResultDTO.PreviewColumn>> nodeColumns;
        try {
            outcome = engine.run(definition, ctx);
            // 输出列结构须在 closeAll 清空节点产物前采集（部分失败时已完成节点仍有输出）
            nodeColumns = collectNodeColumns(ctx);
            // 接口输出节点已在运行中收集返回行，试运行直接读取收集结果生成样例
            var apiOutId = validator.apiOutNodeId(definition);
            if (apiOutId != null && outcome.getStatus() == DfRunStatusEnum.SUCCESS) {
                apiOutPreview = previewApiOut(ctx, definition, apiOutId, sink);
            }
            outcome = retally(ctx, outcome);
        } finally {
            ctx.closeAll();
        }
        var result = new SysDataFlowTestResultDTO();
        result.setStatus(outcome.getStatus());
        result.setErrorMessage(outcome.getErrorMessage());
        result.setFailNodeId(outcome.getFailNodeId());
        result.setDurationMs(System.currentTimeMillis() - start);
        result.setRowsRead(outcome.getRowsRead());
        result.setRowsWritten(outcome.getRowsWritten());
        result.setNodes(withApiOutPreview(outcome.getNodeStates(), apiOutPreview).stream().map(this::toNodeDto).toList());
        result.setSamples(samples);
        result.setLogs(ctx.logs());
        result.setVars(new LinkedHashMap<>(ctx.vars()));
        result.setNodeColumns(nodeColumns);
        result.setVarTypes(collectVarTypes(ctx.vars()));
        return result;
    }

    /**
     * 采集节点输出列结构（须在 closeAll 清空节点产物前调用）
     *
     * @param ctx 运行上下文
     * @return 节点ID → 首输出端口列结构；无输出的节点不出现
     */
    private Map<String, List<SysDataFlowPreviewResultDTO.PreviewColumn>> collectNodeColumns(DataFlowContext ctx) {
        var columnsByNode = new LinkedHashMap<String, List<SysDataFlowPreviewResultDTO.PreviewColumn>>();
        ctx.nodeResults().forEach((nodeId, outputs) -> {
            if (outputs == null || outputs.isEmpty() || outputs.getFirst() == null) {
                return;
            }
            var columns = outputs.getFirst().columns();
            if (columns == null || columns.isEmpty()) {
                return;
            }
            columnsByNode.put(nodeId, columns.stream()
                    .map(column -> new SysDataFlowPreviewResultDTO.PreviewColumn(column.name(), column.kind().name(),
                            column.physicalType()))
                    .toList());
        });
        return columnsByNode;
    }

    /**
     * 采集变量通道快照的运行时类型（值非 null 才有类型可判）
     *
     * @param vars 变量通道快照
     * @return 变量名 → Java 简单类名
     */
    private Map<String, String> collectVarTypes(Map<String, Object> vars) {
        var types = new LinkedHashMap<String, String>();
        vars.forEach((name, value) -> {
            if (value != null) {
                types.put(name, value.getClass().getSimpleName());
            }
        });
        return types;
    }

    @Override
    public SysDataFlowPreviewResultDTO preview(SysDataFlowPreviewDTO dto) {
        AssertUtils.notNull(dto, "预览请求不能为空");
        var handler = engine.registry().get(dto.getNodeType());
        AssertUtils.notNull(handler, "不支持的节点类型: " + dto.getNodeType());
        AssertUtils.isTrue(handler.previewable(), "节点[" + handler.displayName() + "]不支持数据预览");
        AssertUtils.isTrue(handler.inputArity() == 0, "仅支持无上游输入的节点预览（如数据库查询）");
        AssertUtils.isFalse(handler.write(), "写节点不支持预览");
        int rows = dto.getLimit() == null ? PREVIEW_DEFAULT_ROWS
                : Math.clamp(dto.getLimit(), 1, PREVIEW_MAX_ROWS);
        int timeout = dto.getTimeoutSeconds() == null ? PREVIEW_DEFAULT_TIMEOUT
                : Math.clamp(dto.getTimeoutSeconds(), 1, PREVIEW_MAX_TIMEOUT);
        var properties = new LinkedHashMap<>(
                dto.getProperties() == null ? Map.of() : dto.getProperties());
        properties.put("timeoutSeconds", timeout);
        var enriched = DfTableColumnsEnricher.enrichNodeProperties(dto.getNodeType(), handler.displayName(), properties);
        if (!enriched.failures().isEmpty()) {
            throw new BusinessException("列结构固化失败：" + String.join("；", enriched.failures()));
        }
        var node = new DfNodeSpec();
        node.setId(PREVIEW_NODE_ID);
        node.setType(dto.getNodeType());
        node.setName(handler.displayName());
        node.setProperties(properties);
        var definition = new DfDefinition();
        definition.setNodes(new ArrayList<>(List.of(node)));
        definition.setEdges(new ArrayList<>());
        engine.validate(definition);
        var user = AuthSupport.getUserInfo();
        var trigger = TriggerContext.manual(AuthSupport.getLoginId(), user == null ? null : user.getName(),
                AuthSupport.getCompId(), ContextUtils.getIp(), dto.getInputVars());
        var dsRef = properties.get("dsRef") == null ? "" : String.valueOf(properties.get("dsRef")).trim();
        var settings = configService.getStrings(RUN_SETTING_KEYS);
        var ctx = new DataFlowContext(trigger, null, Set.of(dsRef), new RunLimits(rows, 0L, 0),
                budgetOf(settings), null);
        applyRunTuning(ctx, settings);
        ctx.setPreview(true);
        // 预览的 timeoutSeconds 下沉为运行级总超时：节点级超时之外再兜底，防止卡死把预览请求线程挂住
        ctx.setRunTimeoutMillis(timeout * 1000L);
        long start = System.currentTimeMillis();
        var result = new SysDataFlowPreviewResultDTO();
        result.setColumns(new ArrayList<>());
        result.setRows(new ArrayList<>());
        try {
            var outcome = engine.run(definition, ctx);
            result.setDurationMs(System.currentTimeMillis() - start);
            result.setMissingVars(new ArrayList<>(ctx.getMissingVars()));
            var previewAttrs = ctx.getPreviewAttrs();
            if (previewAttrs.get("rawBody") instanceof String rawBody) {
                result.setRawBody(rawBody);
            }
            if (previewAttrs.get("extractedJson") instanceof String extractedJson) {
                result.setExtractedJson(extractedJson);
            }
            if (outcome.getStatus() != DfRunStatusEnum.SUCCESS) {
                result.setErrorMessage(outcome.getErrorMessage());
                return result;
            }
            var outputs = ctx.nodeResult(PREVIEW_NODE_ID);
            if (outputs == null || outputs.isEmpty() || outputs.getFirst() == null) {
                return result;
            }
            var dataSet = outputs.getFirst();
            var columns = dataSet.columns();
            result.setColumns(columns.stream()
                    .map(column -> new SysDataFlowPreviewResultDTO.PreviewColumn(column.name(),
                            column.kind().name(), column.physicalType()))
                    .toList());
            var previewRows = new ArrayList<Map<String, Object>>();
            var iterator = BatchIterators.toRows(dataSet);
            while (iterator.hasNext() && previewRows.size() < rows) {
                var row = iterator.next();
                var map = new LinkedHashMap<String, Object>();
                for (int i = 0; i < columns.size() && i < row.size(); i++) {
                    map.put(columns.get(i).name(), row.get(i));
                }
                previewRows.add(map);
            }
            result.setRows(previewRows);
            return result;
        } finally {
            ctx.closeAll();
        }
    }

    /**
     * 试运行前富化内联流定义的列结构快照；固化失败直接报错（设计态暴露数据源不可用等问题）
     *
     * @param flowJson 流定义 JSON
     * @return 富化后的流定义 JSON
     */
    private String enrichFlowForRun(String flowJson) {
        var enriched = DfTableColumnsEnricher.enrich(flowJson);
        if (!enriched.failures().isEmpty()) {
            throw new BusinessException("列结构固化失败：" + String.join("；", enriched.failures()));
        }
        return enriched.flowJson();
    }

    @Override
    public SysDataFlowRunResultDTO runDefinition(FlowRunSpec spec) {
        long totalStart = System.currentTimeMillis();
        var prepared = prepareRun(spec);
        long prepareDone = System.currentTimeMillis();
        var result = executeRun(prepared);
        // 性能埋点：运行总入口（准备+执行）耗时（DEBUG 级别按需开启）
        log.debug("[DF-PERF] run total={}ms prepare={}ms execute={}ms owner={}",
                System.currentTimeMillis() - totalStart, prepareDone - totalStart,
                System.currentTimeMillis() - prepareDone, spec.ownerType());
        return result;
    }

    @Override
    public Long runDefinitionAsync(FlowRunSpec spec) {
        var prepared = prepareRun(spec);
        if (!asyncAccepting) {
            asyncRejected.incrementAndGet();
            throw new BusinessException("服务正在停机，暂不接受新的数据处理流异步运行，请稍后重试");
        }
        try {
            asyncPool().execute(() -> executeRunAsIdentity(prepared));
        } catch (RejectedExecutionException e) {
            // 队列满：明确告知调用方繁忙（带队列观测值），不静默丢弃也不无限排队
            long rejected = asyncRejected.incrementAndGet();
            log.warn("数据流异步运行被拒绝（{}）：runId={} 并发池={} 队列={}/{} 累计拒绝={}",
                    e.getMessage(), prepared.run().getId(), asyncPoolSize(), asyncQueueSize(),
                    asyncQueueCapacity(), rejected);
            throw new BusinessException("数据处理流异步执行繁忙：排队已满（队列 "
                    + asyncQueueSize() + "/" + asyncQueueCapacity() + "，并发 " + asyncPoolSize()
                    + "），请稍后重试或关闭接口的异步模式");
        }
        return prepared.run().getId();
    }

    /**
     * 取（或懒创建）异步运行执行器：线程数与队列容量按平台配置，缺省 max(4, CPU*2) / 256；
     * 队列满时抛出拒绝异常由调用方转为「繁忙」业务异常
     *
     * @return 有界队列线程池
     */
    private ThreadPoolExecutor asyncPool() {
        var pool = asyncPool;
        if (pool != null) {
            return pool;
        }
        synchronized (this) {
            if (asyncPool == null) {
                asyncPool = createAsyncPool();
            }
            return asyncPool;
        }
    }

    /**
     * 创建异步运行执行器：核心线程数可配置（空闲 60 秒回收），队列有界，拒绝即抛出（由调用方转繁忙）
     *
     * @return 有界队列线程池
     */
    private ThreadPoolExecutor createAsyncPool() {
        int processors = Runtime.getRuntime().availableProcessors();
        int poolSize = Math.max(4, processors * 2);
        int queueCapacity = ASYNC_QUEUE_DEFAULT_CAPACITY;
        try {
            var settings = configService.getStrings(List.of(ConfigKey.DATAFLOW_ASYNC_POOL_SIZE, ConfigKey.DATAFLOW_ASYNC_QUEUE_CAPACITY));
            Long configuredSize = parseLong(settings.get(ConfigKey.DATAFLOW_ASYNC_POOL_SIZE));
            if (configuredSize != null && configuredSize > 0) {
                poolSize = (int) Math.min(configuredSize, 256L);
            }
            Long configuredQueue = parseLong(settings.get(ConfigKey.DATAFLOW_ASYNC_QUEUE_CAPACITY));
            if (configuredQueue != null && configuredQueue > 0) {
                queueCapacity = (int) Math.min(configuredQueue, ASYNC_QUEUE_MAX_CAPACITY);
            }
        } catch (Exception e) {
            log.warn("读取数据流异步执行器配置失败，使用默认值：并发={} 队列={}", poolSize, queueCapacity, e);
        }
        //拒绝处理器在 lambda 内引用容量，需固定为 effectively final
        int queueCapacityForMessage = queueCapacity;
        var pool = new ThreadPoolExecutor(poolSize, poolSize, 60L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(queueCapacity), runnable -> {
                    var thread = new Thread(runnable, "dataflow-async");
                    thread.setDaemon(true);
                    return thread;
                }, (runnable, executor) -> {
                    throw new RejectedExecutionException("队列容量 " + queueCapacityForMessage + " 已满");
                });
        pool.allowCoreThreadTimeOut(true);
        log.info("数据流异步执行器已创建：并发={} 队列容量={}", poolSize, queueCapacity);
        return pool;
    }

    /**
     * 异步执行器并发线程数（0=尚未创建）
     *
     * @return 线程数
     */
    private int asyncPoolSize() {
        var pool = asyncPool;
        return pool == null ? 0 : pool.getPoolSize();
    }

    /**
     * 异步执行器当前排队任务数
     *
     * @return 队列长度
     */
    private int asyncQueueSize() {
        var pool = asyncPool;
        return pool == null ? 0 : pool.getQueue().size();
    }

    /**
     * 异步执行器队列容量
     *
     * @return 容量
     */
    private int asyncQueueCapacity() {
        var pool = asyncPool;
        return pool == null ? ASYNC_QUEUE_DEFAULT_CAPACITY : pool.getQueue().size() + pool.getQueue().remainingCapacity();
    }

    /**
     * 异步执行器观测值（并发/活跃/排队/累计拒绝），供运维排查积压
     *
     * @return 观测摘要
     */
    public String asyncPoolStats() {
        var pool = asyncPool;
        if (pool == null) {
            return "asyncPool=未创建 rejected=" + asyncRejected.get();
        }
        return "asyncPool size=" + pool.getPoolSize() + " active=" + pool.getActiveCount()
                + " queue=" + pool.getQueue().size() + "/" + asyncQueueCapacity()
                + " rejected=" + asyncRejected.get() + " shutdown=" + pool.isShutdown();
    }

    /**
     * 停机收口：先停止接收新的异步运行，再 shutdown 等待在跑运行结束，超时强制中断并让节点按取消语义退出
     */
    @Destroy
    public void shutdownAsyncPool() {
        asyncAccepting = false;
        var pool = asyncPool;
        asyncPool = null;
        if (pool == null) {
            return;
        }
        String stats = "size=" + pool.getPoolSize() + " queue=" + pool.getQueue().size()
                + " rejected=" + asyncRejected.get();
        pool.shutdown();
        try {
            if (!pool.awaitTermination(ASYNC_SHUTDOWN_GRACE_SECONDS, TimeUnit.SECONDS)) {
                log.warn("数据流异步执行器停机超时（{}秒），强制中断在跑运行：{}",
                        ASYNC_SHUTDOWN_GRACE_SECONDS, stats);
                pool.shutdownNow();
            }
        } catch (InterruptedException e) {
            pool.shutdownNow();
            Thread.currentThread().interrupt();
        }
        // 仍在跑的运行上下文置取消标记，节点在批次边界退出（运行记录由启动期回收任务收口）
        for (var ctx : activeRuns.values()) {
            ctx.cancel();
        }
        log.info("数据流异步执行器已停止：{}", stats);
    }

    /**
     * 一次运行的准备态：校验、落 RUNNING 运行记录（执行前阶段）
     *
     * @param trigger        触发上下文
     * @param run            运行记录（内存构造，由落库器异步写入）
     * @param definition     本次执行使用的图定义
     * @param plan           已编译执行计划（运行侧复用，免二次编译）
     * @param datasourceRefs 授权数据源白名单
     * @param startMillis    开始毫秒
     */
    private record PreparedRun(TriggerContext trigger, SysDataFlowRunEntity run, DfDefinition definition,
                               DataFlowEngine.Plan plan, Set<String> datasourceRefs, long startMillis) {
    }

    /**
     * 校验宿主定义并落 RUNNING 记录
     *
     * @param spec 运行规格
     * @return 准备态
     */
    private PreparedRun prepareRun(FlowRunSpec spec) {
        AssertUtils.notNull(spec, "运行规格不能为空");
        AssertUtils.notNull(spec.trigger(), "触发上下文不能为空");
        AssertUtils.isTrue(spec.ownerType() != null && spec.ownerId() != null, "数据处理流运行宿主不能为空");
        long prepareStart = System.currentTimeMillis();
        var scene = spec.ownerType() == DfOwnerTypeEnum.TASK ? NodeScene.TASK : NodeScene.API;
        // 一次编译：校验得到的执行计划直接交给引擎，避免准备与执行各编译一次
        var compiled = validator.validateAndCompile(spec.definition(), scene);
        long compileDone = System.currentTimeMillis();
        var definition = compiled.definition();
        var trigger = spec.trigger();
        var start = LocalDateTime.now();
        var run = new SysDataFlowRunEntity();
        run.setId(IdUtils.getId());
        run.setOwnerType(spec.ownerType());
        run.setOwnerId(spec.ownerId());
        run.setOwnerVersion(spec.ownerVersion());
        run.setTriggerType(trigger.source());
        run.setStatus(DfRunStatusEnum.RUNNING);
        run.setStartedAt(start);
        run.setOperatorId(trigger.operatorId());
        run.setOperatorName(trigger.operatorName());
        run.setTriggerIp(trigger.ip());
        run.setInputParams(trigger.inputVars() == null ? null : JsonUtils.serialize(trigger.inputVars()));
        run.setTaskLogId(trigger.taskLogId());
        run.setCompId(trigger.compId());
        // 运行图快照：与宿主定义版本解耦，支持运行记录页按当时节点/连线还原链路
        run.setGraphSnapshot(buildGraphSnapshot(definition));
        long snapshotDone = System.currentTimeMillis();
        var refs = validator.collectDatasourceRefs(definition);
        long refsDone = System.currentTimeMillis();
        // 性能埋点：定位 prepare 段耗时构成（DEBUG 级别按需开启）
        log.debug("[DF-PERF] runId={} prepare total={}ms compile={}ms snapshot={}ms refs={}ms",
                run.getId(), refsDone - prepareStart, compileDone - prepareStart,
                snapshotDone - compileDone, refsDone - snapshotDone);
        // RUNNING 行由落库器异步写入（引擎启动前入队，先于节点行落库）
        return new PreparedRun(trigger, run, definition, compiled.plan(), refs, System.currentTimeMillis());
    }

    /**
     * 生成运行图快照（仅渲染所需字段：节点位置/尺寸与连线端点，不含节点配置大属性）
     *
     * @param definition 运行定义
     * @return 图快照 JSON
     */
    private String buildGraphSnapshot(DfDefinition definition) {
        var nodes = new ArrayList<Map<String, Object>>();
        if (definition.getNodes() != null) {
            for (var node : definition.getNodes()) {
                var map = new LinkedHashMap<String, Object>();
                map.put("id", node.getId());
                map.put("type", node.getType());
                map.put("name", node.getName());
                map.put("x", node.getX());
                map.put("y", node.getY());
                var properties = node.getProperties();
                if (properties != null) {
                    if (properties.get("width") != null) {
                        map.put("width", properties.get("width"));
                    }
                    if (properties.get("height") != null) {
                        map.put("height", properties.get("height"));
                    }
                }
                nodes.add(map);
            }
        }
        var edges = new ArrayList<Map<String, Object>>();
        if (definition.getEdges() != null) {
            for (var edge : definition.getEdges()) {
                var map = new LinkedHashMap<String, Object>();
                map.put("id", edge.getId());
                map.put("source", edge.getSource());
                map.put("target", edge.getTarget());
                if (edge.getSourcePort() != null) {
                    map.put("sourcePort", edge.getSourcePort());
                }
                if (edge.getTargetPort() != null) {
                    map.put("targetPort", edge.getTargetPort());
                }
                edges.add(map);
            }
        }
        var root = new LinkedHashMap<String, Object>();
        root.put("nodes", nodes);
        root.put("edges", edges);
        root.put("failurePolicy", definition.getFailurePolicy());
        return JsonUtils.serialize(root);
    }

    /**
     * 物化预算（由批量读取的配置值装配，配置中心改值后下一次运行生效）：
     * 键缺失或非正数时回退内置默认 5 万行 / 32MB
     *
     * @param settings 运行调优配置
     * @return 物化预算
     */
    private static MaterializeBudget budgetOf(Map<String, String> settings) {
        return MaterializeBudget.ofMb(parseLong(settings.get(ConfigKey.DATAFLOW_MATERIALIZE_MAX_ROWS)),
                parseDouble(settings.get(ConfigKey.DATAFLOW_MATERIALIZE_MAX_MB)));
    }

    /**
     * 注入推模型运行调优参数（通道队列容量、停滞告警阈值、取消宽限、写入提交行数、运行级总超时）
     *
     * @param ctx      运行上下文
     * @param settings 运行调优配置
     */
    private static void applyRunTuning(DataFlowContext ctx, Map<String, String> settings) {
        Long capacity = parseLong(settings.get(ConfigKey.DATAFLOW_EDGE_QUEUE_CAPACITY));
        ctx.setEdgeQueueCapacity(capacity != null && capacity >= 2 && capacity <= 8 ? capacity.intValue() : 4);
        Long stallSeconds = parseLong(settings.get(ConfigKey.DATAFLOW_EDGE_STALL_SECONDS));
        ctx.setEdgeStallMillis(stallSeconds != null && stallSeconds > 0 ? stallSeconds * 1000L : 0L);
        Long graceSeconds = parseLong(settings.get(ConfigKey.DATAFLOW_CANCEL_GRACE_SECONDS));
        ctx.setCancelGraceMillis(graceSeconds != null && graceSeconds > 0 ? graceSeconds * 1000L : 5_000L);
        Long writeCommitRows = parseLong(settings.get(ConfigKey.DATAFLOW_WRITE_COMMIT_ROWS));
        ctx.setWriteCommitRows(writeCommitRows != null && writeCommitRows > 0 ? writeCommitRows : 0L);
        // 运行级总超时：未配置或非正数视为使用默认值（运行不允许无超时）
        Long runTimeoutSeconds = parseLong(settings.get(ConfigKey.DATAFLOW_RUN_TIMEOUT_SECONDS));
        ctx.setRunTimeoutMillis(runTimeoutSeconds != null && runTimeoutSeconds > 0 ? runTimeoutSeconds * 1000L : 0L);
        // 写节点排队上限：超时即节点失败，避免取消失效时无限排队；未配置按 60 秒
        Long writeLockTimeoutSeconds = parseLong(settings.get(ConfigKey.DATAFLOW_WRITE_LOCK_TIMEOUT_SECONDS));
        ctx.setWriteLockTimeoutMillis(writeLockTimeoutSeconds != null && writeLockTimeoutSeconds > 0
                ? writeLockTimeoutSeconds * 1000L : 60_000L);
    }

    /**
     * 解析配置文本为长整数，缺失或非法时返回 null（与单键读取语义一致）
     *
     * @param value 配置文本
     * @return 长整数或 null
     */
    private static Long parseLong(String value) {
        if (StringUtils.isEmpty(value)) {
            return null;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 解析配置文本为双精度浮点，缺失或非法时返回 null（与单键读取语义一致）
     *
     * @param value 配置文本
     * @return 双精度浮点或 null
     */
    private static Double parseDouble(String value) {
        if (StringUtils.isEmpty(value)) {
            return null;
        }
        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 执行准备态并落运行结果
     *
     * <p>业务耗时只算引擎执行段（{@code engine.run} 返回处截止）；运行记录的排空与落库
     * 交由 {@link #submitFinish} 在虚拟线程中异步执行，不阻塞触发方返回。</p>
     *
     * @param prepared 准备态
     * @return 运行结果
     */
    private SysDataFlowRunResultDTO executeRun(PreparedRun prepared) {
        var run = prepared.run();
        long ctxStart = System.currentTimeMillis();
        // 一次批量读取全部运行调优键（Redis 单次 MGET），配置中心改值后下一次运行生效
        var settings = configService.getStrings(RUN_SETTING_KEYS);
        var ctx = new DataFlowContext(prepared.trigger(), run.getId(), prepared.datasourceRefs(),
                RunLimits.DEFAULT, budgetOf(settings), null);
        applyRunTuning(ctx, settings);
        long ctxDone = System.currentTimeMillis();
        var recorder = new DataFlowRunRecorder(db, run.getId(), run.getCompId());
        // 运行行异步落库：先于 engine.run 触发的节点行入队
        long insertStart = System.currentTimeMillis();
        recorder.insertRunRow(run);
        long insertDone = System.currentTimeMillis();
        activeRuns.put(run.getId(), ctx);
        // 性能埋点：上下文装配（含配置读取）与运行行入队耗时（DEBUG 级别按需开启）
        log.debug("[DF-PERF] runId={} ctxTuning={}ms insertEnqueue={}ms",
                run.getId(), ctxDone - ctxStart, insertDone - insertStart);
        var apiOutId = validator.apiOutNodeId(prepared.definition());
        var outputConfig = apiOutId == null ? null : outputConfigOf(prepared.definition(), apiOutId);
        RunOutcome outcome;
        List<Map<String, Object>> output;
        LocalDateTime execEndAt;
        int execMillis;
        try {
            long engineStart = System.currentTimeMillis();
            outcome = engine.run(prepared.plan(), prepared.definition(), ctx, recorder);
            long engineDone = System.currentTimeMillis();
            // 业务耗时截止于引擎返回：收尾的排空与落库异步执行，不计入 durationMs
            execEndAt = LocalDateTime.now();
            execMillis = (int) Math.min(System.currentTimeMillis() - prepared.startMillis(), Integer.MAX_VALUE);
            output = extractOutput(ctx, apiOutId, outputConfig);
            long extractDone = System.currentTimeMillis();
            // 推模型下节点终态即真实行数，此处仅做纯聚合兜底
            outcome = retally(ctx, outcome);
            long retallyDone = System.currentTimeMillis();
            // 性能埋点：引擎执行段与返回前内存处理耗时（DEBUG 级别按需开启）
            log.debug("[DF-PERF] runId={} engineRun={}ms extract={}ms retally={}ms",
                    run.getId(), engineDone - engineStart, extractDone - engineDone, retallyDone - extractDone);
        } catch (RuntimeException e) {
            // 运行行是异步入队的：先排空再标失败，避免更新 0 行导致记录永久 RUNNING
            recorder.flush();
            markRunFailed(prepared, e);
            closeRecorderAsync(recorder, run.getId());
            throw e;
        } finally {
            // 统一收尾释放节点产物：extractOutput/retally 已按需读过产物，之后不再被运行期逻辑使用；
            // 按「下游全部消费完毕」逐节点提前释放需要图调度保证（多分支/回边/循环下无法安全判定），故不做
            ctx.closeAll();
            activeRuns.remove(run.getId());
        }
        var vars = new LinkedHashMap<>(ctx.vars());
        long finishStart = System.currentTimeMillis();
        submitFinish(prepared, outcome, output, execEndAt, execMillis, recorder, vars);
        // 性能埋点：异步收尾提交耗时（DEBUG 级别按需开启）
        log.debug("[DF-PERF] runId={} submitFinish={}ms", run.getId(), System.currentTimeMillis() - finishStart);
        var result = new SysDataFlowRunResultDTO();
        result.setRunId(run.getId());
        result.setStatus(outcome.getStatus());
        result.setErrorMessage(outcome.getErrorMessage());
        result.setFailNodeId(outcome.getFailNodeId());
        result.setDurationMs((long) execMillis);
        result.setRowsRead(outcome.getRowsRead());
        result.setRowsWritten(outcome.getRowsWritten());
        result.setOutput(output);
        result.setOutputMode(outputConfig == null ? null : outputConfig.mode());
        result.setOutputVars(outputConfig == null ? null : outputConfig.vars());
        result.setVars(vars);
        return result;
    }

    /**
     * 提交异步收尾：排空运行期写入、落库运行结果（虚拟线程，不阻塞触发方返回）
     *
     * @param prepared   准备态
     * @param outcome    引擎结果（已重算行数）
     * @param output     主输出数据（null=宿主无输出定义）
     * @param endedAt    业务执行结束时间
     * @param durationMs 业务执行耗时（毫秒）
     * @param recorder   运行中落库器
     * @param finalVars  运行结束时的最终变量快照
     */
    private void submitFinish(PreparedRun prepared, RunOutcome outcome, List<Map<String, Object>> output,
                              LocalDateTime endedAt, int durationMs, DataFlowRunRecorder recorder,
                              Map<String, Object> finalVars) {
        try {
            Thread.ofVirtual().name("dataflow-finish-" + prepared.run().getId()).start(() ->
                    finishAsync(prepared, outcome, output, endedAt, durationMs, recorder, finalVars));
        } catch (Throwable e) {
            // 虚拟线程创建失败极罕见：回退同步收尾，保证运行记录不滞留
            log.error("数据流异步收尾线程创建失败，改为同步收尾：runId={}", prepared.run().getId(), e);
            finishAsync(prepared, outcome, output, endedAt, durationMs, recorder, finalVars);
        }
    }

    /**
     * 异步收尾：排空运行期写入后落库运行结果；落库失败时兜底标记 FAILED（不覆盖已成功的终态）
     *
     * @param prepared   准备态
     * @param outcome    引擎结果（已重算行数）
     * @param output     主输出数据（null=宿主无输出定义）
     * @param endedAt    业务执行结束时间
     * @param durationMs 业务执行耗时（毫秒）
     * @param recorder   运行中落库器
     * @param finalVars  运行结束时的最终变量快照
     */
    private void finishAsync(PreparedRun prepared, RunOutcome outcome, List<Map<String, Object>> output,
                             LocalDateTime endedAt, int durationMs, DataFlowRunRecorder recorder,
                             Map<String, Object> finalVars) {
        var finished = false;
        try {
            bindFinishIdentity(prepared);
            // 先排空运行期写入（含引擎结束时的最终变量快照），避免收尾写入后又被队列中的旧快照反超
            recorder.flush();
            if (recorder.runRowFailed()) {
                log.error("数据流运行记录写入失败，本次运行可能无法在记录列表展示：runId={}", prepared.run().getId());
            }
            finishRun(prepared.run(), outcome, output, endedAt, durationMs, recorder, finalVars);
            finished = true;
            // finishRun 入队"运行结束"日志后再排空，保证最后一批日志与节点行已落库
            recorder.flush();
        } catch (Throwable e) {
            if (finished) {
                log.error("数据流运行收尾排空失败：runId={}", prepared.run().getId(), e);
            } else {
                log.error("数据流运行收尾落库失败：runId={}", prepared.run().getId(), e);
                markRunFailed(prepared, e);
            }
        } finally {
            recorder.close();
            AuthSupport.clear();
        }
    }

    /**
     * 回填收尾线程的登录/租户身份（虚拟线程不继承请求线程上下文）
     *
     * @param prepared 准备态
     */
    private void bindFinishIdentity(PreparedRun prepared) {
        try {
            var operatorId = prepared.trigger().operatorId();
            if (operatorId != null) {
                AuthSupport.setLoginId(operatorId, LoginType.PC);
                try {
                    var info = AuthSupport.getUserInfo(operatorId);
                    if (info != null) {
                        AuthSupport.setUserInfo(info, false);
                    }
                } catch (Exception ignored) {
                    // 用户已删除等场景下保持仅有登录者ID，不阻断收尾
                }
            }
            if (prepared.run().getCompId() != null) {
                AuthSupport.setCompId(prepared.run().getCompId());
            }
        } catch (Exception e) {
            log.warn("数据流收尾线程身份回填失败：runId={}", prepared.run().getId(), e);
        }
    }

    /**
     * 异常路径异步关闭运行记录器（排空未落库的日志后回收消费线程）
     *
     * @param recorder 运行中落库器
     * @param runId    运行实例ID（线程命名与日志定位）
     */
    private void closeRecorderAsync(DataFlowRunRecorder recorder, Long runId) {
        try {
            Thread.ofVirtual().name("dataflow-close-" + runId).start(() -> {
                try {
                    recorder.close();
                } catch (Throwable e) {
                    log.error("数据流运行记录关闭失败：runId={}", runId, e);
                }
            });
        } catch (Throwable e) {
            log.error("数据流运行记录异步关闭线程创建失败，改为同步关闭：runId={}", runId, e);
            recorder.close();
        }
    }

    /**
     * 数据实际消费后重算行数：流式节点在节点终态时尚未产生行数，须在产物释放前按已消费行数回填
     *
     * @param ctx     运行上下文
     * @param outcome 引擎执行结果
     * @return 行数与节点结果重算后的执行结果
     */
    private RunOutcome retally(DataFlowContext ctx, RunOutcome outcome) {
        var tally = engine.tally(ctx, outcome.getNodeStates());
        return new RunOutcome(outcome.getStatus(), outcome.getErrorMessage(), outcome.getFailNodeId(),
                tally.states(), tally.rowsRead(), tally.rowsWritten());
    }

    /**
     * 后台线程执行：以触发身份回填线程上下文（后台无登录态，仅用于审计与表达式）
     *
     * @param prepared 准备态
     */
    private void executeRunAsIdentity(PreparedRun prepared) {
        var trigger = prepared.trigger();
        try {
            var action = (java.util.function.Supplier<Object>) () -> {
                executeRun(prepared);
                return null;
            };
            if (trigger.operatorId() == null) {
                action.get();
                return;
            }
            AuthSupport.runAs(trigger.operatorId(), () -> {
                try {
                    var info = AuthSupport.getUserInfo(trigger.operatorId());
                    if (info != null) {
                        AuthSupport.setUserInfo(info, false);
                    }
                } catch (Exception ignored) {
                    // 用户已删除等场景下保持仅有登录者ID，不阻断执行
                }
                return action.get();
            });
        } catch (Exception e) {
            log.error("数据处理流后台运行失败：runId={}", prepared.run().getId(), e);
            markRunFailed(prepared, e);
        } finally {
            AuthSupport.clear();
        }
    }

    /**
     * 执行阶段异常时把运行记录标记为失败（避免卡在 RUNNING）
     *
     * @param prepared 准备态
     * @param e        异常
     */
    private void markRunFailed(PreparedRun prepared, Throwable e) {
        try {
            var message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            final var shortened = message.length() > 1000 ? message.substring(0, 1000) : message;
            final var elapsed = (int) Math.min(System.currentTimeMillis() - prepared.startMillis(),
                    Integer.MAX_VALUE);
            var now = LocalDateTime.now();
            // 局部更新：不覆盖运行中已写入的图/变量快照
            db.updatable(SysDataFlowRunEntity.class)
                    .whereById(prepared.run().getId())
                    .setColumns(r -> {
                        r.status().set(DfRunStatusEnum.FAILED);
                        r.endedAt().set(now);
                        r.durationMs().set(elapsed);
                        r.errorMessage().set(shortened);
                        r.currentNodeId().set((String) null);
                        r.currentNodeName().set((String) null);
                    })
                    .executeRows();
            markPendingNodesSkipped(prepared.run().getId(), "运行异常中断");
        } catch (Exception ignored) {
            // 记录更新失败不影响主流程
        }
    }

    @Override
    public boolean cancel(Long runId) {
        if (runId == null) {
            return false;
        }
        // 取消状态落库（集群可见）：运行循环按心跳周期回读运行表状态，非本机发起的运行同样能收到取消；
        // 已终态的运行不被取消覆盖
        var rows = db.updatable(SysDataFlowRunEntity.class)
                .setColumns(r -> {
                    r.status().set(DfRunStatusEnum.CANCELED);
                    r.endedAt().set(LocalDateTime.now());
                })
                .where(r -> r.id().eq(runId))
                .where(r -> r.status().eq(DfRunStatusEnum.RUNNING))
                .executeRows();
        var ctx = activeRuns.get(runId);
        if (ctx == null) {
            return rows > 0;
        }
        // 本机正在运行：直接置取消标记，节点在批次边界立即退出，不必等下一轮状态回读
        ctx.cancel();
        return true;
    }

    @Override
    public EasyPageResult<SysDataFlowRunDTO> getPageList(SysDataFlowRunQuery query) {
        var q = query().whereObject(query);
        if (query.getStartTime() != null) {
            q = q.where(r -> r.startedAt().ge(query.getStartTime()));
        }
        if (query.getEndTime() != null) {
            q = q.where(r -> r.startedAt().le(query.getEndTime()));
        }
        if (query.getSortParam() != null) {
            q = q.orderByObject(true, query.getSortParam());
        } else {
            q = q.orderBy(r -> r.startedAt().desc());
        }
        var page = q.select(SysDataFlowRunDTO.class).toPageResult(query.getPageNum(), query.getPageSize());
        fillOwnerNames(page.getData());
        // 列表不背大字段：图/变量/激活连线仅在详情返回
        page.getData().forEach(row -> {
            row.setGraphSnapshot(null);
            row.setVarsSnapshot(null);
            row.setActiveEdgeIds(null);
        });
        return page;
    }

    @Override
    public SysDataFlowRunDTO getById(Long id) {
        var result = queryById(id, SysDataFlowRunDTO.class);
        AssertUtils.notNull(result, "运行记录ID[" + id + "]不存在");
        fillOwnerNames(List.of(result));
        return result;
    }

    @Override
    public List<SysDataFlowRunNodeDTO> getNodes(Long runId) {
        return db.queryable(SysDataFlowRunNodeEntity.class)
                .where(n -> n.runId().eq(runId))
                .orderBy(n -> n.seq().asc())
                .select(SysDataFlowRunNodeDTO.class)
                .toList();
    }

    @Override
    public List<SysDataFlowRunLogDTO> getLogs(Long runId, Long afterId) {
        AssertUtils.notNull(runId, "运行实例ID不能为空");
        var q = db.queryable(SysDataFlowRunLogEntity.class)
                .where(l -> l.runId().eq(runId));
        if (afterId != null) {
            // 增量锚点取该条日志的事件时刻与ID，复合条件避免同一时刻或乱序落库时漏行
            var anchor = db.queryable(SysDataFlowRunLogEntity.class)
                    .whereById(afterId)
                    .firstOrNull();
            if (anchor != null && anchor.getCreatedAt() != null) {
                var at = anchor.getCreatedAt();
                q = q.where(l -> l.or(() -> {
                    l.createdAt().gt(at);
                    l.and(() -> {
                        l.createdAt().eq(at);
                        l.id().gt(afterId);
                    });
                }));
            } else {
                q = q.where(l -> l.id().gt(afterId));
            }
        }
        return q.orderBy(l -> {
                    l.createdAt().asc();
                    l.id().asc();
                })
                .limit(0, RUN_LOG_LIMIT)
                .select(SysDataFlowRunLogDTO.class)
                .toList();
    }

    @Override
    public String readSample(Long nodeRecordId) {
        var node = db.queryable(SysDataFlowRunNodeEntity.class)
                .whereById(nodeRecordId)
                .firstOrNull();
        AssertUtils.notNull(node, "节点运行记录[" + nodeRecordId + "]不存在");
        AssertUtils.notNull(node.getSamplePayloadId(), "该节点没有样例数据");
        return payloadStore.read(node.getSamplePayloadId());
    }

    /**
     * 落库运行结果：更新运行实例、幂等更新节点级记录（本次未触达的 PENDING 行置 SKIPPED）
     *
     * @param run        运行实例
     * @param outcome    引擎结果
     * @param output     主输出数据（null=宿主无输出定义）
     * @param endedAt    业务执行结束时间
     * @param durationMs 业务执行耗时（毫秒）
     * @param recorder   运行中落库器（激活连线来源，可空）
     * @param finalVars  运行结束时的最终变量（运行期产生的聚合变量以此为准）
     */
    private void finishRun(SysDataFlowRunEntity run, RunOutcome outcome, List<Map<String, Object>> output,
                           LocalDateTime endedAt, int durationMs, DataFlowRunRecorder recorder,
                           Map<String, Object> finalVars) {
        run.setStatus(outcome.getStatus());
        run.setEndedAt(endedAt);
        run.setDurationMs(durationMs);
        run.setRowsRead(outcome.getRowsRead() < 0 ? 0L : outcome.getRowsRead());
        run.setRowsWritten(outcome.getRowsWritten() < 0 ? 0L : outcome.getRowsWritten());
        run.setErrorMessage(outcome.getErrorMessage());
        run.setFailNodeId(outcome.getFailNodeId());
        // 回填运行中累积的激活连线与最终变量快照（以结束时刻变量为准，不取队列弱一致值）
        if (recorder != null) {
            run.setActiveEdgeIds(recorder.activeEdgesJson());
            run.setVarsSnapshot(recorder.snapshotOf(finalVars));
        }
        run.setCurrentNodeId(null);
        run.setCurrentNodeName(null);
        if (output == null) {
            run.setOutputSummary(null);
        } else {
            var summary = JsonUtils.serialize(output);
            if (payloadStore.thresholdHit(summary)) {
                run.setPayloadId(payloadStore.write(PayloadStore.LogType.DF, run.getId(), null, endedAt,
                        PayloadStore.Field.RESULT, summary));
                run.setOutputSummary(JsonUtils.serialize(Map.of("rows", output.size(), "truncated", true)));
            } else {
                run.setOutputSummary(summary);
            }
        }
        // 条件更新：仅当仍为 RUNNING 时落终态，已被取消/回收置终态的运行不被覆盖
        var rows = db.updatable(SysDataFlowRunEntity.class)
                .whereById(run.getId())
                .where(r -> r.status().eq(DfRunStatusEnum.RUNNING))
                .setColumns(r -> {
                    r.status().set(run.getStatus());
                    r.endedAt().set(run.getEndedAt());
                    r.durationMs().set(run.getDurationMs());
                    r.rowsRead().set(run.getRowsRead());
                    r.rowsWritten().set(run.getRowsWritten());
                    r.errorMessage().set(run.getErrorMessage());
                    r.failNodeId().set(run.getFailNodeId());
                    r.currentNodeId().set((String) null);
                    r.currentNodeName().set((String) null);
                    r.varsSnapshot().set(run.getVarsSnapshot());
                    r.activeEdgeIds().set(run.getActiveEdgeIds());
                    r.outputSummary().set(run.getOutputSummary());
                    r.payloadId().set(run.getPayloadId());
                })
                .executeRows();
        var statusOverwritten = rows == 0;
        if (statusOverwritten) {
            log.warn("数据流运行实例[{}]已被取消或回收置为终态，本次收尾结果[{}]不覆盖终态", run.getId(), outcome.getStatus());
        }
        for (var state : outcome.getNodeStates()) {
            updateRunNodeRow(run.getId(), state);
        }
        markPendingNodesSkipped(run.getId(), "未执行（上游未触达）");
        if (recorder != null) {
            recorder.log(outcome.getStatus() == DfRunStatusEnum.SUCCESS ? DfLogLevelEnum.INFO
                            : DfLogLevelEnum.ERROR,
                    "运行结束：" + outcome.getStatus() + "，读取 " + run.getRowsRead() + " 行，写入 "
                            + run.getRowsWritten() + " 行，耗时 " + run.getDurationMs() + "ms"
                            + (outcome.getErrorMessage() == null ? "" : "，原因：" + outcome.getErrorMessage())
                            + (statusOverwritten ? "（终态状态已由取消/回收确定，本次结果未覆盖）" : ""));
        }
    }

    /**
     * 按运行+节点幂等更新节点级记录（运行中未预插时补插）
     *
     * @param runId 运行实例ID
     * @param state 节点执行结果
     */
    private void updateRunNodeRow(Long runId, NodeRunState state) {
        var rows = db.updatable(SysDataFlowRunNodeEntity.class)
                .where(n -> {
                    n.runId().eq(runId);
                    n.nodeId().eq(state.nodeId());
                })
                .setColumns(n -> {
                    n.nodeType().set(state.nodeType());
                    n.nodeName().set(state.nodeName());
                    n.seq().set(state.seq());
                    n.status().set(state.status());
                    n.startedAt().set(state.startedAt());
                    n.endedAt().set(state.endedAt());
                    n.durationMs().set(state.durationMs());
                    n.rowsIn().set(state.rowsIn() < 0 ? null : state.rowsIn());
                    n.rowsOut().set(state.rowsOut() < 0 ? null : state.rowsOut());
                    n.attempt().set(state.attempt());
                    n.errorMessage().set(state.errorMessage());
                    n.samplePayloadId().set(state.samplePayloadId());
                })
                .executeRows();
        if (rows > 0) {
            return;
        }
        var node = new SysDataFlowRunNodeEntity();
        node.setId(IdUtils.getId());
        node.setRunId(runId);
        node.setNodeId(state.nodeId());
        node.setNodeType(state.nodeType());
        node.setNodeName(state.nodeName());
        node.setSeq(state.seq());
        node.setStatus(state.status());
        node.setStartedAt(state.startedAt());
        node.setEndedAt(state.endedAt());
        node.setDurationMs(state.durationMs());
        node.setRowsIn(state.rowsIn() < 0 ? null : state.rowsIn());
        node.setRowsOut(state.rowsOut() < 0 ? null : state.rowsOut());
        node.setAttempt(state.attempt());
        node.setErrorMessage(state.errorMessage());
        node.setSamplePayloadId(state.samplePayloadId());
        db.insertable(node).executeRows();
    }

    /**
     * 把运行中仍为 PENDING 的节点行置为 SKIPPED（结束/异常时未触达的节点）
     *
     * @param runId   运行实例ID
     * @param message 跳过原因
     */
    private void markPendingNodesSkipped(Long runId, String message) {
        var rows = db.updatable(SysDataFlowRunNodeEntity.class)
                .where(n -> {
                    n.runId().eq(runId);
                    n.status().eq(DfNodeRunStatusEnum.PENDING);
                })
                .setColumns(n -> {
                    n.status().set(DfNodeRunStatusEnum.SKIPPED);
                    n.endedAt().set(LocalDateTime.now());
                    n.errorMessage().set(message);
                })
                .executeRows();
        if (rows > 0) {
            log.debug("数据流运行 {} 有 {} 个未触达节点置为跳过", runId, rows);
        }
    }

    /**
     * 解析「接口输出」节点配置
     *
     * @param def      运行定义
     * @param apiOutId 接口输出节点ID
     * @return 输出配置
     */
    private DfApiOutNode.OutputConfig outputConfigOf(DfDefinition def, String apiOutId) {
        var node = findNode(def, apiOutId);
        return DfApiOutNode.readConfig(node == null ? Map.of() : node.getProperties());
    }

    /**
     * 按「接口输出」节点配置取响应数据（无输出定义/变量模式返回 null）
     * <p>推模型下返回行已由接口输出节点在运行中收集，这里只做读取。</p>
     *
     * @param ctx      运行上下文
     * @param apiOutId 接口输出节点ID（null=宿主无输出节点）
     * @param config   输出配置（null=无输出节点）
     * @return 输出行清单；无输出定义返回 null
     */
    private List<Map<String, Object>> extractOutput(DataFlowContext ctx, String apiOutId,
                                                    DfApiOutNode.OutputConfig config) {
        if (apiOutId == null || config == null) {
            return null;
        }
        if (DfApiOutNode.MODE_VARS.equals(config.mode())) {
            return null;
        }
        var result = ctx.apiOutResult(apiOutId);
        return result == null ? List.of() : result.rows();
    }

    /**
     * 试运行「接口输出」预览：直接读取运行中收集的返回行（节点必然执行，无需二次提取）。
     *
     * @param ctx      运行上下文
     * @param def      运行定义
     * @param apiOutId 接口输出节点ID
     * @param sink     样例落盘回调
     * @return 预览结果；变量模式返回 null
     */
    private ApiOutPreview previewApiOut(DataFlowContext ctx, DfDefinition def, String apiOutId,
                                        DataFlowContext.SampleSink sink) {
        var config = outputConfigOf(def, apiOutId);
        if (config == null || !DfApiOutNode.MODE_DATA.equals(config.mode())) {
            return null;
        }
        var result = ctx.apiOutResult(apiOutId);
        if (result == null) {
            return new ApiOutPreview(apiOutId, 0, 0, null);
        }
        var rows = result.rows();
        long rowsIn = Math.max(result.rowsIn(), rows.size());
        var sampleRows = rows.size() > SAMPLE_ROWS ? rows.subList(0, SAMPLE_ROWS) : rows;
        Long sampleId = sampleRows.isEmpty() ? null : sink.store(apiOutId, JsonUtils.serialize(sampleRows));
        return new ApiOutPreview(apiOutId, rowsIn, rows.size(), sampleId);
    }

    /**
     * 用接口输出预览回填节点结果（行数与样例），其余节点原样保留
     *
     * @param states  引擎节点结果
     * @param preview 接口输出预览（null=不回填）
     * @return 节点结果
     */
    private List<NodeRunState> withApiOutPreview(List<NodeRunState> states, ApiOutPreview preview) {
        if (preview == null) {
            return states;
        }
        return states.stream().map(state -> preview.nodeId().equals(state.nodeId())
                ? new NodeRunState(state.nodeId(), state.nodeType(), state.nodeName(), state.seq(), state.status(),
                state.startedAt(), state.endedAt(), state.durationMs(), preview.rowsIn(), preview.rowsOut(),
                state.attempt(), state.errorMessage(),
                state.samplePayloadId() != null ? state.samplePayloadId() : preview.samplePayloadId())
                : state).toList();
    }

    /**
     * 试运行「接口输出」预览结果
     *
     * @param nodeId          接口输出节点ID
     * @param rowsIn          上游返回行数
     * @param rowsOut         实际返回行数
     * @param samplePayloadId 样例数据转存ID
     */
    private record ApiOutPreview(String nodeId, long rowsIn, long rowsOut, Long samplePayloadId) {
    }

    /**
     * 按节点ID查找定义中的节点
     *
     * @param def    定义
     * @param nodeId 节点ID
     * @return 节点，不存在时为 null
     */
    private DfNodeSpec findNode(DfDefinition def, String nodeId) {
        if (def.getNodes() == null) {
            return null;
        }
        for (var node : def.getNodes()) {
            if (nodeId.equals(node.getId())) {
                return node;
            }
        }
        return null;
    }

    /**
     * 解析场景参数（空=API）
     *
     * @param scene 场景文本
     * @return 场景
     */
    private NodeScene parseScene(String scene) {
        if (StringUtils.isEmpty(scene)) {
            return NodeScene.API;
        }
        try {
            return NodeScene.valueOf(scene.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BusinessException("不支持的数据处理流场景: " + scene);
        }
    }

    /**
     * 回填运行记录的宿主名称（动态接口/定时任务）
     *
     * @param rows 运行记录
     */
    private void fillOwnerNames(List<SysDataFlowRunDTO> rows) {
        var apiIds = rows.stream()
                .filter(row -> row.getOwnerType() == DfOwnerTypeEnum.API)
                .map(SysDataFlowRunDTO::getOwnerId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        var taskIds = rows.stream()
                .filter(row -> row.getOwnerType() == DfOwnerTypeEnum.TASK)
                .map(SysDataFlowRunDTO::getOwnerId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<Long, String> nameById = new HashMap<>();
        if (!apiIds.isEmpty()) {
            var apis = db.queryable(SysDyApiEntity.class)
                    .where(a -> a.id().in(apiIds))
                    .select(a -> a.FETCHER.id().name())
                    .toList();
            for (var api : apis) {
                nameById.put(api.getId(), api.getName());
            }
        }
        if (!taskIds.isEmpty()) {
            var tasks = db.queryable(SysTaskEntity.class)
                    .where(t -> t.id().in(taskIds))
                    .select(t -> t.FETCHER.id().name())
                    .toList();
            for (var task : tasks) {
                nameById.put(task.getId(), task.getName());
            }
        }
        rows.forEach(row -> row.setOwnerName(
                row.getOwnerId() == null ? null : nameById.get(row.getOwnerId())));
    }

    /**
     * 节点执行结果转 DTO
     *
     * @param state 节点执行结果
     * @return 节点 DTO
     */
    private SysDataFlowRunNodeDTO toNodeDto(NodeRunState state) {
        var dto = new SysDataFlowRunNodeDTO();
        dto.setNodeId(state.nodeId());
        dto.setNodeType(state.nodeType());
        dto.setNodeName(state.nodeName());
        dto.setSeq(state.seq());
        dto.setStatus(state.status());
        dto.setStartedAt(state.startedAt());
        dto.setEndedAt(state.endedAt());
        dto.setDurationMs(state.durationMs());
        dto.setRowsIn(state.rowsIn() < 0 ? null : state.rowsIn());
        dto.setRowsOut(state.rowsOut() < 0 ? null : state.rowsOut());
        dto.setAttempt(state.attempt());
        dto.setErrorMessage(state.errorMessage());
        dto.setSamplePayloadId(state.samplePayloadId());
        return dto;
    }
}

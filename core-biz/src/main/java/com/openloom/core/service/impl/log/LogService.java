package com.openloom.core.service.impl.log;

import ch.qos.logback.classic.spi.ILoggingEvent;
import cn.hutool.core.collection.ConcurrentHashSet;
import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.proxy.sql.Select;
import com.easy.query.solon.integration.option.DatabaseEnum;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.HttpHeader;
import com.openloom.common.constant.LockKey;
import com.openloom.common.constant.Constants;
import com.openloom.common.exception.LockTimeoutException;
import com.openloom.common.utils.*;
import com.openloom.common.annotation.Lock;
import com.openloom.common.annotation.Log;
import com.openloom.core.annotation.auth.AccessLogIgnore;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.constant.ApiConfigCode;
import com.openloom.core.constant.Perms;
import com.openloom.core.domain.api.SysApiConfigEntity;
import com.openloom.core.domain.event.Message;
import com.openloom.core.domain.log.*;
import com.openloom.core.domain.mcp.SysMcpCallLogDTO;
import com.openloom.core.domain.mcp.SysMcpCallLogEntity;
import com.openloom.core.domain.mcp.SysMcpCallLogQuery;
import com.openloom.core.domain.monitor.*;
import com.openloom.core.domain.user.LiteUserInfo;
import com.openloom.core.domain.user.SysAdminEntity;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.event.ConfigEvent;
import com.openloom.core.event.LogEvent;
import com.openloom.core.kernel.common.PageInfo;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.cache.ILockService;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.service.log.ILogService;
import com.openloom.core.service.log.ILogTableProvider;
import com.openloom.core.service.mcp.IMcpSessionService;
import com.openloom.core.service.monitor.IMonitorNodeService;
import com.openloom.core.service.impl.monitor.ForwardMetrics;
import com.openloom.core.service.impl.monitor.MonitorSupport;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.utils.ClusterUtils;
import com.openloom.core.utils.DbUtils;
import com.openloom.core.utils.IpUtils;
import com.openloom.core.utils.LogPayloadMasker;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Destroy;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.util.PathMatcher;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;
import org.noear.solon.web.sse.SseEmitter;
import org.noear.solon.web.sse.SseEvent;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.service.impl.http.HttpSupport;
import com.openloom.core.service.schema.IDynamicTableSync;

@Component
@XSlf4j
@Valid
public class LogService implements ILogService {
    protected EasyEntityQuery logDb;
    @Inject
    protected LogBatchWriter logBatchWriter;
    @Inject
    protected IDynamicTableSync dynamicTableSync;
    @Inject("${" + ConfigKey.USE_MASTER_IN_LOG + "}")
    protected Boolean useMaster;
    @Inject
    protected EasyEntityQuery masterDb;
    @Inject("${" + ConfigKey.GLOBAL_API_LOG + "}")
    protected Boolean globalApiLog;
    @Inject("${" + ConfigKey.OPERATION_LOG_EXP + "}")
    protected Integer opLogExp;
    @Inject("${" + ConfigKey.ACCESS_LOG_EXP + "}")
    protected Integer accessLogExp;
    @Inject("${" + ConfigKey.ERROR_LOG_EXP + "}")
    protected Integer errorLogExp;
    @Inject("${" + ConfigKey.LOGIN_LOG_EXP + "}")
    protected Integer loginLogExp;
    @Inject("${" + ConfigKey.REQ_LOG_EXP + "}")
    protected Integer reqLogExp;
    @Inject("${" + ConfigKey.TASK_LOG_EXP + "}")
    protected Integer taskLogExp;
    @Inject("${" + ConfigKey.MCP_LOG_EXP + "}")
    protected Integer mcpLogExp;
    @Inject("${" + ConfigKey.MONITOR_ENABLED + "}")
    protected Boolean monitorEnabled;
    @Inject("${" + ConfigKey.MONITOR_KEEP_DAYS + "}")
    protected Integer monitorKeepDays;
    @Inject
    protected IConfigService configService;
    @Inject
    protected PayloadStore payloadStore;
    @Inject
    protected IMcpSessionService mcpSessionService;
    @Inject
    protected IEventBusService eventBusService;
    @Inject
    protected IMonitorNodeService monitorNodeService;
    protected final long PID = ProcessHandle.current().pid();
    /**
     * 日志表实体清单（日志库启动同步与表结构差异扫描共用）
     */
    public static final Class<?>[] SYNC_TABLES = {
            SysAccessLogEntity.class, SysErrorLogEntity.class, SysLoginLogEntity.class, SysOpLogEntity.class,
            SysReqLogEntity.class, SysReqLogRetryEntity.class, SysTaskLogEntity.class, SysMonitorSampleEntity.class
    };
    /**
     * 实时日志主题前缀：各节点发布到 {@code sys_log:stream:{nodeId}}，订阅方按前缀聚合全部节点日志。
     * <p>主题常量的唯一定义处；{@code LogBackAppender} 发布时引用本常量拼接节点ID。</p>
     */
    public static final String SYS_LOG_STREAM_TOPIC = "sys_log:stream";
    /**
     * 实时快照新鲜度阈值（秒）：该期限内直接复用缓存，不再触发采集
     */
    private static final long MONITOR_SNAPSHOT_FRESH_SECONDS = 5L;
    /**
     * 历史曲线最大点数
     */
    private static final int MAX_MONITOR_SERIES_POINTS = 720;
    /**
     * 历史曲线原始行数上限，超过则提示缩小范围
     */
    private static final long MAX_MONITOR_SERIES_ROWS = 20000L;
    /**
     * 未配置保留天数时的默认值（天）
     */
    private static final int DEFAULT_MONITOR_KEEP_DAYS = 7;
    /**
     * 已逻辑删除的正文文件记录保留天数：磁盘文件由文件服务按过期时间回收，记录行保留一段时间便于排查后物理删除
     */
    private static final int PAYLOAD_DELETED_KEEP_DAYS = 7;
    /**
     * 过期日志单批删除行数：大批量一次 DELETE 会生成等量 undo/redo 且长时间持锁，按批独立短事务摊薄
     */
    private static final int CLEAN_BATCH_ROWS = 1000;
    /**
     * 单表单轮清理行数上限：清不完的积压留待下一轮，避免清理窗口无限拉长
     */
    private static final int CLEAN_MAX_ROWS = 20_000;
    /**
     * 单表单轮清理耗时上限（毫秒）
     */
    private static final long CLEAN_TIME_BUDGET_MS = 10_000L;
    /**
     * 批间让出时长（毫秒）：给业务写入与主从复制留出间隙，避免清理锁与日志写入对撞
     */
    private static final long CLEAN_BATCH_PAUSE_MS = 20L;
    /**
     * 系统监控采集防重入：调度线程池无并发上限，上一轮未结束时本轮直接丢弃
     */
    private final AtomicBoolean monitorCollecting = new AtomicBoolean(false);
    /**
     * 实时日志广播队列容量：约等于高峰期数秒的日志量，满了丢弃，避免拖慢日志事件分发线程
     */
    private static final int RT_LOG_QUEUE_CAPACITY = 1000;
    /**
     * 实时日志累计丢弃多少条告警一次（按条数步长，避免队列满时刷屏）
     */
    private static final long RT_LOG_DROP_WARN_STEP = 500L;
    /**
     * 实时日志广播线程的轮询等待时长（毫秒）
     */
    private static final long RT_LOG_POLL_MS = 500L;
    /**
     * 不进行日志记录的url名单
     */
    protected final List<String> whiteList = new CopyOnWriteArrayList<>(List.of(new String[]{
            // 在此处添加，例如测试连通性的接口，记录日志没有意义
    }));
    protected final Set<SseEmitter> emitters = new ConcurrentHashSet<>();
    /**
     * 待推送的实时日志：日志事件回调线程只入队，由专用广播线程串行推送，慢客户端不会拖住事件分发
     */
    private final BlockingQueue<RtLog> rtLogQueue = new ArrayBlockingQueue<>(RT_LOG_QUEUE_CAPACITY);
    /**
     * 实时日志被丢弃条数（队列满丢弃）
     */
    private final AtomicLong droppedRtLogs = new AtomicLong();
    /**
     * 实时日志广播线程是否继续工作
     */
    private volatile boolean rtLogRunning = true;
    /**
     * 实时日志广播线程（守护线程）
     */
    private volatile Thread rtLogBroadcaster;
    /**
     * 日志表结构同步就绪闸门：同步流程（成功或最终失败）结束后放行查询/清理等待
     */
    private final CountDownLatch logTablesReady = new CountDownLatch(1);
    /**
     * 日志表结构是否同步成功：失败时写入路径不写不完整的表（阻止写入），避免审计日志静默丢失
     */
    private volatile boolean logTablesSynced;
    /**
     * 日志表结构同步异常（仅作提示，不长期阻塞查询）
     */
    private volatile Throwable logTableInitError;
    /**
     * 日志表结构同步分布式锁等待时长（秒）：与其他节点的启动 DDL 互斥
     */
    private static final long LOG_TABLE_SYNC_LOCK_WAIT_SECONDS = 120L;
    /**
     * 日志表结构同步最大尝试次数（含首次）：失败或获锁超时后重试，避免日志表长期缺失
     */
    private static final int LOG_TABLE_SYNC_MAX_ATTEMPTS = 3;
    /**
     * 日志表结构同步重试间隔（毫秒）
     */
    private static final long LOG_TABLE_SYNC_RETRY_INTERVAL_MS = 5000L;

    @Init
    public void init() {
        logDb = useMaster ? masterDb : DbUtils.getEasyEntityQueryNotNull("log");
        logBatchWriter.setPreparer(this::prepareDeferred);
        logBatchWriter.start(logDb);
        // 监听配置变化及时修改内部变量
        eventBusService.subscribe(ConfigEvent.class, message -> {
            var e = message.data();
            if (e.key().equals(ConfigKey.GLOBAL_API_LOG)) {
                AssertUtils.notEmpty(e.value(), "配置项[" + e.key() + "]不能为空");
                globalApiLog = Boolean.parseBoolean(e.value());
            }
            if (e.key().equals(ConfigKey.OPERATION_LOG_EXP)) {
                AssertUtils.notNull(e.value(), "配置项[" + e.key() + "]不能为空");
                opLogExp = Integer.parseInt(e.value());
            }
            if (e.key().equals(ConfigKey.ACCESS_LOG_EXP)) {
                AssertUtils.notNull(e.value(), "配置项[" + e.key() + "]不能为空");
                accessLogExp = Integer.parseInt(e.value());
            }
            if (e.key().equals(ConfigKey.LOGIN_LOG_EXP)) {
                AssertUtils.notNull(e.value(), "配置项[" + e.key() + "]不能为空");
                loginLogExp = Integer.parseInt(e.value());
            }
            if (e.key().equals(ConfigKey.REQ_LOG_EXP)) {
                AssertUtils.notNull(e.value(), "配置项[" + e.key() + "]不能为空");
                reqLogExp = Integer.parseInt(e.value());
            }
            if (e.key().equals(ConfigKey.TASK_LOG_EXP)) {
                AssertUtils.notNull(e.value(), "配置项[" + e.key() + "]不能为空");
                taskLogExp = Integer.parseInt(e.value());
            }
            if (e.key().equals(ConfigKey.MCP_LOG_EXP)) {
                AssertUtils.notNull(e.value(), "配置项[" + e.key() + "]不能为空");
                mcpLogExp = Integer.parseInt(e.value());
            }
            if (e.key().equals(ConfigKey.ERROR_LOG_EXP)) {
                AssertUtils.notNull(e.value(), "配置项[" + e.key() + "]不能为空");
                errorLogExp = Integer.parseInt(e.value());
            }
            if (e.key().equals(ConfigKey.MONITOR_ENABLED)) {
                AssertUtils.notEmpty(e.value(), "配置项[" + e.key() + "]不能为空");
                monitorEnabled = Boolean.parseBoolean(e.value());
            }
            if (e.key().equals(ConfigKey.MONITOR_KEEP_DAYS)) {
                AssertUtils.notNull(e.value(), "配置项[" + e.key() + "]不能为空");
                monitorKeepDays = Integer.parseInt(e.value());
            }
        });
        eventBusService.subscribe(LogEvent.class, message -> {
            if (message == null) {
                return;
            }
            var e = message.data();
            if (e != null) {
                //只处理发往本节点的事件；无目标节点的旧消息按全局处理
                if (e.nodeId() != null && e.nodeId() != IdUtils.getWorkerId()) {
                    return;
                }
                if (!e.publish()) {//日志不再需要实时发布，则清空sse的emitter
                    rtLogQueue.clear();
                    while (!emitters.isEmpty()) {
                        var emitter = emitters.iterator().next();
                        try {
                            if (!emitter.isCompleted()) {
                                emitter.complete();
                            }
                        } catch (Exception _) {
                        }
                        emitters.remove(emitter);
                    }
                }
            }
        });
        //实时日志广播线程：日志事件回调只入队，推送由该线程串行完成
        startRtLogBroadcaster();
        //实时日志按节点主题发布：集群模式通配订阅聚合全部节点，单机模式订阅不带节点后缀的前缀主题
        Consumer<Message<ILoggingEvent>> rtLogConsumer = message -> {
            try {
                if (message == null || message.data() == null) {
                    return;
                }
                publishRtLog(message.data(), message.nodeId());
            } catch (Exception _) {
            }
        };
        if (ClusterUtils.isClusterMode()) {
            eventBusService.subscribePattern(SYS_LOG_STREAM_TOPIC + ":*", ILoggingEvent.class, rtLogConsumer);
        } else {
            eventBusService.subscribe(SYS_LOG_STREAM_TOPIC, ILoggingEvent.class, rtLogConsumer);
        }
        //日志表结构同步与启动关键路径无依赖，后台执行；就绪前写入跳过、查询等待
        if (!Solon.cfg().getBool(ConfigKey.SCHEMA_SYNC_ENABLED, true)) {
            log.info("启动表结构同步已关闭（{}=false），跳过日志表结构同步", ConfigKey.SCHEMA_SYNC_ENABLED);
            logTablesSynced = true;
            logTablesReady.countDown();
            return;
        }
        ThreadUtils.run(this::syncLogTablesWithRetry);
    }

    /**
     * 后台执行日志表结构同步：多节点同时启动时与启动表结构同步共用分布式锁串行执行，
     * 失败或获锁超时按间隔重试，最终失败时记录明显错误并阻止写入（避免审计日志静默丢失）
     */
    private void syncLogTablesWithRetry() {
        try {
            //如果日志数据连接是H2数据库，则自动建表
            var entityList = new ArrayList<Class<?>>(List.of(SYNC_TABLES));
            var seenTables = new HashSet<Class<?>>(entityList);
            for (var provider : Solon.context().getBeansOfType(ILogTableProvider.class)) {
                for (var entity : provider.tables()) {
                    if (seenTables.add(entity)) {
                        entityList.add(entity);
                    }
                }
            }
            //历史旧表只有"已存在"分支，启动同步原先只补列/索引，缺主键的表永远不会自愈
            boolean syncPrimaryKey = Solon.cfg().getBool(ConfigKey.PRIMARY_KEY_SYNC_ENABLED, true);
            Throwable lastError = null;
            for (int attempt = 1; attempt <= LOG_TABLE_SYNC_MAX_ATTEMPTS; attempt++) {
                try {
                    syncLogTablesOnce(entityList, syncPrimaryKey);
                    logTableInitError = null;
                    logTablesSynced = true;
                    return;
                } catch (Throwable e) {
                    lastError = e;
                    logTableInitError = e;
                    log.error("==> 日志表结构同步失败（第{}/{}次）", attempt, LOG_TABLE_SYNC_MAX_ATTEMPTS, e);
                    if (attempt < LOG_TABLE_SYNC_MAX_ATTEMPTS) {
                        try {
                            Thread.sleep(LOG_TABLE_SYNC_RETRY_INTERVAL_MS);
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException("等待日志表结构同步重试被中断", interrupted);
                        }
                    }
                }
            }
            log.error("==> 日志表结构同步重试{}次后仍失败，日志表可能不完整，审计日志写入将被阻止：{}",
                    LOG_TABLE_SYNC_MAX_ATTEMPTS, lastError == null ? "未知错误" : lastError.getMessage());
        } catch (Throwable e) {
            logTableInitError = e;
            log.error("==> 日志表结构同步异常", e);
        } finally {
            logTablesReady.countDown();
        }
    }

    /**
     * 执行一次日志表结构同步：集群下与主表结构同步共用启动锁，避免多节点并发 DDL；
     * 锁服务不可用时降级为本地幂等同步，避免日志表永久不可用
     *
     * @param entityList     日志库表实体清单
     * @param syncPrimaryKey 是否补主键
     */
    private void syncLogTablesOnce(List<Class<?>> entityList, boolean syncPrimaryKey) {
        ILockService lockService = null;
        try {
            lockService = Solon.context().getBean(ILockService.class);
        } catch (Throwable _) {
        }
        if (lockService == null) {
            syncLogTableEntities(entityList, syncPrimaryKey);
            return;
        }
        var entered = new AtomicBoolean(false);
        try {
            lockService.tryLock(LockKey.SCHEMA_SYNC_STARTUP, "日志表结构同步", LOG_TABLE_SYNC_LOCK_WAIT_SECONDS,
                    TimeUnit.SECONDS, () -> {
                        entered.set(true);
                        syncLogTableEntities(entityList, syncPrimaryKey);
                    });
        } catch (Throwable e) {
            if (entered.get() || LockTimeoutException.isCausedBy(e)) {
                throw e instanceof RuntimeException runtime ? runtime
                        : new IllegalStateException("日志表结构同步失败", e);
            }
            //锁服务不可用（如 Redis 故障）：无法跨节点互斥，降级为本地幂等同步
            log.warn("日志表结构同步锁不可用，降级为本地幂等同步：{}", e.getMessage());
            syncLogTableEntities(entityList, syncPrimaryKey);
        }
    }

    /**
     * 逐表同步日志库表结构：已存在则补列/索引/主键，不存在则建表
     *
     * @param entityList     日志库表实体清单
     * @param syncPrimaryKey 是否补主键
     */
    private void syncLogTableEntities(List<Class<?>> entityList, boolean syncPrimaryKey) {
        for (var entity : entityList) {
            if (dynamicTableSync.exists(logDb, entity)) {
                dynamicTableSync.syncColumns(logDb, entity);
                dynamicTableSync.syncIndexes(logDb, entity);
                if (syncPrimaryKey) {
                    dynamicTableSync.syncPrimaryKey(logDb, entity);
                }
            } else {
                dynamicTableSync.createTable(logDb, entity);
            }
        }
    }

    /**
     * 启动实时日志广播线程：守护线程，进程退出即终止，不需额外的回收任务
     */
    private void startRtLogBroadcaster() {
        if (rtLogBroadcaster != null) {
            return;
        }
        synchronized (this) {
            if (rtLogBroadcaster != null) {
                return;
            }
            rtLogRunning = true;
            rtLogBroadcaster = Thread.ofPlatform().daemon(true).name("rt-log-broadcaster").start(this::broadcastLoop);
        }
    }

    /**
     * 停机收口：停止实时日志广播线程，未发出的消息直接丢弃（实时日志只用于观测，不要求补发）
     */
    @Destroy
    public void stopRtLogBroadcaster() {
        rtLogRunning = false;
        var current = rtLogBroadcaster;
        rtLogBroadcaster = null;
        if (current != null) {
            current.interrupt();
        }
        int remain = rtLogQueue.size();
        rtLogQueue.clear();
        if (remain > 0) {
            log.debug("==> 实时日志广播线程停机，丢弃未发出的日志[{}]条", remain);
        }
    }

    /**
     * 广播线程主循环：串行推送队列中的日志，慢客户端只影响本线程，不影响日志事件分发
     */
    private void broadcastLoop() {
        while (rtLogRunning) {
            try {
                var item = rtLogQueue.poll(RT_LOG_POLL_MS, TimeUnit.MILLISECONDS);
                if (item == null) {
                    continue;
                }
                broadcastRtLog(item);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Throwable e) {
                log.debug("==> 实时日志广播异常：{}", e.getMessage());
            }
        }
    }

    /**
     * 把一条已编码的日志推送给所有在线订阅者：已完成或发送异常的订阅者就地移除
     *
     * @param item 待推送日志
     */
    private void broadcastRtLog(RtLog item) {
        if (emitters.isEmpty()) {
            return;
        }
        List<SseEmitter> removeList = new ArrayList<>();
        for (var emitter : emitters) {
            try {
                if (emitter.isCompleted()) {
                    removeList.add(emitter);
                } else {
                    emitter.send(new SseEvent().data(item.data()).name(item.level()));
                }
            } catch (Exception e) {
                //发送失败（客户端断开/超时）即移除，避免后续消息反复卡在同一订阅者上
                removeList.add(emitter);
            }
        }
        if (!removeList.isEmpty()) {
            removeList.forEach(emitters::remove);
        }
    }

    /**
     * 构造一条实时日志并投递到广播队列：日志正文只编码一次，回调线程不做任何网络发送
     *
     * @param event  日志事件
     * @param nodeId 发布该日志的节点ID（集群模式下用于区分来源节点）
     */
    private void publishRtLog(ILoggingEvent event, int nodeId) {
        if (emitters.isEmpty()) {
            return;
        }
        var mdc = event.getMDCPropertyMap();
        String traceId = mdc == null ? "null" : mdc.get("TRACE_ID");
        if (traceId == null) {
            traceId = "null";
        }
        var info = StringUtils.format("{}  {} #{} [-{}][{}][@TRACE_ID:{}][{}]", event.getLevel().toString()
                , event.getInstant().atZone(ZoneId.of("Asia/Shanghai")).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS"))
                , PID
                , event.getThreadName()
                , nodeId
                , traceId
                , event.getLoggerName());
        var msg = event.getFormattedMessage();
        var payload = StringUtils.isEmpty(msg) ? info : info + "\n" + msg;
        if (!rtLogQueue.offer(new RtLog(Base64.getEncoder().encodeToString(payload.getBytes()),
                event.getLevel().levelStr.toLowerCase()))) {
            long total = droppedRtLogs.incrementAndGet();
            if (total % RT_LOG_DROP_WARN_STEP == 0) {
                log.warn("==> 实时日志广播队列已满，累计丢弃[{}]条（队列容量{}）", total, RT_LOG_QUEUE_CAPACITY);
            }
        }
    }

    /**
     * 日志表结构是否已同步成功（失败时返回false，写入路径据此阻止写入不完整的表）
     *
     * @return 已就绪返回true
     */
    protected boolean isLogTablesReady() {
        return logTablesSynced && logTablesReady.getCount() == 0;
    }

    /**
     * 日志库的数据源入口（表结构差异扫描等需要比对日志表时使用；未初始化完成时为 null）
     *
     * @return 日志库对应的 EasyEntityQuery
     */
    public EasyEntityQuery logQuery() {
        return logDb;
    }

    /**
     * 日志表是否与主库同库（配置 open-loom.log.useMasterInLog=true 时日志表建在主库上）
     *
     * @return true=日志表位于主库
     */
    public boolean useMasterInLog() {
        return Boolean.TRUE.equals(useMaster);
    }

    /**
     * 等待日志表结构同步完成（查询/清理路径使用；同步异常时记录告警后继续）
     */
    @Override
    public void awaitLogTables() {
        try {
            logTablesReady.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("==> 等待日志表结构同步被中断：{}", e.getMessage());
        }
        if (!logTablesSynced) {
            log.error("==> 日志表结构同步失败，日志表可能不完整：{}",
                    logTableInitError == null ? "未知错误" : logTableInitError.getMessage());
        }
    }

    /**
     * 异步写库线程内恢复租户上下文：正文文件交给文件服务保存，保存时依赖租户过滤与自动填充；
     * 无法恢复（如公司已停用）时不阻断日志入库，正文转存会降级为「未转存」
     *
     * @param compId 日志所属公司/租户
     */
    private void restoreLogContext(Long compId) {
        if (compId == null) {
            return;
        }
        try {
            AuthSupport.setCompId(compId);
        } catch (Throwable e) {
            log.warn("==> 恢复日志写入租户上下文失败,compId:{},原因:{}", compId, e.getMessage());
        }
    }

    /**
     * 在异步写库任务内，把采集阶段暂存的正文原文按阈值落到库或独立正文文件
     *
     * @param log 访问日志实体
     */
    private void materializePayload(SysAccessLogEntity log) {
        String body = log.getPendingBody();
        if (body != null) {
            log.setPendingBody(null);
            log.setBodySize(PayloadStore.bytesOf(body));
            if (payloadStore.thresholdHit(body)) {
                Long fileId = payloadStore.write(PayloadStore.LogType.ACCESS, log.getId(), log.getTime(),
                        PayloadStore.Field.BODY, body);
                log.setBodyFileId(fileId);
                log.setBodyInPayload(fileId != null);
                log.setBody(PayloadStore.tip("请求体", log.getBodySize(), fileId != null));
            } else {
                log.setBody(body);
            }
        }
        String result = log.getPendingResult();
        if (result != null) {
            log.setPendingResult(null);
            log.setResultSize(PayloadStore.bytesOf(result));
            if (payloadStore.thresholdHit(result)) {
                Long fileId = payloadStore.write(PayloadStore.LogType.ACCESS, log.getId(), log.getTime(),
                        PayloadStore.Field.RESULT, result);
                log.setResultFileId(fileId);
                log.setResultInPayload(fileId != null);
                log.setResult(PayloadStore.tip("响应体", log.getResultSize(), fileId != null));
            } else {
                log.setResult(result);
            }
        }
    }

    /**
     * 在异步写库任务内，把采集阶段暂存的正文原文按阈值落到库或独立正文文件
     *
     * @param log 操作日志实体
     */
    private void materializePayload(SysOpLogEntity log) {
        String body = log.getPendingBody();
        if (body != null) {
            log.setPendingBody(null);
            log.setBodySize(PayloadStore.bytesOf(body));
            if (payloadStore.thresholdHit(body)) {
                Long fileId = payloadStore.write(PayloadStore.LogType.OP, log.getId(), log.getTime(),
                        PayloadStore.Field.BODY, body);
                log.setBodyFileId(fileId);
                log.setBodyInPayload(fileId != null);
                log.setBody(PayloadStore.tip("请求体", log.getBodySize(), fileId != null));
            } else {
                log.setBody(body);
            }
        }
        String result = log.getPendingResult();
        if (result != null) {
            log.setPendingResult(null);
            log.setResultSize(PayloadStore.bytesOf(result));
            if (payloadStore.thresholdHit(result)) {
                Long fileId = payloadStore.write(PayloadStore.LogType.OP, log.getId(), log.getTime(),
                        PayloadStore.Field.RESULT, result);
                log.setResultFileId(fileId);
                log.setResultInPayload(fileId != null);
                log.setResult(PayloadStore.tip("响应体", log.getResultSize(), fileId != null));
            } else {
                log.setResult(result);
            }
        }
    }

    /**
     * 日志出队前的准备：恢复租户上下文完成正文压缩/转存后还原调用线程上下文，
     * 使该准备逻辑既能在写线程执行，也能在队列满降级时于调用线程安全执行
     *
     * @param compId 日志所属公司/租户
     * @param entity 访问/操作日志实体
     */
    private void prepareDeferred(Long compId, Object entity) {
        var origin = AuthSupport.getCompId();
        try {
            restoreLogContext(compId);
            if (entity instanceof SysAccessLogEntity accessLog) {
                materializePayload(accessLog);
            } else if (entity instanceof SysOpLogEntity opLog) {
                materializePayload(opLog);
            }
        } finally {
            if (origin == null) {
                AuthSupport.clear();
            } else {
                AuthSupport.setCompId(origin);
            }
        }
    }

    @Override
    public void addOpLog(SysOpLogEntity opLogEntity) {
        if (!isLogTablesReady()) {
            return;
        }
        if (opLogEntity != null) {
            //采集线程只做轻量入队：正文压缩/转存由日志写线程出队时完成
            //操作日志是审计证据，队列满时不丢弃：由批量写组件改走同步写库或本地补录
            if (!logBatchWriter.enqueue(new LogBatchWriter.Deferred(opLogEntity.getCompId(), opLogEntity), false)) {
                log.warn("==> 操作日志入队、同步写库与本地补录均失败，已丢弃，id:{}", opLogEntity.getId());
            }
        }
    }

    @Override
    public void addOpLog(Throwable ex, Long cost, Long traceId) {
        if (!isLogTablesReady()) {
            return;
        }
        var ctx = Context.current();
        if (ctx == null) {// 不是web请求上下文环境则不记录
            return;
        }
        Log logAnno = BeanUtils.getAnnoFromContext(ctx, Log.class);
        // 没有@Log注解则不记录
        if (logAnno == null) {
            return;
        }
        try {
            // 在白名单中则不记录
            if (whiteList.contains(ctx.uri().getPath())) {
                return;
            }
            // 不能将生成日志实体的代码放入线程池中执行，那样会获取不到当前请求的相关数据，而是生成好数据，异步写入数据库
            SysOpLogEntity opLog = LogEntityFactory.opLog(ctx, ex, cost);
            String module = logAnno.module() == null ? "" : logAnno.module();
            if (module.length() > 100) {
                module = module.substring(0, 100);
            }
            opLog.setModule(module);
            opLog.setBusinessType(logAnno.businessType());
            opLog.setTraceId(traceId);
            // 域控单点登录接口的日志记录逻辑不一样，因为NTLM协议下浏览器会自动产生多次请求，从而有多个日志，查看日志时不方便
            if (logAnno.isAdSsoLogin()) {
                // 有WWW-Authenticate响应头的说明还在NTLM认证中，不做记录
                if (ctx.headerNamesOfResponse().contains("WWW-Authenticate")) {
                    return;
                }
                if (ctx.headerValuesOfResponse("Set-Cookie").stream()
                        .anyMatch(item -> item.contains("openloom_msgType=error"))) {
                    opLog.setSuccess(false);
                }
            }
            if (opLog.getUserId() == null) {
                var userInfo = AuthSupport.getUserInfo();
                if (userInfo != null) {
                    opLog.setUserId(userInfo.getUserId());
                }
            }
            // 为不影响接口性能，日志只做轻量入队由日志写线程异步落库（不再每请求提交虚拟线程）
            addOpLog(opLog);
        } catch (Throwable e) {
            log.error("==> 提交操作日志失败", e);
        }
    }

    @Override
    public void addAccessLog(SysAccessLogEntity accessLogEntity) {
        if (!isLogTablesReady()) {
            return;
        }
        if (globalApiLog && accessLogEntity != null) {
            //采集线程只做轻量入队：正文压缩/转存由日志写线程出队时完成
            //访问日志量大且可再生，队列满时允许丢弃，丢弃条数由批量写组件计数并按速率告警
            logBatchWriter.enqueue(new LogBatchWriter.Deferred(accessLogEntity.getCompId(), accessLogEntity), true);
        }
    }

    @Override
    public void addAccessLog(Throwable ex, Long cost, Long traceId) {
        if (!isLogTablesReady()) {
            return;
        }
        try {
            if (globalApiLog) {
                var ctx = Context.current();
                if (ctx != null && (BeanUtils.getAnnoFromContext(ctx, AccessLogIgnore.class) != null ||
                        ctx.uri().getPath().equals(Constants.HEART_BEAT_PATH))) {
                    //有@AccessLogIgnore或@Heartbeat的注解不记录访问日志
                    return;
                }
                boolean inWhiteList = false;
                if (ctx != null) {
                    for (var item : whiteList) {
                        if (PathMatcher.get(item).matches(ctx.path())) {
                            inWhiteList = true;
                            break;
                        }
                    }
                }
                if (ctx == null || inWhiteList) {
                    return;
                }
                // 为不影响接口性能，日志只做轻量入队由日志写线程异步落库（不再每请求提交虚拟线程）
                var sysAccessLog = LogEntityFactory.accessLog(ctx, ex, cost);
                sysAccessLog.setTraceId(traceId);
                addAccessLog(sysAccessLog);
            }
        } catch (Throwable e) {
            log.error("==> 提交全局接口日志失败", e);
        }
    }

    @Override
    public void addErrorLog(SysErrorLogEntity errorLog) {
        if (!isLogTablesReady()) {
            return;
        }
        if (errorLog != null) {
            logDb.insertable(errorLog).configure(c -> c.setPrintSQL(false)).executeRows();
        }
    }

    @Override
    public void addLoginLog(SysLoginLogEntity loginLog) {
        if (!isLogTablesReady()) {
            return;
        }
        if (loginLog != null) {
            var ip = loginLog.getIp();
            if (StringUtils.isNotEmpty(ip) && ip.startsWith("[") && ip.endsWith("]")) {
                ip = ip.substring(1, ip.length() - 1);
            }
            if (IpUtils.isInternalIP(ip)) {
                loginLog.setAddr("内网IP");
            } else {
                var result = HttpSupport.of(ApiConfigCode.GET_IP_ADDR).addQueryParam("ip", ip).execute(IpAddrResult.class);
                if (result != null) {
                    loginLog.setAddr(result.getAddr());
                } else {
                    loginLog.setAddr("查询失败");
                }
            }
            logDb.insertable(loginLog).configure(c -> c.setPrintSQL(false)).executeRows();
        }
    }

    @Override
    public void addLoginLogAsync(SysLoginLogEntity loginLog) {
        var compId = AuthSupport.getCompId();
        ThreadUtils.run(() -> {
            try {
                AuthSupport.setCompId(compId);
                addLoginLog(loginLog);
            } catch (Exception e) {
                log.error("==> 提交登录日志失败", e);
            } finally {
                AuthSupport.clear();
            }
        });
    }

    @Override
    public void addTaskLog(SysTaskLogEntity sysTaskLogEntity) {
        if (!isLogTablesReady()) {
            return;
        }
        if (sysTaskLogEntity != null) {
            logDb.insertable(sysTaskLogEntity).executeRows();
        }
    }

    @Override
    public void updateTaskLog(Long id, String stackTrace, boolean success, long cost) {
        if (!isLogTablesReady()) {
            return;
        }
        if (id != null) {
            logDb.updatable(SysTaskLogEntity.class)
                    .setColumns(t -> {
                        t.stackTrace().set(stackTrace);
                        t.success().set(success);
                        t.cost().set(cost);
                    })
                    .whereById(id)
                    .executeRows();
        }
    }

    @Override
    public EasyPageResult<SysAccessLogDTO> queryAccessLogByPage(@NotNull(message = "请求查询参数不能为null") @Validated SysAccessLogQuery query) {
        awaitLogTables();
        var userInfo = AuthSupport.getUserInfo();
        boolean isSuperAdmin = userInfo != null && userInfo.isSuperAdmin();
        var compId = AuthSupport.getCompIdNotNull();
        var ref = new Object() {
            List<LiteUserInfo> userInfos;
        };
        if (StringUtils.isNotEmpty(query.getUser())) {
            ref.userInfos = masterDb.queryable(SysUserEntity.class)
                    .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_DELETED, List.of(SysUserEntity.class))))
                    .where(user -> user.or(() -> {
                        user.account().like(query.getUser());
                        user.name().like(query.getUser());
                    })).select(user -> Select.of(LiteUserInfo.class, user.FETCHER.id().account().name().deleted())).toList();
            ref.userInfos.addAll(masterDb.queryable(SysAdminEntity.class)
                    .where(admin -> admin.or(() -> {
                        admin.account().like(query.getUser());
                        admin.name().like(query.getUser());
                    })).select(admin -> Select.of(LiteUserInfo.class, admin.FETCHER.id().account().name(),
                            admin.expression().constant(false).as(LiteUserInfo.Fields.deleted))).toList());
        } else {
            ref.userInfos = null;
        }
        var result = logDb.queryable(SysAccessLogEntity.class)
                .whereObject(query)
                .where(accessLog -> {
                    if (!isSuperAdmin) {//非超级管理员则需要限定公司/租户
                        accessLog.compId().eq(compId);
                    }
                    if (ref.userInfos != null) {
                        accessLog.userId().in(ref.userInfos.stream().map(user -> user.getId()).toList());
                    }
                }).orderBy(accessLog -> accessLog.time().desc())
                .select(accessLog ->
                        //列表不返回正文，正文由详情接口按需获取
                        Select.of(SysAccessLogDTO.class, accessLog.FETCHER.allFieldsExclude(
                                accessLog.body(), accessLog.result())))
                .toPageResult(PageInfo.clampPageNum(query.getPageNum()), PageInfo.clampPageSize(query.getPageSize()));
        if (ref.userInfos == null) {
            var userIds = result.getData().stream().map(log -> log.getUserId()).distinct().toList();
            ref.userInfos = masterDb.queryable(SysUserEntity.class)
                    .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_DELETED, List.of(SysUserEntity.class))))
                    .where(user -> user.id().in(userIds))
                    .select(user ->
                            Select.of(LiteUserInfo.class, user.FETCHER.id().account().name().deleted()))
                    .toList();
            ref.userInfos.addAll(masterDb.queryable(SysAdminEntity.class)
                    .where(admin -> admin.id().in(userIds))
                    .select(admin -> Select.of(LiteUserInfo.class, admin.FETCHER.id().account().name()
                            , admin.expression().constant(false).as(LiteUserInfo.Fields.deleted)))
                    .toList());
        }
        result.getData().forEach(accessLog -> {
            var user = ref.userInfos.stream().filter(info -> info.getId().equals(accessLog.getUserId())).findFirst().orElse(null);
            accessLog.setUser(user != null ? user.getAccount() + "(" + user.getName() + ")" + (user.getDeleted() ? "(已删除)" : "") : "");
            if (!isSuperAdmin) {
                maskAccessLog(accessLog, false);
            }
        });
        return result;
    }

    @Override
    public boolean isRecordAccessLog() {
        return configService.getBoolean(ConfigKey.GLOBAL_API_LOG);
    }

    @Override
    public void setRecordAccessLog(@NotNull(message = "recordAccessLog不能为null") Boolean recordAccessLog) {
        configService.updateValue(ConfigKey.GLOBAL_API_LOG, String.valueOf(recordAccessLog));
    }

    @Override
    public EasyPageResult<SysOpLogDTO> queryOpLogByPage(@NotNull(message = "请求参数不能为空") @Validated SysOpLogQuery query) {
        awaitLogTables();
        var userInfo = AuthSupport.getUserInfo();
        boolean isSuperAdmin = userInfo != null && userInfo.isSuperAdmin();
        var compId = AuthSupport.getCompIdNotNull();
        var ref = new Object() {
            List<LiteUserInfo> userInfos;
        };
        if (StringUtils.isNotEmpty(query.getUser())) {
            ref.userInfos = masterDb.queryable(SysUserEntity.class)
                    .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_DELETED, List.of(SysUserEntity.class))))
                    .where(user -> user.or(() -> {
                        user.account().like(query.getUser());
                        user.name().like(query.getUser());
                    })).select(user -> Select.of(LiteUserInfo.class, user.FETCHER.id().account().name().deleted())).toList();
            ref.userInfos.addAll(masterDb.queryable(SysAdminEntity.class)
                    .where(admin -> admin.or(() -> {
                        admin.account().like(query.getUser());
                        admin.name().like(query.getUser());
                    })).select(admin -> Select.of(LiteUserInfo.class, admin.FETCHER.id().account().name(),
                            admin.expression().constant(false).as(LiteUserInfo.Fields.deleted))).toList());
        } else {
            ref.userInfos = null;
        }
        var result = logDb.queryable(SysOpLogEntity.class)
                .whereObject(query)
                .where(opLog -> {
                    if (!isSuperAdmin) {//非超级管理员则需要限定公司/租户
                        opLog.compId().eq(compId);
                    }
                    if (ref.userInfos != null) {
                        opLog.userId().in(ref.userInfos.stream().map(user -> user.getId()).toList());
                    }
                }).orderBy(opLog -> opLog.time().desc())
                .select(opLog ->
                        //列表不返回正文，正文由详情接口按需获取
                        Select.of(SysOpLogDTO.class, opLog.FETCHER.allFieldsExclude(
                                opLog.body(), opLog.result())))
                .toPageResult(PageInfo.clampPageNum(query.getPageNum()), PageInfo.clampPageSize(query.getPageSize()));
        if (ref.userInfos == null) {
            var userIds = result.getData().stream().map(opLog -> opLog.getUserId()).distinct().toList();
            ref.userInfos = masterDb.queryable(SysUserEntity.class)
                    .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_DELETED, List.of(SysUserEntity.class))))
                    .where(user -> user.id().in(userIds))
                    .select(user ->
                            Select.of(LiteUserInfo.class, user.FETCHER.id().account().name().deleted()))
                    .toList();
            ref.userInfos.addAll(masterDb.queryable(SysAdminEntity.class)
                    .where(admin -> admin.id().in(userIds))
                    .select(admin -> Select.of(LiteUserInfo.class, admin.FETCHER.id().account().name()
                            , admin.expression().constant(false).as(LiteUserInfo.Fields.deleted)))
                    .toList());
        }
        result.getData().forEach(opLog -> {
            var user = ref.userInfos.stream().filter(info -> info.getId().equals(opLog.getUserId())).findFirst().orElse(null);
            opLog.setUser(user != null ? user.getAccount() + "(" + user.getName() + ")" + (user.getDeleted() ? "(已删除)" : "") : "");
            if (!isSuperAdmin) {
                maskOpLog(opLog, false);
            }
        });
        return result;
    }

    @Override
    public EasyPageResult<SysReqLogDTO> queryReqLogByPage(@NotNull(message = "请求参数不能为空") @Validated SysReqLogQuery query) {
        awaitLogTables();
        var ref = new Object() {
            List<LiteUserInfo> userList;
        };
        if (StringUtils.isNotEmpty(query.getUser())) {
            ref.userList = masterDb.queryable(SysUserEntity.class)
                    .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_DELETED, List.of(SysUserEntity.class))))
                    .where(user -> user.or(() -> {
                        user.account().like(query.getUser());
                        user.name().like(query.getUser());
                    })).select(LiteUserInfo.class).toList();
            ref.userList.addAll(masterDb.queryable(SysAdminEntity.class)
                    .where(admin -> admin.or(() -> {
                        admin.account().like(query.getUser());
                        admin.name().like(query.getUser());
                    })).select(admin -> Select.of(LiteUserInfo.class, admin.FETCHER.id().account().name()
                            , admin.expression().constant(false).as(LiteUserInfo.Fields.deleted))).toList());
        } else {
            ref.userList = null;
        }
        var result = logDb.queryable(SysReqLogEntity.class)
                .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_DELETED, List.of(SysReqLogEntity.class))))
                .whereObject(query)
                .where(reqLog -> {
                    if (ref.userList != null) {
                        reqLog.userId().in(ref.userList.stream().map(user -> user.getId()).toList());
                    }
                })
                .orderByObject(query.getSortParam() != null, query.getSortParam())
                .orderBy(query.getSortParam() == null, reqLog -> reqLog.time().desc())// 没有排序条件，默认按照时间倒序
                .select(reqLog ->
                        //列表不返回正文，正文由详情接口按需获取
                        Select.of(SysReqLogDTO.class, reqLog.FETCHER.allFieldsExclude(
                                reqLog.body(), reqLog.result())))
                .toPageResult(PageInfo.clampPageNum(query.getPageNum()), PageInfo.clampPageSize(query.getPageSize()));
        if (ref.userList == null) {
            var userIds = result.getData().stream().map(reqLog -> reqLog.getUserId()).distinct().toList();
            ref.userList = masterDb.queryable(SysUserEntity.class)
                    .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_DELETED, List.of(SysUserEntity.class))))
                    .where(user -> user.id().in(userIds))
                    .select(user ->
                            Select.of(LiteUserInfo.class, user.FETCHER.id().account().name().deleted()))
                    .toList();
            ref.userList.addAll(masterDb.queryable(SysAdminEntity.class)
                    .where(admin -> admin.id().in(userIds))
                    .select(admin -> Select.of(LiteUserInfo.class, admin.FETCHER.id().account().name()
                            , admin.expression().constant(false).as(LiteUserInfo.Fields.deleted)))
                    .toList());
        }
        if (AuthSupport.hasPerm(Perms.LOG_REQ_API_CONFIG)) {
            var apiConfigIdList = result.getData().stream().map(reqLog -> reqLog.getConfigId()).distinct().toList();
            var apiConfigList = masterDb.queryable(SysApiConfigEntity.class)
                    .where(apiConfig -> apiConfig.id().in(apiConfigIdList))
                    .toList();
            result.getData().forEach(reqLog -> {
                apiConfigList.stream().filter(c -> c.getId().equals(reqLog.getConfigId())).findFirst()
                        .ifPresent(apiConfig -> reqLog.setApiConfig(BeanUtils.copyProperties(apiConfig, SysReqLogDTO.InternalApiConfig.class)));
                var user = ref.userList.stream().filter(u -> u.getId().equals(reqLog.getUserId())).findFirst().orElse(null);
                reqLog.setUser(user == null ? "" : user.getAccount() + "(" + user.getName() + ")" + (user.getDeleted() ? "(已删除)" : ""));
            });
        } else {
            result.getData().forEach(reqLog -> {
                var user = ref.userList.stream().filter(u -> u.getId().equals(reqLog.getUserId())).findFirst().orElse(null);
                reqLog.setUser(user == null ? "" : user.getAccount() + "(" + user.getName() + ")" + (user.getDeleted() ? "(已删除)" : ""));
            });
        }
        if (!viewerIsSuperAdmin()) {
            result.getData().forEach(reqLog -> maskReqLog(reqLog, false));
        }
        return result;
    }

    @Override
    public EasyPageResult<SysErrorLogDTO> queryErrorLogByPage(@NotNull(message = "请求参数不能为空") @Validated SysErrorLogQuery query) {
        awaitLogTables();
        var userInfo = AuthSupport.getUserInfo();
        boolean isSuperAdmin = userInfo != null && userInfo.isSuperAdmin();
        var compId = AuthSupport.getCompIdNotNull();
        var ref = new Object() {
            List<LiteUserInfo> userInfos;
        };
        var masterDb = DbUtils.getEasyEntityQuery();
        if (StringUtils.isNotEmpty(query.getUser())) {
            ref.userInfos = masterDb.queryable(SysUserEntity.class)
                    .where(user -> user.or(() -> {
                        user.account().like(query.getUser());
                        user.name().like(query.getUser());
                    })).select(user -> Select.of(LiteUserInfo.class, user.FETCHER.id().account().name().deleted())).toList();
            ref.userInfos.addAll(masterDb.queryable(SysAdminEntity.class)
                    .where(admin -> admin.or(() -> {
                        admin.account().like(query.getUser());
                        admin.name().like(query.getUser());
                    })).select(admin -> Select.of(LiteUserInfo.class, admin.FETCHER.id().account().name(),
                            admin.expression().constant(false).as(LiteUserInfo.Fields.deleted))).toList());
        } else {
            ref.userInfos = null;
        }
        var result = logDb.queryable(SysErrorLogEntity.class)
                .whereObject(query)
                .where(errLog -> {
                    if (!isSuperAdmin) {//非超级管理员则需要限定公司/租户
                        errLog.compId().eq(compId);
                    }
                    if (ref.userInfos != null) {
                        errLog.userId().in(ref.userInfos.stream().map(user -> user.getId()).toList());
                    }
                }).orderBy(errLog -> errLog.createTime().desc())
                .select(errLog ->
                        Select.of(SysErrorLogDTO.class, errLog.FETCHER.allFields()))
                .toPageResult(PageInfo.clampPageNum(query.getPageNum()), PageInfo.clampPageSize(query.getPageSize()));
        if (ref.userInfos == null) {
            var userIds = result.getData().stream().map(errLog -> errLog.getUserId()).distinct().toList();
            ref.userInfos = masterDb.queryable(SysUserEntity.class)
                    .where(user -> user.id().in(userIds))
                    .select(user ->
                            Select.of(LiteUserInfo.class, user.FETCHER.id().account().name().deleted()))
                    .toList();
            ref.userInfos.addAll(masterDb.queryable(SysAdminEntity.class)
                    .where(admin -> admin.id().in(userIds))
                    .select(admin -> Select.of(LiteUserInfo.class, admin.FETCHER.id().account().name()
                            , admin.expression().constant(false).as(LiteUserInfo.Fields.deleted)))
                    .toList());
        }
        result.getData().forEach(errLog -> {
            var user = ref.userInfos.stream().filter(info -> info.getId().equals(errLog.getUserId())).findFirst().orElse(null);
            errLog.setUser(user != null ? user.getAccount() + "(" + user.getName() + ")" + (user.getDeleted() ? "(已删除)" : "") : "");
        });
        return result;
    }

    @Override
    public List<SysReqLogRetryDTO> getReqRetryLogList(@NotNull(message = "logId不能为null") Long logId) {
        awaitLogTables();
        var logList = logDb.queryable(SysReqLogRetryEntity.class)
                .where(reqLogRetry -> reqLogRetry.logId().eq(logId))
                .orderBy(reqLogRetry -> reqLogRetry.time().desc())
                .select(SysReqLogRetryDTO.class)
                .toList();
        var userList = masterDb.queryable(SysUserEntity.class)
                .where(user -> user.id().in(logList.stream().map(log -> log.getUserId()).distinct().toList()))
                .select(user -> Select.of(LiteUserInfo.class, user.FETCHER.id().account().name().deleted()))
                .toList();
        var apiConfigList = masterDb.queryable(SysApiConfigEntity.class)
                .where(apiConfig -> apiConfig.id().in(logList.stream().map(log -> log.getConfigId()).distinct().toList()))
                .select(apiConfig -> Select.of(SysReqLogRetryDTO.InternalApiConfig.class, apiConfig.FETCHER.allFields()))
                .toList();
        logList.forEach(log -> {
            var userInfo = userList.stream().filter(user -> user.getId().equals(log.getUserId())).findFirst().orElse(null);
            log.setUser(userInfo != null ? userInfo.getAccount() + "(" + userInfo.getName() + ")" + (userInfo.getDeleted() ? "(已删除)" : "") : "");
            var apiConfig = apiConfigList.stream().filter(api -> api.getId().equals(log.getConfigId())).findFirst().orElse(null);
            log.setApiConfig(apiConfig);
        });
        return logList;
    }

    @Override
    public EasyPageResult<SysLoginLogDTO> queryLoginLogByPage(@NotNull(message = "请求参数不能为空") @Validated SysLoginLogQuery query) {
        awaitLogTables();
        var userInfo = AuthSupport.getUserInfo();
        boolean isSuperAdmin = userInfo != null && userInfo.isSuperAdmin();
        var compId = AuthSupport.getCompIdNotNull();
        var ref = new Object() {
            List<LiteUserInfo> userInfos;
        };
        var masterDb = DbUtils.getEasyEntityQuery();
        if (StringUtils.isNotEmpty(query.getUserName())) {
            ref.userInfos = masterDb.queryable(SysUserEntity.class)
                    .where(user -> user.or(() -> {
                        user.account().like(query.getUserName());
                        user.name().like(query.getUserName());
                    })).select(user -> Select.of(LiteUserInfo.class, user.FETCHER.id().account().name().deleted())).toList();
            ref.userInfos.addAll(masterDb.queryable(SysAdminEntity.class)
                    .where(admin -> admin.or(() -> {
                        admin.account().like(query.getUserName());
                        admin.name().like(query.getUserName());
                    })).select(admin -> Select.of(LiteUserInfo.class, admin.FETCHER.id().account().name(),
                            admin.expression().constant(false).as(LiteUserInfo.Fields.deleted))).toList());
        } else {
            ref.userInfos = null;
        }
        var result = logDb.queryable(SysLoginLogEntity.class)
                .whereObject(query)
                .where(loginLog -> {
                    if (!isSuperAdmin) {//非超级管理员则需要限定公司/租户
                        loginLog.compId().eq(compId);
                    }
                    if (ref.userInfos != null) {
                        loginLog.userId().in(ref.userInfos.stream().map(user -> user.getId()).toList());
                    }
                }).orderBy(loginLog -> loginLog.time().desc())
                .select(loginLog ->
                        Select.of(SysLoginLogDTO.class, loginLog.FETCHER.allFields()))
                .toPageResult(PageInfo.clampPageNum(query.getPageNum()), PageInfo.clampPageSize(query.getPageSize()));
        if (ref.userInfos == null) {
            var userIds = result.getData().stream().map(loginLog -> loginLog.getUserId()).distinct().toList();
            ref.userInfos = masterDb.queryable(SysUserEntity.class)
                    .where(user -> user.id().in(userIds))
                    .select(user ->
                            Select.of(LiteUserInfo.class, user.FETCHER.id().account().name().deleted()))
                    .toList();
            ref.userInfos.addAll(masterDb.queryable(SysAdminEntity.class)
                    .where(admin -> admin.id().in(userIds))
                    .select(admin -> Select.of(LiteUserInfo.class, admin.FETCHER.id().account().name(),
                            admin.expression().constant(false).as(LiteUserInfo.Fields.deleted)))
                    .toList());
        }
        result.getData().forEach(loginLog -> {
            var user = ref.userInfos.stream().filter(info -> info.getId().equals(loginLog.getUserId())).findFirst().orElse(null);
            loginLog.setUserName(user != null ? user.getAccount() + "(" + user.getName() + ")" + (user.getDeleted() ? "(已删除)" : "") : "");
        });
        return result;
    }

    @Override
    public EasyPageResult<SysTaskLogDTO> getTaskLogPageList(@NotNull(message = "请求查询参数不能为null") TaskLogQuery query) {
        awaitLogTables();
        var ref = new Object() {
            List<LiteUserInfo> userInfos;
        };
        if (StringUtils.isNotEmpty(query.getUser())) {
            ref.userInfos = masterDb.queryable(SysUserEntity.class)
                    .where(user -> user.or(() -> {
                        user.account().like(query.getUser());
                        user.name().like(query.getUser());
                    })).select(user -> Select.of(LiteUserInfo.class, user.FETCHER.id().account().name().deleted())).toList();
            ref.userInfos.addAll(masterDb.queryable(SysAdminEntity.class)
                    .where(admin -> admin.or(() -> {
                        admin.account().like(query.getUser());
                        admin.name().like(query.getUser());
                    })).select(admin -> Select.of(LiteUserInfo.class, admin.FETCHER.id().account().name(),
                            admin.expression().constant(false).as(LiteUserInfo.Fields.deleted))).toList());
        } else {
            ref.userInfos = null;
        }
        var result = logDb.queryable(SysTaskLogEntity.class)
                .whereObject(query)
                .where(taskLog -> {
                    if (ref.userInfos != null) {
                        taskLog.userId().in(ref.userInfos.stream().map(user -> user.getId()).toList());
                    }
                })
                .orderByObject(query.getSortParam() != null, query.getSortParam())
                .orderBy(query.getSortParam() == null, taskLog -> taskLog.time().desc())
                .select(taskLog -> Select.of(SysTaskLogDTO.class, taskLog.FETCHER.allFields()))
                .toPageResult(PageInfo.clampPageNum(query.getPageNum()), PageInfo.clampPageSize(query.getPageSize()));
        if (ref.userInfos == null) {
            var userIds = result.getData().stream().map(taskLog -> taskLog.getUserId()).distinct().toList();
            ref.userInfos = masterDb.queryable(SysUserEntity.class)
                    .where(user -> user.id().in(userIds))
                    .select(user -> Select.of(LiteUserInfo.class, user.FETCHER.id().account().name().deleted()))
                    .toList();
            ref.userInfos.addAll(masterDb.queryable(SysAdminEntity.class)
                    .where(admin -> admin.id().in(userIds))
                    .select(admin -> Select.of(LiteUserInfo.class, admin.FETCHER.id().account().name(),
                            admin.expression().constant(false).as(LiteUserInfo.Fields.deleted)))
                    .toList());
        }
        result.getData().forEach(taskLog -> {
            var user = ref.userInfos.stream().filter(info -> info.getId().equals(taskLog.getUserId())).findFirst().orElse(null);
            taskLog.setUser(user != null ? user.getAccount() + "(" + user.getName() + ")" + (user.getDeleted() ? "(已删除)" : "") : "");
        });
        return result;
    }

    @Override
    public SysAccessLogDTO getAccessLogDetail(Long id) {
        awaitLogTables();
        AssertUtils.notNull(id, "id不能为null");
        var userInfo = AuthSupport.getUserInfo();
        boolean isSuperAdmin = userInfo != null && userInfo.isSuperAdmin();
        var compId = AuthSupport.getCompIdNotNull();
        var detail = logDb.queryable(SysAccessLogEntity.class)
                .where(accessLog -> {
                    accessLog.id().eq(id);
                    if (!isSuperAdmin) {//非超级管理员则需要限定公司/租户
                        accessLog.compId().eq(compId);
                    }
                })
                .select(accessLog -> Select.of(SysAccessLogDTO.class, accessLog.FETCHER.allFields()))
                .firstOrNull();
        AssertUtils.notNull(detail, "ID[" + id + "]对应的日志不存在或无权查看");
        detail.setUser(userDisplay(detail.getUserId()));
        if (!isSuperAdmin) {
            maskAccessLog(detail, true);
        }
        return detail;
    }

    @Override
    public SysOpLogDTO getOpLogDetail(Long id) {
        awaitLogTables();
        AssertUtils.notNull(id, "id不能为null");
        var userInfo = AuthSupport.getUserInfo();
        boolean isSuperAdmin = userInfo != null && userInfo.isSuperAdmin();
        var compId = AuthSupport.getCompIdNotNull();
        var detail = logDb.queryable(SysOpLogEntity.class)
                .where(opLog -> {
                    opLog.id().eq(id);
                    if (!isSuperAdmin) {//非超级管理员则需要限定公司/租户
                        opLog.compId().eq(compId);
                    }
                })
                .select(opLog -> Select.of(SysOpLogDTO.class, opLog.FETCHER.allFields()))
                .firstOrNull();
        AssertUtils.notNull(detail, "ID[" + id + "]对应的日志不存在或无权查看");
        detail.setUser(userDisplay(detail.getUserId()));
        if (!isSuperAdmin) {
            maskOpLog(detail, true);
        }
        return detail;
    }

    @Override
    public SysReqLogDTO getReqLogDetail(Long id) {
        awaitLogTables();
        AssertUtils.notNull(id, "id不能为null");
        //SysReqLogEntity的compId有@CompId注解，查询自动限定当前公司/租户
        var detail = logDb.queryable(SysReqLogEntity.class)
                .whereById(id)
                .select(reqLog -> Select.of(SysReqLogDTO.class, reqLog.FETCHER.allFields()))
                .firstOrNull();
        AssertUtils.notNull(detail, "ID[" + id + "]对应的请求日志不存在或无权查看");
        detail.setUser(userDisplay(detail.getUserId()));
        if (AuthSupport.hasPerm(Perms.LOG_REQ_API_CONFIG)) {
            var apiConfig = masterDb.queryable(SysApiConfigEntity.class).whereById(detail.getConfigId()).firstOrNull();
            if (apiConfig != null) {
                detail.setApiConfig(BeanUtils.copyProperties(apiConfig, SysReqLogDTO.InternalApiConfig.class));
            }
        }
        if (!viewerIsSuperAdmin()) {
            maskReqLog(detail, true);
        }
        return detail;
    }

    @Override
    public String readLogPayload(String type, Long id, String field) {
        var logType = PayloadStore.parseType(type);
        var payloadField = PayloadStore.parseField(field);
        AssertUtils.notNull(logType, "不支持的日志类型[" + type + "]");
        AssertUtils.notNull(payloadField, "不支持的正文类型[" + field + "]");
        AssertUtils.isTrue(logType != PayloadStore.LogType.MCP, "MCP调用日志正文请使用专用接口读取");
        AssertUtils.notNull(id, "id不能为null");
        awaitLogTables();
        Boolean inPayload;
        Long fileId;
        switch (logType) {
            case ACCESS -> {
                var detail = getAccessLogDetail(id);
                inPayload = payloadField == PayloadStore.Field.BODY
                        ? detail.getBodyInPayload() : detail.getResultInPayload();
                fileId = payloadField == PayloadStore.Field.BODY
                        ? detail.getBodyFileId() : detail.getResultFileId();
            }
            case OP -> {
                var detail = getOpLogDetail(id);
                inPayload = payloadField == PayloadStore.Field.BODY
                        ? detail.getBodyInPayload() : detail.getResultInPayload();
                fileId = payloadField == PayloadStore.Field.BODY
                        ? detail.getBodyFileId() : detail.getResultFileId();
            }
            default -> {
                var detail = getReqLogDetail(id);
                inPayload = payloadField == PayloadStore.Field.BODY
                        ? detail.getBodyInPayload() : detail.getResultInPayload();
                fileId = payloadField == PayloadStore.Field.BODY
                        ? detail.getBodyFileId() : detail.getResultFileId();
            }
        }
        AssertUtils.isTrue(Boolean.TRUE.equals(inPayload), "该正文未转存为独立文件");
        AssertUtils.notNull(fileId, "该正文未转存为独立文件");
        var text = readPayloadFile(logCompId(logType, id), fileId);
        AssertUtils.notNull(text, "正文已过保留期或转存失败，无法查看");
        return maskForViewer(text);
    }

    /**
     * 查询日志行的公司/租户ID（忽略租户过滤），用于以日志归属租户读取正文文件
     *
     * @param type 日志类型
     * @param id   日志ID
     * @return 公司/租户ID，日志不存在时为null
     */
    private Long logCompId(PayloadStore.LogType type, Long id) {
        return switch (type) {
            case ACCESS -> logDb.queryable(SysAccessLogEntity.class)
                    .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysAccessLogEntity.class))))
                    .whereById(id)
                    .select(accessLog -> accessLog.compId())
                    .firstOrNull();
            case OP -> logDb.queryable(SysOpLogEntity.class)
                    .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysOpLogEntity.class))))
                    .whereById(id)
                    .select(opLog -> opLog.compId())
                    .firstOrNull();
            case REQ -> logDb.queryable(SysReqLogEntity.class)
                    .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysReqLogEntity.class))))
                    .whereById(id)
                    .select(reqLog -> reqLog.compId())
                    .firstOrNull();
            //MCP 调用日志表不含租户列
            case MCP -> null;
            //数据流样例正文由运行记录服务直接读取，不经过日志正文查看入口
            case DF -> null;
        };
    }

    /**
     * 按日志归属租户读取正文文件；超级管理员跨租户查看时临时切换上下文，读完立即恢复
     *
     * @param compId 日志所属公司/租户
     * @param fileId 正文文件ID
     * @return 正文内容，文件不存在或租户上下文无法切换时返回null
     */
    private String readPayloadFile(Long compId, Long fileId) {
        if (fileId == null) {
            return null;
        }
        var originCompId = AuthSupport.getCompId();
        boolean switched = compId != null && !compId.equals(originCompId);
        if (switched) {
            try {
                AuthSupport.setCompId(compId);
            } catch (Throwable e) {
                log.warn("==> 切换日志正文读取租户失败,compId:{},原因:{}", compId, e.getMessage());
                return null;
            }
        }
        try {
            return payloadStore.read(fileId);
        } finally {
            if (switched && originCompId != null) {
                AuthSupport.setCompId(originCompId);
            }
        }
    }

    @Override
    public String readRetryLogPayload(Long id, String field) {
        var payloadField = PayloadStore.parseField(field);
        AssertUtils.notNull(payloadField, "不支持的正文类型[" + field + "]");
        AssertUtils.notNull(id, "id不能为null");
        awaitLogTables();
        //SysReqLogRetryEntity的compId有@CompId注解，查询自动限定当前公司/租户
        var retryLog = logDb.queryable(SysReqLogRetryEntity.class).whereById(id).firstOrNull();
        AssertUtils.notNull(retryLog, "ID[" + id + "]对应的重试记录不存在或无权查看");
        var inPayload = payloadField == PayloadStore.Field.BODY
                ? retryLog.getBodyInPayload() : retryLog.getResultInPayload();
        var fileId = payloadField == PayloadStore.Field.BODY
                ? retryLog.getBodyFileId() : retryLog.getResultFileId();
        AssertUtils.isTrue(Boolean.TRUE.equals(inPayload), "该正文未转存为独立文件");
        AssertUtils.notNull(fileId, "该正文未转存为独立文件");
        var text = readPayloadFile(retryLog.getCompId(), fileId);
        AssertUtils.notNull(text, "正文已过保留期或转存失败，无法查看");
        return maskForViewer(text);
    }

    /**
     * 当前访问者是否为超级管理员（超级管理员查看日志不做脱敏）
     */
    private boolean viewerIsSuperAdmin() {
        var userInfo = AuthSupport.getUserInfo();
        return userInfo != null && userInfo.isSuperAdmin();
    }

    /**
     * 正文文本按访问者脱敏
     */
    private String maskForViewer(String text) {
        return viewerIsSuperAdmin() ? text : LogPayloadMasker.maskText(text);
    }

    private void maskAccessLog(SysAccessLogDTO dto, boolean withBody) {
        if (dto == null) {
            return;
        }
        dto.setQueryString(LogPayloadMasker.maskText(dto.getQueryString()));
        dto.setRequestHeader(LogPayloadMasker.maskHeaders(dto.getRequestHeader()));
        dto.setResponseHeader(LogPayloadMasker.maskHeaders(dto.getResponseHeader()));
        if (withBody) {
            dto.setBody(LogPayloadMasker.maskText(dto.getBody()));
            dto.setResult(LogPayloadMasker.maskText(dto.getResult()));
        }
    }

    private void maskOpLog(SysOpLogDTO dto, boolean withBody) {
        if (dto == null) {
            return;
        }
        dto.setQueryString(LogPayloadMasker.maskText(dto.getQueryString()));
        dto.setRequestHeader(LogPayloadMasker.maskHeaders(dto.getRequestHeader()));
        dto.setResponseHeader(LogPayloadMasker.maskHeaders(dto.getResponseHeader()));
        if (withBody) {
            dto.setBody(LogPayloadMasker.maskText(dto.getBody()));
            dto.setResult(LogPayloadMasker.maskText(dto.getResult()));
        }
    }

    private void maskReqLog(SysReqLogDTO dto, boolean withBody) {
        if (dto == null) {
            return;
        }
        dto.setRequestHeader(LogPayloadMasker.maskHeaders(dto.getRequestHeader()));
        dto.setResponseHeader(LogPayloadMasker.maskHeaders(dto.getResponseHeader()));
        if (withBody) {
            dto.setBody(LogPayloadMasker.maskText(dto.getBody()));
            dto.setResult(LogPayloadMasker.maskText(dto.getResult()));
        }
    }

    @Override
    public void addMcpCallLog(SysMcpCallLogEntity entry) {
        if (entry == null) {
            return;
        }
        try {
            if (entry.getId() == null) {
                entry.setId(IdUtils.getId());
            }
            var now = entry.getCreateTime() == null ? LocalDateTime.now() : entry.getCreateTime();
            entry.setCreateTime(now);
            if (StringUtils.isNotEmpty(entry.getSessionId())) {
                var session = mcpSessionService.get(entry.getServerKey(), entry.getSessionId());
                if (session != null) {
                    if (StringUtils.isEmpty(entry.getClientName())) {
                        entry.setClientName(session.getClientName());
                    }
                    if (StringUtils.isEmpty(entry.getClientVersion())) {
                        entry.setClientVersion(session.getClientVersion());
                    }
                }
            }
            var args = entry.getPendingArgs();
            entry.setPendingArgs(null);
            if (args != null) {
                entry.setArgsSize(PayloadStore.bytesOf(args));
                if (payloadStore.thresholdHit(args)) {
                    Long fileId = payloadStore.write(PayloadStore.LogType.MCP, entry.getId(), now,
                            PayloadStore.Field.BODY, args);
                    entry.setArgsInPayload(fileId != null);
                    entry.setArgsFileId(fileId);
                    if (fileId != null) {
                        entry.setArgs(PayloadStore.tip("参数", entry.getArgsSize(), true));
                    } else {
                        //转存失败降级：保留前缀便于排障
                        entry.setArgs(PayloadStore.tip("参数", entry.getArgsSize(), false) + "\n"
                                + args.substring(0, Math.min(args.length(), PayloadStore.DEFAULT_LIMIT_BYTES)));
                    }
                } else {
                    entry.setArgsInPayload(false);
                    entry.setArgs(args);
                }
            }
            masterDb.insertable(entry).configure(c -> c.setPrintSQL(false)).executeRows();
        } catch (Throwable e) {
            log.warn("[MCP] 调用日志写入失败（不影响工具调用）", e);
        }
    }

    @Override
    public EasyPageResult<SysMcpCallLogDTO> queryMcpCallLogByPage(
            @NotNull(message = "请求参数不能为空") @Validated SysMcpCallLogQuery query) {
        var result = masterDb.queryable(SysMcpCallLogEntity.class)
                .whereObject(query)
                .where(log -> {
                    var time = query.getTime();
                    if (time != null && time.size() == 2 && time.get(0) != null && time.get(1) != null) {
                        log.createTime().ge(time.get(0));
                        log.createTime().le(time.get(1));
                    }
                })
                .orderBy(log -> log.createTime().desc())
                .select(SysMcpCallLogDTO.class)
                .toPageResult(PageInfo.clampPageNum(query.getPageNum()), PageInfo.clampPageSize(query.getPageSize()));
        var userIds = result.getData().stream().map(SysMcpCallLogDTO::getUserId)
                .filter(Objects::nonNull).distinct().toList();
        if (!userIds.isEmpty()) {
            var userInfos = new ArrayList<>(masterDb.queryable(SysUserEntity.class)
                    .configure(config -> config.setConfigureArgument(
                            Map.of(EasyQueryConfigType.IGNORE_DELETED, List.of(SysUserEntity.class))))
                    .where(user -> user.id().in(userIds))
                    .select(user -> Select.of(LiteUserInfo.class, user.FETCHER.id().account().name().deleted()))
                    .toList());
            userInfos.addAll(masterDb.queryable(SysAdminEntity.class)
                    .where(admin -> admin.id().in(userIds))
                    .select(admin -> Select.of(LiteUserInfo.class, admin.FETCHER.id().account().name(),
                            admin.expression().constant(false).as(LiteUserInfo.Fields.deleted)))
                    .toList());
            result.getData().forEach(item -> {
                var user = userInfos.stream().filter(info -> info.getId().equals(item.getUserId()))
                        .findFirst().orElse(null);
                item.setUser(user != null
                        ? user.getAccount() + "(" + user.getName() + ")" + (user.getDeleted() ? "(已删除)" : "") : "");
            });
        }
        return result;
    }

    @Override
    public String readMcpCallPayload(Long id) {
        AssertUtils.notNull(id, "id不能为null");
        var entry = masterDb.queryable(SysMcpCallLogEntity.class).whereById(id).firstOrNull();
        AssertUtils.notNull(entry, "ID[" + id + "]对应的调用日志不存在");
        if (Boolean.TRUE.equals(entry.getArgsInPayload()) && entry.getArgsFileId() != null) {
            var text = payloadStore.read(entry.getArgsFileId());
            AssertUtils.notNull(text, "参数正文已过保留期或转存失败，无法查看");
            return text;
        }
        return entry.getArgs();
    }

    @Override
    public LogPayloadStorageDTO getPayloadStorage(String type) {
        var logType = PayloadStore.parseType(type);
        AssertUtils.notNull(logType, "不支持的日志类型[" + type + "]");
        var stat = payloadStore.storage(logType);
        var dto = new LogPayloadStorageDTO();
        dto.setType(logType.getDir());
        dto.setBytes(stat.bytes());
        dto.setSize(PayloadStore.formatSize(stat.bytes()));
        dto.setFiles(stat.files());
        dto.setKeepDays(payloadKeepDays(logType));
        dto.setOldest(stat.oldest());
        return dto;
    }

    @Override
    public LogPayloadCleanDTO cleanPayload(String type) {
        var logType = PayloadStore.parseType(type);
        AssertUtils.notNull(logType, "不支持的日志类型[" + type + "]");
        awaitLogTables();
        var stat = payloadStore.cleanExpired(logType);
        var dto = new LogPayloadCleanDTO();
        dto.setFiles(stat.files());
        dto.setBytes(stat.bytes());
        dto.setSize(PayloadStore.formatSize(stat.bytes()));
        return dto;
    }

    /**
     * 某类日志正文文件对应的保留天数
     *
     * @param type 日志类型
     * @return 保留天数，未配置时为 null（表示不清理）
     */
    private Integer payloadKeepDays(PayloadStore.LogType type) {
        return switch (type) {
            case ACCESS -> accessLogExp;
            case OP -> opLogExp;
            case REQ -> reqLogExp;
            case MCP -> mcpLogExp;
            //数据流样例正文保留期跟随运行记录，另加文件缓冲
            case DF -> {
                var days = configService.getInteger(ConfigKey.DATAFLOW_RUN_EXP);
                yield days == null ? null : days > 0 ? days + PayloadStore.LogType.DF.getBufferDays() : null;
            }
        };
    }

    /**
     * 用户展示名（账号(姓名)，已删除则追加标记），超级管理员也可能出现在日志中
     *
     * @param userId 用户ID
     * @return 展示名，查不到时返回空串
     */
    private String userDisplay(Long userId) {
        if (userId == null) {
            return "";
        }
        var user = masterDb.queryable(SysUserEntity.class)
                .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_DELETED, List.of(SysUserEntity.class))))
                .where(u -> u.id().eq(userId))
                .select(u -> Select.of(LiteUserInfo.class, u.FETCHER.id().account().name().deleted()))
                .firstOrNull();
        if (user != null) {
            return user.getAccount() + "(" + user.getName() + ")" + (user.getDeleted() ? "(已删除)" : "");
        }
        var admin = masterDb.queryable(SysAdminEntity.class)
                .where(a -> a.id().eq(userId))
                .select(a -> Select.of(LiteUserInfo.class, a.FETCHER.id().account().name(),
                        a.expression().constant(false).as(LiteUserInfo.Fields.deleted)))
                .firstOrNull();
        return admin == null ? "" : admin.getAccount() + "(" + admin.getName() + ")";
    }

    @Override
    @Lock(value = LockKey.RE_PUSH_REQ_LOG + "${id}", name = "重推请求日志")
    public void rePushReqLog(Long id) {
        awaitLogTables();
        AssertUtils.notNull(id, "id不能为null");
        var reqLog = logDb.queryable(SysReqLogEntity.class).whereById(id).firstOrNull();
        AssertUtils.notNull(reqLog, "ID[" + id + "]对应的请求日志不存在");
        AssertUtils.isTrue(!reqLog.isSuccess(), "ID[" + id + "]对应的请求日志已经成功，不能再次重推");
        AssertUtils.isTrue(reqLog.isFinish(), "ID[" + id + "]对应的请求日志在自动重试中，不能手动重推");
        var req = HttpSupport.of(reqLog.getCode()).setLog(reqLog).url(reqLog.getUrl());
        reqLog.getRequestHeader().forEach((key, value) -> {
            if (ListUtils.isNotEmpty(value)) {
                value.forEach(v -> req.addHead(key, v));
            }
        });
        //请求体超过阈值时库里只有提示串，重推前从正文文件读回原文
        var body = reqLog.getBody();
        if (Boolean.TRUE.equals(reqLog.getBodyInPayload())) {
            body = readPayloadFile(reqLog.getCompId(), reqLog.getBodyFileId());
            AssertUtils.notNull(body, "ID[" + id + "]对应的请求正文已过保留期或转存失败，无法重推");
        }
        if (StringUtils.isNotEmpty(body)) {
            var bodyType = getRequestBodyType(reqLog.getRequestHeader());
            switch (bodyType) {
                case FORM:
                    req.formBody(JsonUtils.deserialize(body));
                    break;
                case XML:
                    req.xmlBody(body);
                    break;
                default:
                    req.jsonBody(body);
                    break;
            }
        }
        req.execute();
    }

    @Override
    public void clearExpLog() {
        awaitLogTables();
        if (opLogExp != null && opLogExp > 0) {
            var deadline = LocalDateTime.now().minusDays(opLogExp);
            int rows = clearExpiredInBatches("操作日志",
                    (cursor, limit) -> logDb.queryable(SysOpLogEntity.class)
                            .where(l -> {
                                l.id().gt(cursor);
                                l.time().le(deadline);
                            })
                            .orderBy(l -> l.id().asc())
                            .limit(0, limit)
                            .select(l -> l.id())
                            .toList(),
                    ids -> logDb.deletable(SysOpLogEntity.class)
                            .where(l -> l.id().in(ids))
                            .allowDeleteStatement(true).executeRows());
            log.info("操作日志清理完成：删除[{}]条", rows);
            payloadStore.cleanExpired(PayloadStore.LogType.OP);
            payloadStore.purgeDeleted(PayloadStore.LogType.OP, PAYLOAD_DELETED_KEEP_DAYS);
        }
        if (accessLogExp != null && accessLogExp > 0) {
            var deadline = LocalDateTime.now().minusDays(accessLogExp);
            int rows = clearExpiredInBatches("访问日志",
                    (cursor, limit) -> logDb.queryable(SysAccessLogEntity.class)
                            .where(l -> {
                                l.id().gt(cursor);
                                l.time().le(deadline);
                            })
                            .orderBy(l -> l.id().asc())
                            .limit(0, limit)
                            .select(l -> l.id())
                            .toList(),
                    ids -> logDb.deletable(SysAccessLogEntity.class)
                            .where(l -> l.id().in(ids))
                            .allowDeleteStatement(true).executeRows());
            log.info("访问日志清理完成：删除[{}]条", rows);
            payloadStore.cleanExpired(PayloadStore.LogType.ACCESS);
            payloadStore.purgeDeleted(PayloadStore.LogType.ACCESS, PAYLOAD_DELETED_KEEP_DAYS);
        }
        if (errorLogExp != null && errorLogExp > 0) {
            var deadline = LocalDateTime.now().minusDays(errorLogExp);
            int rows = clearExpiredInBatches("错误日志",
                    (cursor, limit) -> logDb.queryable(SysErrorLogEntity.class)
                            .where(l -> {
                                l.id().gt(cursor);
                                l.createTime().le(deadline);
                            })
                            .orderBy(l -> l.id().asc())
                            .limit(0, limit)
                            .select(l -> l.id())
                            .toList(),
                    ids -> logDb.deletable(SysErrorLogEntity.class)
                            .where(l -> l.id().in(ids))
                            .allowDeleteStatement(true).executeRows());
            log.info("错误日志清理完成：删除[{}]条", rows);
        }
        if (loginLogExp != null && loginLogExp > 0) {
            var deadline = LocalDateTime.now().minusDays(loginLogExp);
            //SysLoginLogEntity.class中的compId有@CompId注解，如果不配置成忽略则需要指定当前的公司/租户ID，否则会报当前上下文无公司/租户ID的错误
            int rows = clearExpiredInBatches("登录日志",
                    (cursor, limit) -> logDb.queryable(SysLoginLogEntity.class)
                            .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                            .where(l -> {
                                l.id().gt(cursor);
                                l.time().le(deadline);
                            })
                            .orderBy(l -> l.id().asc())
                            .limit(0, limit)
                            .select(l -> l.id())
                            .toList(),
                    ids -> logDb.deletable(SysLoginLogEntity.class)
                            .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                            .where(l -> l.id().in(ids))
                            .allowDeleteStatement(true).executeRows());
            log.info("登录日志清理完成：删除[{}]条", rows);
        }
        if (reqLogExp != null && reqLogExp > 0) {
            var deadline = LocalDateTime.now().minusDays(reqLogExp);
            //SysReqLogRetryEntity/SysReqLogEntity中的compId有@CompId注解，如果不配置成忽略则需要指定当前的公司/租户ID，否则会报当前上下文无公司/租户ID的错误
            //重试记录按被重试请求的时间判定过期，先删重试记录再删请求日志
            int retryRows = clearExpiredInBatches("请求重试日志",
                    (cursor, limit) -> logDb.queryable(SysReqLogRetryEntity.class)
                            .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                            .where(r -> {
                                r.id().gt(cursor);
                                r.reqLog().time().le(deadline);
                            })
                            .orderBy(r -> r.id().asc())
                            .limit(0, limit)
                            .select(r -> r.id())
                            .toList(),
                    ids -> logDb.deletable(SysReqLogRetryEntity.class)
                            .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                            .where(r -> r.id().in(ids))
                            .allowDeleteStatement(true).executeRows());
            int rows = clearExpiredInBatches("请求日志",
                    (cursor, limit) -> logDb.queryable(SysReqLogEntity.class)
                            .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                            .where(l -> {
                                l.id().gt(cursor);
                                l.time().le(deadline);
                            })
                            .orderBy(l -> l.id().asc())
                            .limit(0, limit)
                            .select(l -> l.id())
                            .toList(),
                    ids -> logDb.deletable(SysReqLogEntity.class)
                            .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                            .where(l -> l.id().in(ids))
                            .allowDeleteStatement(true).executeRows());
            log.info("请求日志清理完成：重试记录[{}]条，请求日志[{}]条", retryRows, rows);
            payloadStore.cleanExpired(PayloadStore.LogType.REQ);
            payloadStore.purgeDeleted(PayloadStore.LogType.REQ, PAYLOAD_DELETED_KEEP_DAYS);
        }
        if (taskLogExp != null && taskLogExp > 0) {
            var deadline = LocalDateTime.now().minusDays(taskLogExp);
            int rows = clearExpiredInBatches("定时任务日志",
                    (cursor, limit) -> logDb.queryable(SysTaskLogEntity.class)
                            .where(l -> {
                                l.id().gt(cursor);
                                l.time().le(deadline);
                            })
                            .orderBy(l -> l.id().asc())
                            .limit(0, limit)
                            .select(l -> l.id())
                            .toList(),
                    ids -> logDb.deletable(SysTaskLogEntity.class)
                            .where(l -> l.id().in(ids))
                            .allowDeleteStatement(true).executeRows());
            log.info("定时任务日志清理完成：删除[{}]条", rows);
        }
        if (mcpLogExp != null && mcpLogExp > 0) {
            int rows = clearExpiredMcpCallLog(LocalDateTime.now().minusDays(mcpLogExp));
            var cleaned = payloadStore.cleanExpired(PayloadStore.LogType.MCP);
            var purged = payloadStore.purgeDeleted(PayloadStore.LogType.MCP, PAYLOAD_DELETED_KEEP_DAYS);
            log.info("[MCP] 调用日志清理完成：删除日志[{}]条，回收正文文件[{}]个，物理清除已删记录[{}]条",
                    rows, cleaned.files(), purged);
        }
        if (monitorKeepDays != null && monitorKeepDays > 0) {
            var deadline = LocalDateTime.now().minusDays(monitorKeepDays);
            int rows = clearExpiredInBatches("监控采样",
                    (cursor, limit) -> logDb.queryable(SysMonitorSampleEntity.class)
                            .where(l -> {
                                l.id().gt(cursor);
                                l.time().le(deadline);
                            })
                            .orderBy(l -> l.id().asc())
                            .limit(0, limit)
                            .select(l -> l.id())
                            .toList(),
                    ids -> logDb.deletable(SysMonitorSampleEntity.class)
                            .where(l -> l.id().in(ids))
                            .allowDeleteStatement(true).executeRows());
            log.info("监控采样清理完成：删除[{}]条", rows);
        }
        if (DatabaseEnum.H2.equals(DbUtils.getDbType(logDb))) {
            logDb.sqlExecute("CHECKPOINT SYNC;");
        }
    }

    /**
     * 按 id 游标分批删除过期日志：每批独立短事务并短暂让出数据库，
     * 单轮受行数与耗时上限约束，未删完的积压留待下一轮
     *
     * @param label   表名（日志定位用）
     * @param idQuery 按 id 游标查询一批过期行 id（cursor, limit）
     * @param deleter 按 id 集合删除并返回删除行数
     * @return 本轮删除行数
     */
    private int clearExpiredInBatches(String label,
                                      java.util.function.BiFunction<Long, Integer, List<Long>> idQuery,
                                      java.util.function.ToLongFunction<List<Long>> deleter) {
        int total = 0;
        long lastId = 0;
        long endAt = System.currentTimeMillis() + CLEAN_TIME_BUDGET_MS;
        while (total < CLEAN_MAX_ROWS) {
            if (System.currentTimeMillis() >= endAt) {
                log.warn("==> [{}]清理达到单轮耗时上限[{}ms]，本轮已删[{}]条，剩余留待下一轮",
                        label, CLEAN_TIME_BUDGET_MS, total);
                break;
            }
            int limit = Math.min(CLEAN_BATCH_ROWS, CLEAN_MAX_ROWS - total);
            List<Long> ids;
            try {
                ids = idQuery.apply(lastId, limit);
            } catch (Throwable e) {
                log.error("==> [{}]查询过期记录失败（游标={}），本轮结束", label, lastId, e);
                break;
            }
            if (ids == null || ids.isEmpty()) {
                break;
            }
            lastId = ids.getLast();
            try {
                total = (int) (total + deleter.applyAsLong(ids));
            } catch (Throwable e) {
                log.error("==> [{}]删除过期记录失败（游标={}），本轮结束", label, lastId, e);
                break;
            }
            if (ids.size() < limit) {
                break;
            }
            try {
                Thread.sleep(CLEAN_BATCH_PAUSE_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        if (total >= CLEAN_MAX_ROWS) {
            log.warn("==> [{}]清理达到单轮行数上限[{}]，剩余留待下一轮", label, CLEAN_MAX_ROWS);
        }
        return total;
    }

    /**
     * 物理删除过期的 MCP 调用日志（按 id 游标分批，避免积压时一次性删除导致长事务）
     *
     * @param deadline 截止时间（创建时间早于该值视为过期）
     * @return 删除行数
     */
    private int clearExpiredMcpCallLog(LocalDateTime deadline) {
        int total = 0;
        long lastId = 0;
        while (true) {
            long cursor = lastId;
            try {
                var ids = masterDb.queryable(SysMcpCallLogEntity.class)
                        .where(log -> {
                            log.createTime().le(deadline);
                            log.id().gt(cursor);
                        })
                        .orderBy(log -> log.id().asc())
                        .limit(0, 500)
                        .select(log -> log.id())
                        .toList();
                if (ids.isEmpty()) {
                    return total;
                }
                lastId = ids.getLast();
                total = (int) (total + masterDb.deletable(SysMcpCallLogEntity.class)
                        .where(log -> log.id().in(ids))
                        .allowDeleteStatement(true).executeRows());
                if (ids.size() < 500) {
                    return total;
                }
            } catch (Throwable e) {
                log.error("[MCP] 调用日志清理失败（游标={}），本轮结束", cursor, e);
                return total;
            }
        }
    }

    @Override
    public void clearLoginLog() {        awaitLogTables();
        logDb.deletable(SysLoginLogEntity.class).allowDeleteStatement(true).executeRows();
    }

    @Override
    public void clearTaskLog() {
        awaitLogTables();
        logDb.deletable(SysTaskLogEntity.class)
                .where(taskLog -> taskLog.id().isNotNull())//强行凑一个条件，不然ORM框架会报错
                .allowDeleteStatement(true).executeRows();
    }

    @Override
    public SseEmitter getRealTimeLog() {
        SseEmitter emitter = new SseEmitter(-1);
        emitter.onError(_ -> emitters.remove(emitter));
        emitter.onCompletion(() -> emitters.remove(emitter));
        emitters.add(emitter);
        return emitter;
    }

    @Override
    public void renewal() {
        //续期请求与SSE连接可能落在不同节点，且实时日志页聚合全部节点的日志流，故续期保持全局广播唤醒各节点发布
        eventBusService.publishAsync(new LogEvent(true, null));
    }

    @Override
    public boolean isMonitorEnabled() {
        return Boolean.TRUE.equals(monitorEnabled);
    }

    @Override
    public void collectMonitor() {
        if (!monitorCollecting.compareAndSet(false, true)) {
            return;
        }
        try {
            if (!Boolean.TRUE.equals(monitorEnabled)) {
                return;
            }
            SysMonitorSnapshotDTO dto = MonitorSupport.sample(true);
            if (dto == null) {
                return;
            }
            fillMonitorNode(dto);
            publishMonitorSnapshot(dto);
            appendMonitorTrend(dto);
            MonitorSupport.refreshDiskAsync();
            persistMonitor(dto);
            reportForwardMetrics(dto.getNodeId());
        } catch (Throwable e) {
            log.warn("==> 系统监控采集失败", e);
        } finally {
            monitorCollecting.set(false);
        }
    }

    @Override
    public SysMonitorSnapshotDTO currentSnapshot() {
        if (!Boolean.TRUE.equals(monitorEnabled)) {
            return null;
        }
        SysMonitorSnapshotDTO cached = monitorNodeService.getLatest(IdUtils.getWorkerId());
        if (cached != null && cached.getTime() != null
                && Duration.between(cached.getTime(), LocalDateTime.now()).getSeconds() < MONITOR_SNAPSHOT_FRESH_SECONDS) {
            return cached;
        }
        SysMonitorSnapshotDTO dto = MonitorSupport.sample(false);
        if (dto == null) {
            return cached;
        }
        fillMonitorNode(dto);
        publishMonitorSnapshot(dto);
        appendMonitorTrend(dto);
        return dto;
    }

    @Override
    public List<MonitorSeriesPointDTO> getMonitorTrend(MonitorTrendQuery query) {
        if (!Boolean.TRUE.equals(monitorEnabled)) {
            return List.of();
        }
        AssertUtils.notNull(query, "查询参数不能为null");
        int nodeId = query.getNodeId() != null ? query.getNodeId() : defaultMonitorNodeId();
        int minutes = query.getMinutes() == null || query.getMinutes() <= 0
                ? IMonitorNodeService.TREND_KEEP_MINUTES
                : Math.min(query.getMinutes(), IMonitorNodeService.TREND_KEEP_MINUTES);
        long since = System.currentTimeMillis() - minutes * 60_000L;
        return monitorNodeService.listTrend(nodeId, since);
    }

    /**
     * 监控默认节点：不指定节点时取在线清单中节点ID最小者（跨节点稳定），无快照时退回本节点
     *
     * @return 默认节点ID
     */
    private int defaultMonitorNodeId() {
        try {
            var stable = monitorNodeService.listLatestSnapshots().stream()
                    .map(SysMonitorSnapshotDTO::getNodeId)
                    .filter(Objects::nonNull)
                    .min(Integer::compareTo)
                    .orElse(null);
            if (stable != null) {
                return stable;
            }
        } catch (Throwable e) {
            log.debug("==> 获取监控默认节点失败，回退本节点：{}", e.getMessage());
        }
        return IdUtils.getWorkerId();
    }

    /**
     * 上报本节点 leader 转发指标到节点服务（集群形态写入共享缓存并带TTL）
     *
     * @param nodeId 本节点ID
     */
    private void reportForwardMetrics(Integer nodeId) {
        if (nodeId == null) {
            return;
        }
        try {
            var snapshot = ForwardMetrics.snapshot();
            monitorNodeService.saveForward(nodeId, snapshot == null ? ForwardMetrics.zero() : snapshot);
        } catch (Throwable e) {
            log.warn("==> 上报转发指标失败", e);
        }
    }

    /**
     * 把真实采样点写入实时趋势缓冲（同刻重复点由缓冲实现去重）
     *
     * @param dto 最新快照
     */
    private void appendMonitorTrend(SysMonitorSnapshotDTO dto) {
        try {
            MonitorSeriesPointDTO point = new MonitorSeriesPointDTO();
            point.setTime(dto.getTime());
            point.setTimeMillis(dto.getTimeMillis());
            point.setCpuUsage(dto.getCpuUsage());
            point.setMemUsage(dto.getMemUsage());
            point.setDiskUsage(dto.getDiskUsage());
            point.setHeapUsed(dto.getHeapUsed());
            point.setNonHeapUsed(dto.getNonHeapUsed());
            point.setMetaspaceUsed(dto.getMetaspaceUsed());
            point.setGcCount(dto.getGcCount());
            point.setGcTime(dto.getGcTime());
            point.setOldGcCount(dto.getOldGcCount());
            point.setOldGcTime(dto.getOldGcTime());
            monitorNodeService.appendTrend(dto.getNodeId(), point);
        } catch (Throwable e) {
            log.warn("==> 写入系统监控趋势缓冲失败", e);
        }
    }

    @Override
    public void addMonitorSample(SysMonitorSampleEntity entity) {
        if (entity == null || !isLogTablesReady()) {
            return;
        }
        try {
            logDb.insertable(entity).configure(c -> c.setPrintSQL(false)).executeRows();
        } catch (Throwable e) {
            log.error("==> 系统监控采样入库失败", e);
        }
    }

    @Override
    public EasyPageResult<SysMonitorSampleDTO> getMonitorHistory(MonitorQuery query) {
        awaitLogTables();
        return logDb.queryable(SysMonitorSampleEntity.class)
                .whereObject(query)
                .orderByObject(query.getSortParam() != null, query.getSortParam())
                .orderBy(query.getSortParam() == null, monitor -> monitor.time().desc())
                .select(monitor -> Select.of(SysMonitorSampleDTO.class,
                        monitor.FETCHER.id().nodeId().nodeIp().hostName().time().cpuUsage().cpuCores()
                                .loadAvg().memTotal().memUsed().memUsage().swapTotal().swapUsed()
                                .diskTotal().diskUsed().diskUsage().procCpu().procRss()
                                .heapUsed().heapMax().heapCommitted().nonHeapUsed().metaspaceUsed().metaspaceMax()
                                .gcCount().gcTime().oldGcCount().oldGcTime()
                                .threadCount().threadPeak().classLoaded().jvmUptime()))
                .toPageResult(PageInfo.clampPageNum(query.getPageNum()), PageInfo.clampPageSize(query.getPageSize()));
    }

    @Override
    public List<MonitorSeriesPointDTO> getMonitorSeries(MonitorSeriesQuery query) {
        awaitLogTables();
        AssertUtils.notNull(query, "查询参数不能为null");
        AssertUtils.notNull(query.getNodeId(), "节点不能为空");
        List<LocalDateTime> range = query.getTime();
        AssertUtils.isTrue(range != null && range.size() == 2, "时间范围不能为空");
        LocalDateTime start = range.get(0);
        LocalDateTime end = range.get(1);
        AssertUtils.isTrue(start != null && end != null, "时间范围不能为空");
        AssertUtils.isTrue(!start.isAfter(end), "开始时间不能晚于结束时间");
        int keepDays = monitorKeepDays == null || monitorKeepDays <= 0 ? DEFAULT_MONITOR_KEEP_DAYS : monitorKeepDays;
        AssertUtils.isTrue(Duration.between(start, end).toDays() <= keepDays, "查询时间跨度不能超过" + keepDays + "天");
        long count = logDb.queryable(SysMonitorSampleEntity.class)
                .where(monitor -> {
                    monitor.nodeId().eq(query.getNodeId());
                    monitor.time().ge(start);
                    monitor.time().le(end);
                })
                .count();
        if (count == 0) {
            return List.of();
        }
        AssertUtils.isTrue(count <= MAX_MONITOR_SERIES_ROWS,
                "本次查询的采样数据过多（" + count + "行），请缩小时间范围");
        List<MonitorSeriesPointDTO> rows = logDb.queryable(SysMonitorSampleEntity.class)
                .where(monitor -> {
                    monitor.nodeId().eq(query.getNodeId());
                    monitor.time().ge(start);
                    monitor.time().le(end);
                })
                .orderBy(monitor -> monitor.time().asc())
                .select(monitor -> Select.of(MonitorSeriesPointDTO.class,
                        monitor.FETCHER.time().cpuUsage().memUsage().diskUsage()
                                .heapUsed().nonHeapUsed().metaspaceUsed()
                                .gcCount().gcTime().oldGcCount().oldGcTime()))
                .toList();
        return bucketMonitorSeries(rows, start, end);
    }

    /**
     * 填充快照的节点信息与时间戳
     *
     * @param dto 采集到的快照
     */
    private void fillMonitorNode(SysMonitorSnapshotDTO dto) {
        SysMonitorSnapshotDTO node = monitorNodeService.currentNode();
        dto.setNodeId(node.getNodeId());
        dto.setNodeKey(node.getNodeKey());
        dto.setNodeIp(node.getNodeIp());
        dto.setHostName(node.getHostName());
        if (dto.getTime() == null) {
            dto.setTime(LocalDateTime.now());
        }
        dto.setTimeMillis(dto.getTime().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
    }

    /**
     * 发布本节点最新快照，失败不影响落库
     *
     * @param dto 最新快照
     */
    private void publishMonitorSnapshot(SysMonitorSnapshotDTO dto) {
        try {
            monitorNodeService.saveLatest(dto);
        } catch (Throwable e) {
            log.warn("==> 发布系统监控快照失败", e);
        }
    }

    /**
     * 快照转采样实体入库
     *
     * @param dto 最新快照
     */
    private void persistMonitor(SysMonitorSnapshotDTO dto) {
        if (!isLogTablesReady()) {
            return;
        }
        SysMonitorSampleEntity entity = new SysMonitorSampleEntity();
        entity.setId(IdUtils.getId());
        entity.setNodeId(dto.getNodeId());
        entity.setNodeIp(dto.getNodeIp());
        entity.setHostName(dto.getHostName());
        entity.setTime(dto.getTime());
        entity.setCpuUsage(dto.getCpuUsage());
        entity.setCpuCores(dto.getCpuCores());
        entity.setLoadAvg(dto.getLoadAvg());
        entity.setMemTotal(dto.getMemTotal());
        entity.setMemUsed(dto.getMemUsed());
        entity.setMemUsage(dto.getMemUsage());
        entity.setSwapTotal(dto.getSwapTotal());
        entity.setSwapUsed(dto.getSwapUsed());
        entity.setDiskTotal(dto.getDiskTotal());
        entity.setDiskUsed(dto.getDiskUsed());
        entity.setDiskUsage(dto.getDiskUsage());
        entity.setProcCpu(dto.getProcCpu());
        entity.setProcRss(dto.getProcRss());
        entity.setHeapUsed(dto.getHeapUsed());
        entity.setHeapMax(dto.getHeapMax());
        entity.setHeapCommitted(dto.getHeapCommitted());
        entity.setNonHeapUsed(dto.getNonHeapUsed());
        entity.setMetaspaceUsed(dto.getMetaspaceUsed());
        entity.setMetaspaceMax(dto.getMetaspaceMax());
        entity.setGcCount(dto.getGcCount());
        entity.setGcTime(dto.getGcTime());
        entity.setOldGcCount(dto.getOldGcCount());
        entity.setOldGcTime(dto.getOldGcTime());
        entity.setThreadCount(dto.getThreadCount());
        entity.setThreadPeak(dto.getThreadPeak());
        entity.setClassLoaded(dto.getClassLoaded());
        entity.setJvmUptime(dto.getJvmUptime());
        entity.setDetail(dto.getDetail() == null ? null : JsonUtils.serialize(dto.getDetail()));
        addMonitorSample(entity);
    }

    /**
     * 把按时间升序的原始采样行按时间桶聚合，保证曲线点数不超过上限
     * 百分比与字节取桶内均值，累计值（GC次数/耗时）取桶内最后一条
     *
     * @param rows  按时间升序的原始采样行
     * @param start 查询开始时间
     * @param end   查询结束时间
     * @return 聚合后的曲线点（不超过 {@link #MAX_MONITOR_SERIES_POINTS} 个）
     */
    private List<MonitorSeriesPointDTO> bucketMonitorSeries(List<MonitorSeriesPointDTO> rows, LocalDateTime start,
                                                            LocalDateTime end) {
        long minutes = Math.max(1L, Duration.between(start, end).toMinutes());
        long bucketMinutes = Math.max(1L, (long) Math.ceil(minutes / (double) MAX_MONITOR_SERIES_POINTS));
        List<MonitorSeriesPointDTO> points = new ArrayList<>();
        int index = 0;
        while (index < rows.size()) {
            MonitorSeriesPointDTO head = rows.get(index);
            long bucketIndex = minutesFrom(start, head.getTime()) / bucketMinutes;
            Avg cpu = new Avg(2);
            Avg mem = new Avg(2);
            Avg disk = new Avg(2);
            Avg heap = new Avg(0);
            Avg nonHeap = new Avg(0);
            Avg metaspace = new Avg(0);
            MonitorSeriesPointDTO tail = head;
            int next = index;
            while (next < rows.size()) {
                MonitorSeriesPointDTO row = rows.get(next);
                if (minutesFrom(start, row.getTime()) / bucketMinutes != bucketIndex) {
                    break;
                }
                cpu.add(row.getCpuUsage());
                mem.add(row.getMemUsage());
                disk.add(row.getDiskUsage());
                heap.add(row.getHeapUsed());
                nonHeap.add(row.getNonHeapUsed());
                metaspace.add(row.getMetaspaceUsed());
                tail = row;
                next++;
            }
            MonitorSeriesPointDTO point = new MonitorSeriesPointDTO();
            point.setTime(head.getTime());
            point.setTimeMillis(head.getTime() == null ? null
                    : head.getTime().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
            point.setCpuUsage(cpu.value());
            point.setMemUsage(mem.value());
            point.setDiskUsage(disk.value());
            point.setHeapUsed(heap.value());
            point.setNonHeapUsed(nonHeap.value());
            point.setMetaspaceUsed(metaspace.value());
            point.setGcCount(tail.getGcCount());
            point.setGcTime(tail.getGcTime());
            point.setOldGcCount(tail.getOldGcCount());
            point.setOldGcTime(tail.getOldGcTime());
            points.add(point);
            index = next;
        }
        return points;
    }

    private long minutesFrom(LocalDateTime start, LocalDateTime time) {
        return time == null ? 0L : Math.max(0L, Duration.between(start, time).toMinutes());
    }

    /**
     * 桶内均值累加器（值为null的行不参与计数）
     */
    private static final class Avg {
        private final int scale;
        private BigDecimal sum = BigDecimal.ZERO;
        private int count;

        private Avg(int scale) {
            this.scale = scale;
        }

        private void add(BigDecimal value) {
            if (value != null) {
                sum = sum.add(value);
                count++;
            }
        }

        private BigDecimal value() {
            return count == 0 ? null : sum.divide(BigDecimal.valueOf(count), scale, java.math.RoundingMode.HALF_UP);
        }
    }

    /**
     * 根据请求头判断请求类型
     *
     * @param headerMap 请求头
     * @return 请求类型
     */
    protected RequestBodyType getRequestBodyType(Map<String, List<String>> headerMap) {
        AssertUtils.notNull(headerMap, "headerMap不能为null");
        if (headerMap.containsKey(HttpHeader.HTTP_HEADER_CONTENT_TYPE)) {
            List<String> contentTypeList = headerMap.get(HttpHeader.HTTP_HEADER_CONTENT_TYPE);
            if (contentTypeList != null && !contentTypeList.isEmpty()) {
                for (String contentType : contentTypeList) {
                    if (contentType.contains(HttpHeader.HTTP_HEADER_CONTENT_TYPE_JSON)) {
                        return RequestBodyType.JSON;
                    } else if (contentType.contains("form-data")) {
                        return RequestBodyType.FORM;
                    } else if (contentType.contains("xml")) {
                        return RequestBodyType.XML;
                    }
                }
            }
        }
        //未知的则当成JSON的处理
        return RequestBodyType.JSON;
    }

    protected enum RequestBodyType {
        JSON, FORM, XML
    }

    /**
     * 一条待广播的实时日志（已编码完成，避免每个订阅者重复编码）
     *
     * @param data  Base64 编码后的日志正文（前端按同一规则解码）
     * @param level 日志级别（作为 SSE 事件名）
     */
    private record RtLog(String data, String level) {
    }
}

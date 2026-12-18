package com.openloom.core.service.impl.bizQuery;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.constant.JobName;
import com.openloom.core.domain.bizQuery.BizQueryMetricKey;
import com.openloom.core.domain.bizQuery.BizQueryMonitorItemDTO;
import com.openloom.core.domain.bizQuery.BizQueryMonitorQuery;
import com.openloom.core.domain.bizQuery.BizQueryMonitorSummaryDTO;
import com.openloom.core.domain.bizQuery.CostHistogram;
import com.openloom.core.domain.bizQuery.SysBizQueryMetricEntity;
import com.openloom.core.domain.bizQuery.SysBizQueryRunLogEntity;
import com.openloom.core.domain.bizQuery.proxy.SysBizQueryRunLogEntityProxy;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizQuery.IBizQueryRunLogService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.impl.bizDesign.BizModelMetaService;
import com.easy.query.core.proxy.ProxyEntity;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Destroy;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.scheduling.ScheduledAnno;
import org.noear.solon.scheduling.scheduled.manager.IJobManager;
import org.noear.solon.validation.annotation.Valid;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 查询监控服务实现：调用计数落聚合表（5 分钟桶，进程内累加 + 定时刷盘），明细日志只记失败/慢查询/脚本与钩子调用。
 * <p>计数与日志写入失败一律吞掉告警：监控是旁路，不能因为统计异常把业务读请求打挂。</p>
 * <p>刷盘在每个节点都执行（各刷自己的内存增量，DB 侧原子累加不互相覆盖）；过期清理只在主节点执行。</p>
 */
@Component
@Valid
@XSlf4j
public class BizQueryRunLogService extends BaseService<SysBizQueryRunLogEntity, SysBizQueryRunLogEntityProxy>
        implements IBizQueryRunLogService {
    /**
     * 监控统计窗口最大跨度（天）
     */
    private static final int MONITOR_MAX_SPAN_DAYS = 31;
    /**
     * 监控统计单次加载聚合行数上限（防止无界窗口打爆内存）
     */
    private static final int MONITOR_MAX_ROWS = 50_000;
    /**
     * 模型下拉取样行数上限（按聚合表倒序取近期模型）
     */
    private static final int MONITOR_MODEL_OPTION_ROWS = 2_000;
    /**
     * 错误摘要最大长度（与运行日志列长度一致）
     */
    private static final int ERROR_MAX_LENGTH = 1000;
    /**
     * 默认统计窗口（小时）
     */
    private static final int DEFAULT_WINDOW_HOURS = 24;
    /**
     * 聚合计数刷盘 cron：每 10 秒
     */
    private static final String METRIC_FLUSH_CRON = "0/10 * * * * ?";
    /**
     * 聚合计数保留天数
     */
    private static final int METRIC_RETENTION_DAYS = 31;
    /**
     * 单桶刷盘最大重试次数（并发插入撞唯一键 / 行被清理）
     */
    private static final int METRIC_PERSIST_ATTEMPTS = 3;
    /**
     * 无登录上下文（引擎内部调用）计入的租户ID
     */
    private static final long PLATFORM_COMP_ID = 0L;
    /**
     * 运行日志待写队列上限（约等于高峰期数秒的写入量，满了丢弃避免拖慢业务线程）
     */
    private static final int RUN_LOG_QUEUE_CAPACITY = 5_000;
    /**
     * 单批运行日志落库行数上限（与刷盘周期配合，摊薄单条 INSERT 的往返）
     */
    private static final int RUN_LOG_BATCH_ROWS = 500;
    /**
     * 运行日志累计丢弃多少条告警一次（按条数步长，避免队列满时刷屏）
     */
    private static final long RUN_LOG_DROP_WARN_STEP = 1_000L;
    /**
     * 关闭时排空队列的时间上限（毫秒）
     */
    private static final long RUN_LOG_SHUTDOWN_DRAIN_MS = 3_000L;

    /**
     * 超时判定关键字（错误摘要）
     */
    private static final List<String> TIMEOUT_HINTS = List.of("超时", "timeout", "Timeout", "timed out");
    /**
     * 内存分页触顶判定关键字（错误摘要；覆盖导出与脚本/库内内存分页两种文案口径）
     */
    private static final List<String> OVERFLOW_HINTS = List.of("610", "超过上限", "缩小范围", "内存分页上限", "缩小查询范围");

    @Inject
    private BizModelMetaService metaService;
    @Inject
    private IJobManager jobManager;
    @Inject
    protected IConfigService configService;

    /**
     * 进程内待刷盘增量（键与聚合表唯一键一致）
     */
    private final ConcurrentHashMap<BizQueryMetricKey, MetricAccumulator> metricBuffer = new ConcurrentHashMap<>();

    /**
     * 进程内待落库的运行日志：业务线程只入队，刷盘任务按批合并插入
     */
    private final BlockingQueue<SysBizQueryRunLogEntity> runLogQueue = new ArrayBlockingQueue<>(RUN_LOG_QUEUE_CAPACITY);

    /**
     * 运行日志被丢弃条数（队列满丢弃 + 整批落库失败丢弃）
     */
    private final AtomicLong droppedRunLogs = new AtomicLong();

    /**
     * 注册刷盘任务：每节点注册，清理由每日集中清理统一执行；同一轮回调顺带刷运行日志批次
     */
    @Init
    public void init() {
        if (!jobManager.jobExists(JobName.BIZ_QUERY_METRIC_FLUSH)) {
            var scheduled = new ScheduledAnno()
                    .name(JobName.BIZ_QUERY_METRIC_FLUSH)
                    .cron(METRIC_FLUSH_CRON)
                    .enable(true)
                    .zone("Asia/Shanghai");
            jobManager.jobAdd(JobName.BIZ_QUERY_METRIC_FLUSH, scheduled, _ -> {
                flushMetrics();
                flushRunLogs();
            });
        }
    }

    @Override
    public void count(Long modelId, String scene, Long scriptId, Integer scriptVersion, long costMs,
                      boolean success, String error) {
        try {
            var key = new BizQueryMetricKey(currentCompId(), IdUtils.getWorkerId(), modelId, scene, scriptId,
                    scriptVersion, BizQueryMetricKey.bucketOf(LocalDateTime.now()));
            var cost = Math.max(0L, costMs);
            metricBuffer.computeIfAbsent(key, _ -> new MetricAccumulator()).accumulate(cost, success,
                    !success && isTimeout(error), !success && isOverflow(error),
                    cost >= slowThresholdMs());
        } catch (Throwable e) {
            log.warn("查询监控计数累加失败（不影响业务）：{}", e.getMessage());
        }
    }

    /**
     * 慢查询阈值：优先 sys_config（缓存），无库值时回落 app.yml；未配置/非法/小于 1 取默认值
     *
     * @return 阈值（毫秒）
     */
    @Override
    public long slowThresholdMs() {
        var ms = configService.getLong(ConfigKey.QUERY_SLOW_MS);
        return ms != null && ms > 0 ? ms : DEFAULT_SLOW_MS;
    }

    @Override
    public void record(Long modelId, String scene, Long planId, Long scriptId, Integer scriptVersion, long costMs,
                       int rowCount, String totalMode, boolean success, String error) {
        try {
            var entity = new SysBizQueryRunLogEntity();
            entity.setId(IdUtils.getId());
            //租户在采集现场落到实体上：落库发生在刷盘线程，不能依赖线程上下文自动填充
            entity.setCompId(currentCompId());
            entity.setModelId(modelId);
            entity.setScene(scene);
            entity.setPlanId(planId);
            entity.setScriptId(scriptId);
            entity.setScriptVersion(scriptVersion);
            entity.setCostMs((int) Math.clamp(costMs, 0L, Integer.MAX_VALUE));
            entity.setRowCount(rowCount);
            entity.setTotalMode(totalMode);
            entity.setSuccess(success);
            entity.setError(success ? null : truncate(error));
            //业务线程只入队，不等待数据库：队列满即丢弃并计数告警，绝不影响业务
            if (!runLogQueue.offer(entity)) {
                long total = droppedRunLogs.incrementAndGet();
                if (total % RUN_LOG_DROP_WARN_STEP == 0) {
                    log.warn("查询运行日志待写队列已满，累计丢弃[{}]条（队列容量{}）", total, RUN_LOG_QUEUE_CAPACITY);
                }
            }
        } catch (Throwable e) {
            log.warn("查询运行日志写入失败（不影响业务）：{}", e.getMessage());
        }
    }

    @Override
    public BizQueryMonitorSummaryDTO summary(BizQueryMonitorQuery query) {
        AssertUtils.notNull(query, "监控查询参数不能为空");
        var end = query.getEndTime() == null ? LocalDateTime.now() : query.getEndTime();
        var start = query.getStartTime() == null ? end.minusHours(DEFAULT_WINDOW_HOURS) : query.getStartTime();
        AssertUtils.isFalse(start.isAfter(end), "开始时间不能晚于结束时间");
        AssertUtils.isTrue(Duration.between(start, end).toDays() <= MONITOR_MAX_SPAN_DAYS,
                "监控时间跨度不能超过" + MONITOR_MAX_SPAN_DAYS + "天");

        var compId = currentCompId();
        //桶区间与窗口有交集即计入：桶起点晚于 start-5分钟（前一桶覆盖 [start-5,start) 时已被排除）
        var rows = db.queryable(SysBizQueryMetricEntity.class)
                .where(m -> {
                    m.compId().eq(compId);
                    m.bucketStart().gt(start.minusMinutes(BizQueryMetricKey.BUCKET_MINUTES));
                    m.bucketStart().le(end);
                    if (query.getModelId() != null) {
                        m.modelId().eq(query.getModelId());
                    }
                    if (StringUtils.isNotEmpty(query.getScene())) {
                        m.scene().eq(query.getScene());
                    }
                })
                .limit(0, MONITOR_MAX_ROWS)
                .toList();

        var byKey = new LinkedHashMap<MetricGroupKey, MetricAccumulator>();
        for (var row : rows) {
            var key = new MetricGroupKey(row.getModelId(), row.getScene(), row.getScriptId(), row.getScriptVersion());
            byKey.computeIfAbsent(key, _ -> new MetricAccumulator()).absorb(row);
        }

        var items = new ArrayList<BizQueryMonitorItemDTO>(byKey.size());
        for (var entry : byKey.entrySet()) {
            var key = entry.getKey();
            var stats = entry.getValue().snapshot();
            var item = new BizQueryMonitorItemDTO();
            item.setModelId(key.modelId());
            item.setScene(key.scene());
            item.setScriptId(key.scriptId());
            item.setScriptVersion(key.scriptVersion());
            item.setCalls(stats.calls());
            item.setFailures(stats.failures());
            item.setTimeouts(stats.timeouts());
            item.setSlowCalls(stats.slowCalls());
            item.setOverflowCalls(stats.overflowCalls());
            item.setAvgMs(stats.calls() == 0 ? 0L : stats.sumMs() / stats.calls());
            item.setP95Ms(stats.histogram().p95(stats.maxMs()));
            item.setMaxMs(stats.maxMs());
            item.setErrorRate(rate(stats.failures(), stats.calls()));
            item.setTimeoutRate(rate(stats.timeouts(), stats.calls()));
            items.add(item);
        }
        items.sort((left, right) -> {
            int byCalls = Long.compare(right.getCalls(), left.getCalls());
            if (byCalls != 0) {
                return byCalls;
            }
            return Long.compare(left.getModelId() == null ? 0L : left.getModelId(),
                    right.getModelId() == null ? 0L : right.getModelId());
        });

        var result = new BizQueryMonitorSummaryDTO();
        result.setItems(items);
        result.setEarliestTime(earliestBucketStart(compId, query));
        result.setLatestTime(latestBucketStart(compId, query));
        return result;
    }

    @Override
    public List<Map<String, Object>> modelOptions() {
        var modelIds = new LinkedHashSet<Long>();
        var rows = db.queryable(SysBizQueryMetricEntity.class)
                .where(m -> m.compId().eq(currentCompId()))
                .orderBy(m -> m.bucketStart().desc())
                .limit(0, MONITOR_MODEL_OPTION_ROWS)
                .toList();
        for (var row : rows) {
            if (row.getModelId() != null) {
                modelIds.add(row.getModelId());
            }
        }
        var options = new ArrayList<Map<String, Object>>(modelIds.size());
        for (var modelId : modelIds.stream().sorted().toList()) {
            var meta = metaService.getMeta(modelId);
            if (meta == null) {
                continue;
            }
            var option = new LinkedHashMap<String, Object>(3);
            option.put("modelId", modelId);
            option.put("modelCode", meta.getModel().getCode());
            option.put("modelName", meta.getModel().getName());
            options.add(option);
        }
        return options;
    }

    /**
     * 刷盘：把进程内增量写入聚合表（数值列原子累加；直方图与最大值读后合并写回，
     * 但每节点只写自己 nodeId 的行，同一行不存在并发写者）
     * <p>单个桶刷盘失败只回填该桶增量并告警，不影响其它桶与业务。</p>
     */
    public void flushMetrics() {
        if (metricBuffer.isEmpty()) {
            return;
        }
        for (var entry : metricBuffer.entrySet()) {
            var accumulator = entry.getValue();
            if (accumulator.isEmpty()) {
                continue;
            }
            var snapshot = accumulator.drain();
            try {
                persist(entry.getKey(), snapshot);
            } catch (Throwable e) {
                accumulator.restore(snapshot);
                log.warn("查询监控计数刷盘失败（增量已保留，下轮重试）：{}", e.getMessage());
            }
        }
        metricBuffer.entrySet().removeIf(entry -> entry.getValue().isEmpty());
    }

    /**
     * 运行日志批量刷盘：从队列取一批（最多 {@link #RUN_LOG_BATCH_ROWS} 行）一次批量插入。
     * <p>整批失败只告警并丢弃该批，不回填队列，避免坏数据把队列堵死、堆积无限重试。</p>
     */
    private void flushRunLogs() {
        if (db == null || runLogQueue.isEmpty()) {
            //数据源尚未就绪：不取走队列，留给下一轮
            return;
        }
        var batch = new ArrayList<SysBizQueryRunLogEntity>(RUN_LOG_BATCH_ROWS);
        runLogQueue.drainTo(batch, RUN_LOG_BATCH_ROWS);
        if (batch.isEmpty()) {
            return;
        }
        try {
            insertBatchRows(batch);
        } catch (Throwable e) {
            long total = droppedRunLogs.addAndGet(batch.size());
            log.warn("查询运行日志批量落库失败，本批[{}]条已丢弃（累计丢弃[{}]条）：{}", batch.size(), total, e.getMessage());
        }
    }

    /**
     * 批量插入运行日志：easy-query 的 insertable 要求实体满足 {@link ProxyEntityAvailable}，
     * 这里显式声明泛型约束，与 ConfigSyncTargetService#applyBatchedRows 的写法保持一致。
     *
     * @param rows 待插入实体
     * @param <E>  实体类型
     * @param <P>  实体代理类型
     */
    private <E extends ProxyEntityAvailable<E, P>, P extends ProxyEntity<P, E>> void insertBatchRows(List<E> rows) {
        db.insertable(rows).batch().executeRows();
    }

    /**
     * 停机尽力排空一次运行日志队列（有时间上限），未排空的条数告警后放弃
     */
    @Destroy
    public void destroy() {
        long deadline = System.currentTimeMillis() + RUN_LOG_SHUTDOWN_DRAIN_MS;
        while (db != null && !runLogQueue.isEmpty() && System.currentTimeMillis() < deadline) {
            flushRunLogs();
        }
        int remain = runLogQueue.size();
        if (remain > 0) {
            long total = droppedRunLogs.addAndGet(remain);
            runLogQueue.clear();
            log.warn("查询运行日志队列停机未排空，已丢弃[{}]条（累计丢弃[{}]条）", remain, total);
        }
    }

    /**
     * 清理保留期外的聚合桶（由每日集中清理在主节点调用）
     */
    public void cleanExpiredMetrics() {
        var cutoff = LocalDateTime.now().minusDays(METRIC_RETENTION_DAYS);
        try {
            long deleted = db.deletable(SysBizQueryMetricEntity.class)
                    .where(m -> m.bucketStart().lt(cutoff))
                    .executeRows();
            if (deleted > 0) {
                log.info("清理 {} 天前的业务查询监控计数：{} 行", METRIC_RETENTION_DAYS, deleted);
            }
        } catch (Throwable e) {
            log.warn("业务查询监控计数清理失败：{}", e.getMessage());
        }
    }

    /**
     * 写入单个桶：先增量更新，行不存在则插入，插入撞唯一键退回增量更新
     * <p>行的 key 含本节点 nodeId：直方图与最大耗时是读后合并写，分行后不会被其他节点覆盖。</p>
     *
     * @param key      聚合键
     * @param snapshot 本次刷盘增量
     */
    private void persist(BizQueryMetricKey key, MetricSnapshot snapshot) {
        for (int attempt = 0; attempt < METRIC_PERSIST_ATTEMPTS; attempt++) {
            var row = findBucket(key);
            var histogram = row == null ? CostHistogram.empty() : CostHistogram.parse(row.getCostHistogram());
            histogram.merge(snapshot.histogram());
            long maxMs = Math.max(snapshot.maxMs(), row == null ? 0L : nz(row.getMaxMs()));
            if (row == null) {
                try {
                    db.insertable(toEntity(key, snapshot, histogram, maxMs)).executeRows();
                    return;
                } catch (Exception e) {
                    //并发刷盘可能已插入同一桶（唯一键冲突），下一轮改为增量更新
                    log.debug("查询监控计数插入冲突，改为增量更新：{}", e.getMessage());
                    continue;
                }
            }
            long affected = db.updatable(SysBizQueryMetricEntity.class)
                    .setColumns(m -> {
                        m.calls().increment(snapshot.calls());
                        m.failures().increment(snapshot.failures());
                        m.timeouts().increment(snapshot.timeouts());
                        m.slowCalls().increment(snapshot.slowCalls());
                        m.overflowCalls().increment(snapshot.overflowCalls());
                        m.sumMs().increment(snapshot.sumMs());
                        m.maxMs().set(maxMs);
                        m.costHistogram().set(histogram.serialize());
                        m.updateTime().set(LocalDateTime.now());
                    })
                    .where(m -> m.id().eq(row.getId()))
                    .executeRows();
            if (affected > 0) {
                return;
            }
        }
        throw new IllegalStateException("查询监控计数刷盘重试仍失败：" + key);
    }

    /**
     * 按键查桶行
     *
     * @param key 聚合键
     * @return 桶行；不存在返回 null
     */
    private SysBizQueryMetricEntity findBucket(BizQueryMetricKey key) {
        return db.queryable(SysBizQueryMetricEntity.class)
                .where(m -> {
                    m.compId().eq(key.compId());
                    m.nodeId().eq(key.nodeId());
                    if (key.modelId() == null) {
                        m.modelId().isNull();
                    } else {
                        m.modelId().eq(key.modelId());
                    }
                    m.bucketStart().eq(key.bucketStart());
                    if (key.scene() == null) {
                        m.scene().isNull();
                    } else {
                        m.scene().eq(key.scene());
                    }
                    if (key.scriptId() == null) {
                        m.scriptId().isNull();
                    } else {
                        m.scriptId().eq(key.scriptId());
                    }
                    if (key.scriptVersion() == null) {
                        m.scriptVersion().isNull();
                    } else {
                        m.scriptVersion().eq(key.scriptVersion());
                    }
                })
                .firstOrNull();
    }

    /**
     * 组装待插入的桶行
     *
     * @param key       聚合键
     * @param snapshot  增量
     * @param histogram 合并后的直方图
     * @param maxMs     合并后的最大耗时
     * @return 待插入实体
     */
    private static SysBizQueryMetricEntity toEntity(BizQueryMetricKey key, MetricSnapshot snapshot,
                                                    CostHistogram histogram, long maxMs) {
        var entity = new SysBizQueryMetricEntity();
        entity.setId(IdUtils.getId());
        entity.setCompId(key.compId());
        entity.setNodeId(key.nodeId());
        entity.setModelId(key.modelId());
        entity.setScene(key.scene());
        entity.setScriptId(key.scriptId());
        entity.setScriptVersion(key.scriptVersion());
        entity.setBucketStart(key.bucketStart());
        entity.setCalls(snapshot.calls());
        entity.setFailures(snapshot.failures());
        entity.setTimeouts(snapshot.timeouts());
        entity.setSlowCalls(snapshot.slowCalls());
        entity.setOverflowCalls(snapshot.overflowCalls());
        entity.setSumMs(snapshot.sumMs());
        entity.setMaxMs(maxMs);
        entity.setCostHistogram(histogram.serialize());
        entity.setUpdateTime(LocalDateTime.now());
        return entity;
    }

    /**
     * 当前租户现存最早桶起点（不受时间窗限制，受模型/场景筛选）
     *
     * @param compId 租户ID
     * @param query  统计条件
     * @return 最早桶起点；无数据返回 null
     */
    private LocalDateTime earliestBucketStart(Long compId, BizQueryMonitorQuery query) {
        var row = db.queryable(SysBizQueryMetricEntity.class)
                .where(m -> {
                    m.compId().eq(compId);
                    if (query.getModelId() != null) {
                        m.modelId().eq(query.getModelId());
                    }
                    if (StringUtils.isNotEmpty(query.getScene())) {
                        m.scene().eq(query.getScene());
                    }
                })
                .orderBy(m -> m.bucketStart().asc())
                .limit(0, 1)
                .firstOrNull();
        return row == null ? null : row.getBucketStart();
    }

    /**
     * 当前租户现存最晚桶起点（不受时间窗限制，受模型/场景筛选）
     *
     * @param compId 租户ID
     * @param query  统计条件
     * @return 最晚桶起点；无数据返回 null
     */
    private LocalDateTime latestBucketStart(Long compId, BizQueryMonitorQuery query) {
        var row = db.queryable(SysBizQueryMetricEntity.class)
                .where(m -> {
                    m.compId().eq(compId);
                    if (query.getModelId() != null) {
                        m.modelId().eq(query.getModelId());
                    }
                    if (StringUtils.isNotEmpty(query.getScene())) {
                        m.scene().eq(query.getScene());
                    }
                })
                .orderBy(m -> m.bucketStart().desc())
                .limit(0, 1)
                .firstOrNull();
        return row == null ? null : row.getBucketStart();
    }

    /**
     * 当前租户ID（无登录上下文归入平台租户 0，保证唯一键不含 null）
     *
     * @return 租户ID
     */
    private static long currentCompId() {
        var compId = AuthSupport.getCompId();
        return compId == null ? PLATFORM_COMP_ID : compId;
    }

    /**
     * null 归零
     *
     * @param value 原值
     * @return 非空数值
     */
    private static long nz(Long value) {
        return value == null ? 0L : value;
    }

    /**
     * 截断错误摘要（列长 1000）
     *
     * @param error 原始错误
     * @return 截断后的摘要
     */
    private static String truncate(String error) {
        if (error == null) {
            return null;
        }
        return error.length() > ERROR_MAX_LENGTH ? error.substring(0, ERROR_MAX_LENGTH) : error;
    }

    /**
     * 是否超时错误（按错误摘要关键字判定，聚合表只存数值必须在写入现场判定）
     *
     * @param error 错误摘要
     * @return true=超时
     */
    static boolean isTimeout(String error) {
        return containsAny(error, TIMEOUT_HINTS);
    }

    /**
     * 是否内存分页触顶错误（按错误摘要关键字判定）
     *
     * @param error 错误摘要
     * @return true=触顶
     */
    static boolean isOverflow(String error) {
        return containsAny(error, OVERFLOW_HINTS);
    }

    /**
     * 错误摘要是否命中任一关键字（null 视为未命中）
     *
     * @param error 错误摘要
     * @param hints 关键字
     * @return true=命中
     */
    private static boolean containsAny(String error, List<String> hints) {
        if (error == null || error.isEmpty()) {
            return false;
        }
        for (var hint : hints) {
            if (error.contains(hint)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 比值（保留 4 位小数）
     *
     * @param part  分子
     * @param total 分母
     * @return 比值；分母为 0 时返回 0
     */
    private static double rate(long part, long total) {
        if (total <= 0) {
            return 0d;
        }
        return Math.round(part * 10000d / total) / 10000d;
    }

    /**
     * 汇总分组键：模型 + 场景 + 脚本 + 版本（不含时间桶）
     *
     * @param modelId       数据模型ID
     * @param scene         读场景
     * @param scriptId      脚本ID
     * @param scriptVersion 脚本版本号
     */
    private record MetricGroupKey(Long modelId, String scene, Long scriptId, Integer scriptVersion) {
    }

    /**
     * 计数快照（跨线程传递用不可变副本）
     *
     * @param calls         调用次数
     * @param failures      失败次数
     * @param timeouts      超时次数
     * @param slowCalls     慢查询次数
     * @param overflowCalls 内存分页触顶次数
     * @param sumMs         耗时总和
     * @param maxMs         最大耗时
     * @param histogram     耗时直方图
     */
    record MetricSnapshot(long calls, long failures, long timeouts, long slowCalls, long overflowCalls,
                          long sumMs, long maxMs, CostHistogram histogram) {
    }

    /**
     * 计数累加器：业务线程累加、定时线程取走刷盘、失败回填
     */
    static final class MetricAccumulator {
        private long calls;
        private long failures;
        private long timeouts;
        private long slowCalls;
        private long overflowCalls;
        private long sumMs;
        private long maxMs;
        private final CostHistogram histogram = new CostHistogram();

        /**
         * 累加一次调用
         *
         * @param costMs   耗时（毫秒）
         * @param success  是否成功
         * @param timeout  是否超时
         * @param overflow 是否内存分页触顶
         * @param slow     是否慢查询
         */
        synchronized void accumulate(long costMs, boolean success, boolean timeout, boolean overflow, boolean slow) {
            calls++;
            if (!success) {
                failures++;
            }
            if (timeout) {
                timeouts++;
            }
            if (overflow) {
                overflowCalls++;
            }
            if (slow) {
                slowCalls++;
            }
            sumMs += costMs;
            maxMs = Math.max(maxMs, costMs);
            histogram.add(costMs);
        }

        /**
         * 并入一行已落库的桶（汇总用）
         *
         * @param row 聚合表行
         */
        synchronized void absorb(SysBizQueryMetricEntity row) {
            calls += nz(row.getCalls());
            failures += nz(row.getFailures());
            timeouts += nz(row.getTimeouts());
            slowCalls += nz(row.getSlowCalls());
            overflowCalls += nz(row.getOverflowCalls());
            sumMs += nz(row.getSumMs());
            maxMs = Math.max(maxMs, nz(row.getMaxMs()));
            histogram.merge(CostHistogram.parse(row.getCostHistogram()));
        }

        /**
         * 当前计数快照
         *
         * @return 不可变快照
         */
        synchronized MetricSnapshot snapshot() {
            return new MetricSnapshot(calls, failures, timeouts, slowCalls, overflowCalls, sumMs, maxMs,
                    histogram.copy());
        }

        /**
         * 取走当前增量并清零
         *
         * @return 取走的快照
         */
        synchronized MetricSnapshot drain() {
            var snapshot = snapshot();
            calls = 0L;
            failures = 0L;
            timeouts = 0L;
            slowCalls = 0L;
            overflowCalls = 0L;
            sumMs = 0L;
            maxMs = 0L;
            histogram.clear();
            return snapshot;
        }

        /**
         * 刷盘失败回填增量
         *
         * @param snapshot 未写成功的快照
         */
        synchronized void restore(MetricSnapshot snapshot) {
            calls += snapshot.calls();
            failures += snapshot.failures();
            timeouts += snapshot.timeouts();
            slowCalls += snapshot.slowCalls();
            overflowCalls += snapshot.overflowCalls();
            sumMs += snapshot.sumMs();
            maxMs = Math.max(maxMs, snapshot.maxMs());
            histogram.merge(snapshot.histogram());
        }

        /**
         * 是否无待刷盘增量
         *
         * @return true=无增量
         */
        synchronized boolean isEmpty() {
            return calls == 0L;
        }
    }
}

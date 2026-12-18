package com.openloom.core.service.impl.task;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.proxy.sql.Select;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.exception.InsertException;
import com.openloom.common.exception.UpdateException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.utils.ThreadUtils;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.LockKey;
import com.openloom.core.constant.JobName;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.kernel.common.VersionListDTO;
import com.openloom.core.domain.company.SysCompEntity;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.domain.task.SysTaskDTO;
import com.openloom.core.domain.task.SysTaskEntity;
import com.openloom.core.domain.task.SysTaskVersionDTO;
import com.openloom.core.domain.task.SysTaskVersionEntity;
import com.openloom.core.domain.task.TaskQuery;
import com.openloom.core.domain.task.proxy.SysTaskEntityProxy;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.domain.user.SimpleSysUserDTO;
import com.openloom.core.event.TaskEvent;
import com.openloom.dataflow.engine.DefinitionValidator;
import com.openloom.core.dataflow.engine.DfTableColumnsEnricher;
import com.openloom.dataflow.engine.FlowRunSpec;
import com.openloom.dataflow.engine.TriggerContext;
import com.openloom.dataflow.engine.node.NodeScene;
import com.openloom.dataflow.spi.DfOwnerTypeEnum;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import com.openloom.core.domain.dataflow.SysDataFlowRunResultDTO;
import com.openloom.core.service.dataflow.IDataFlowRunService;
import com.openloom.core.script.OpenloomScripts;
import com.openloom.core.script.ScriptIdentity;
import com.openloom.core.script.ScriptScene;
import com.openloom.core.service.*;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.constant.JobScheduleMode;
import com.openloom.core.constant.JobTriggerType;
import com.openloom.core.service.task.JobScheduleModes;
import com.openloom.core.utils.ContextUtils;
import com.openloom.core.utils.CronUtils;
import com.openloom.core.utils.TaskUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.liquor.eval.CodeSpec;
import org.noear.liquor.eval.ParamSpec;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.ContextEmpty;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.scheduling.ScheduledAnno;
import org.noear.solon.scheduling.annotation.Scheduled;
import org.noear.solon.scheduling.scheduled.JobHandler;
import org.noear.solon.scheduling.scheduled.JobHolder;
import org.noear.solon.scheduling.scheduled.JobInterceptor;
import org.noear.solon.scheduling.scheduled.impl.JobImpl;
import org.noear.solon.scheduling.scheduled.manager.IJobManager;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;
import org.slf4j.Logger;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.company.ICompanyService;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.service.seed.ISeedImportService;
import com.openloom.core.service.seed.SeedImportSupport;
import com.openloom.core.service.task.ITaskService;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.service.impl.auth.AuthSupport;

@Component
@Valid
@XSlf4j
public class TaskService extends BaseService<SysTaskEntity, SysTaskEntityProxy> implements ITaskService, TableSyncProvider, ISeedImportService {
    @Inject
    protected IJobManager jobManager;
    /**
     * 对账重入标记：周期对账串行执行
     */
    private final AtomicBoolean reconciling = new AtomicBoolean(false);
    @Inject
    protected JobInterceptor jobInterceptor;
    @Inject
    protected ICompanyService companyService;
    @Inject
    protected IUserService userService;
    @Inject
    protected IEventBusService eventBusService;
    @Inject
    protected ICacheService cacheService;
    /**
     * 数据处理流定义校验器（数据流任务保存校验）
     */
    @Inject
    protected DefinitionValidator streamValidator;
    /**
     * 数据处理流运行服务（数据流任务执行）
     */
    @Inject
    protected IDataFlowRunService dataFlowRunService;
    protected final Map<String, LocalDateTime> buildInTaskLastRunTime = new ConcurrentHashMap<>();
    /**
     * 本节点已注册调度的任务定义指纹：对账时与数据库最新定义比对，不一致则重建调度与执行体
     */
    private final Map<String, String> registeredFingerprints = new ConcurrentHashMap<>();
    protected final String businessName = "定时任务";
    protected final int CACHE_EXPIRE = 60 * 60 * 8;
    /**
     * 任务类型：脚本任务（缺省）
     */
    public static final String TASK_TYPE_SCRIPT = "SCRIPT";
    /**
     * 任务类型：数据处理流任务
     */
    public static final String TASK_TYPE_DATA_FLOW = "DATA_FLOW";
    /**
     * 任务未配置调度时区时的默认时区（与历史调度行为一致）
     */
    protected static final String DEFAULT_TASK_ZONE = "Asia/Shanghai";
    /**
     * 任务脚本历史保留的最大版本数
     */
    protected static final int MAX_TASK_VERSIONS = 20;

    /**
     * 启动同步的表清单（由 TableSchemaSyncInitializer 统一执行判存建表/补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysTaskEntity.class, SysTaskVersionEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    @Override
    public Set<Class<?>> seedEntityTypes() {
        return Set.of(SysTaskEntity.class);
    }

    @Override
    public int importSeed(Class<?> entityType, Collection<?> rows) {
        SeedImportSupport.checkEntityType(this, entityType);
        if (rows == null || rows.isEmpty()) {
            return 0;
        }
        var tasks = new ArrayList<SysTaskEntity>();
        for (var row : rows) {
            if (!(row instanceof SysTaskEntity task)) {
                continue;
            }
            var taskType = normalizeTaskType(task.getTaskType());
            task.setTaskType(taskType);
            var scriptlessTask = TASK_TYPE_DATA_FLOW.equals(taskType);
            if (task.getId() == null) {
                task.setId(IdUtils.getId());
            }
            if (task.getVersion() == null) {
                task.setVersion(scriptlessTask ? 0 : 1);
            }
            if (StringUtils.isEmpty(task.getCronExpression())) {
                task.setCronExpression("");
            }
            task.setNextRunTime(Boolean.TRUE.equals(task.getEnable()) && CronUtils.isValid(task.getCronExpression())
                    ? CronUtils.getExecutionTime(task.getCronExpression(), 1, resolveTaskZone(task.getZone()))
                    .getFirst().toLocalDateTime() : null);
            tasks.add(task);
        }
        if (tasks.isEmpty()) {
            return 0;
        }
        int inserted = (int) SeedImportSupport.insertBatch(db, tasks);
        for (var task : tasks) {
            if (!TASK_TYPE_DATA_FLOW.equals(normalizeTaskType(task.getTaskType()))) {
                insertTaskVersion(task.getId(), task.getVersion() == null ? 1 : task.getVersion(), task.getScript());
            }
        }
        afterTranCommit(() -> {
            for (var task : tasks) {
                cacheService.remove(CacheKey.TASK + ":" + task.getName());
                try {
                    eventBusService.publishAsync(new TaskEvent(BusinessType.ADD, task.toDTO()));
                } catch (Throwable e) {
                    log.warn("种子新增任务[{}]发布任务变更事件失败（不影响启动）", task.getName(), e);
                }
            }
        });
        return inserted;
    }

    /**
     * 初始化定时任务（异步与其他 @Init 重叠，仍先于 Quartz 启动完成注册，避免漏执行）
     */
    @Init(async = true)
    public void init() {
        var start = System.currentTimeMillis();
        eventBusService.subscribe(TaskEvent.class, message -> {
            //仅处理非当前节点的task变更消息
            if (message.nodeId() != IdUtils.getWorkerId()) {
                var task = message.data().task();
                log.info("任务[{}]已更新，准备处理", task.getName());
                switch (message.data().type()) {
                    case ADD:
                        if (task.getEnable() && !jobManager.jobExists(task.getName())) {
                            addTask(task);
                        }
                        break;
                    case UPDATE:
                        removeTaskJob(task.getName());
                        if (task.getEnable()) {
                            addTask(task);
                        }
                        break;
                    case DELETE:
                        removeTaskJob(task.getName());
                        break;
                    case OTHER:
                        //非全集群单次的语义被人工触发时广播，各节点按自己的执行范围认领（ALL_NODES 各一次，LEADER_ONLY 由主节点一次）
                        if (message.data().runOnce() && resolveScheduleMode(task) != JobScheduleMode.CLUSTER_SINGLE) {
                            AuthSupport.setUserInfo(message.userInfo());
                            AuthSupport.setTokenInfo(message.tokenInfo(), null);
                            AuthSupport.setCompId(message.compId());
                            runTaskAsync(task.getName(), JobTriggerType.MANUAL);
                            AuthSupport.clear();
                        }
                        break;
                    default:
                        break;
                }
            }
        });
        var dbTaskList = query(task -> task.enable().eq(true))
                .configure(c -> c.setPrintSQL(false))
                .select(SysTaskDTO.class).toList();
        //按启用任务精确清理缓存，避免通配符 KEYS 扫描阻塞 Redis（未启用/已删除任务不会被注册执行，其残留缓存无读取路径）
        cacheService.removeKeys(dbTaskList.stream().map(task -> CacheKey.TASK + ":" + task.getName()).toList());
        for (var task : dbTaskList) {
            //cron非必填：未填写或格式不正确的历史任务跳过调度注册，不阻断启动
            if (!CronUtils.isValid(task.getCronExpression())) {
                log.warn("任务[{}]的cron表达式为空或格式不正确，跳过调度注册", task.getName());
                continue;
            }
            AssertUtils.isTrue(!jobManager.jobExists(task.getName()), "任务名[" + task.getName() + "]已存在");
            //所有节点统一注册全部调度，是否执行由协调层按调度语义认领
            addTask(task);
        }
        log.info("定时任务调度注册完成，耗时 {} ms", System.currentTimeMillis() - start);
        ensureReconcileJob();
    }

    /**
     * 注册定时任务期望态对账任务：各节点本地维护自己的调度，按 ALL_NODES 每节点各自执行
     */
    private void ensureReconcileJob() {
        if (jobManager.jobExists(JobName.TASK_RECONCILE)) {
            return;
        }
        var intervalSeconds = Solon.cfg().getLong(ConfigKey.CLUSTER_TASK_RECONCILE_SECONDS, 60L);
        var intervalMinutes = Math.max(1L, intervalSeconds / 60L);
        var scheduled = new ScheduledAnno()
                .name(JobName.TASK_RECONCILE)
                .cron("0 0/" + intervalMinutes + " * * * ? *")
                .zone(DEFAULT_TASK_ZONE)
                .enable(true);
        jobManager.jobAdd(JobName.TASK_RECONCILE, scheduled, _ -> reconcileTasks());
        log.info("定时任务期望态对账已注册：每[{}]分钟执行", intervalMinutes);
    }

    /**
     * 定时任务期望态对账：以数据库中启用任务为期望，修正本节点 jobManager 中不一致的用户任务调度，
     * 兜底任务事件广播丢失、节点离线期间错过变更等导致的本地调度漂移（内置任务不参与对账）
     */
    protected void reconcileTasks() {
        if (!reconciling.compareAndSet(false, true)) {
            return;
        }
        try {
            var dbTasks = query(task -> task.enable().eq(true))
                    .configure(c -> c.setPrintSQL(false))
                    .select(SysTaskDTO.class).toList();
            var expected = new LinkedHashMap<String, SysTaskDTO>();
            for (var task : dbTasks) {
                if (JobScheduleModes.isBuiltin(task.getName())) {
                    continue;
                }
                if (!CronUtils.isValid(task.getCronExpression())) {
                    log.warn("任务[{}]的cron表达式为空或格式不正确，对账跳过", task.getName());
                    continue;
                }
                expected.put(task.getName(), task);
            }
            var actual = new LinkedHashMap<String, JobHolder>();
            for (var entry : jobManager.jobGetAll().entrySet()) {
                if (!JobScheduleModes.isBuiltin(entry.getKey())) {
                    actual.put(entry.getKey(), entry.getValue());
                }
            }
            for (var entry : expected.entrySet()) {
                var task = entry.getValue();
                var holder = actual.get(task.getName());
                if (holder == null) {
                    registerReconcileTask(task);
                    continue;
                }
                var scheduled = holder.getScheduled();
                var zone = resolveTaskZone(task.getZone());
                var registeredFp = registeredFingerprints.get(task.getName());
                if (scheduleNeedsResync(scheduled, task.getCronExpression(), zone)
                        || !Objects.equals(registeredFp, taskFingerprint(task))) {
                    removeTaskJob(task.getName());
                    registerReconcileTask(task);
                }
            }
            for (var name : actual.keySet()) {
                if (!expected.containsKey(name)) {
                    removeTaskJob(name);
                    log.info("定时任务[{}]对账移除：数据库中已禁用或不存在", name);
                }
            }
        } catch (Throwable e) {
            log.error("定时任务期望态对账异常", e);
        } finally {
            reconciling.set(false);
        }
    }

    /**
     * 本地调度与期望态是否不一致：缺失调度、cron 不同、或时区不同均需重建调度
     */
    static boolean scheduleNeedsResync(Scheduled scheduled, String cron, String zone) {
        return scheduled == null
                || !Objects.equals(scheduled.cron(), cron)
                || !Objects.equals(scheduled.zone(), zone);
    }

    /**
     * 任务定义指纹：覆盖脚本/版本、任务类型、cron/时区/调度语义与执行所需全部配置，
     * 任一项变化都会触发本地执行体重建
     *
     * @param task 任务信息
     * @return 指纹文本
     */
    static String taskFingerprint(SysTaskDTO task) {
        if (task == null) {
            return "";
        }
        var sb = new StringBuilder();
        appendFingerprint(sb, task.getTaskType());
        appendFingerprint(sb, task.getScript());
        appendFingerprint(sb, task.getVersion());
        appendFingerprint(sb, task.getCronExpression());
        appendFingerprint(sb, task.getZone());
        appendFingerprint(sb, task.getScheduleMode());
        appendFingerprint(sb, task.getEnable());
        appendFingerprint(sb, task.getTimeout());
        appendFingerprint(sb, task.getRunOnce());
        appendFingerprint(sb, task.getConcurrent());
        appendFingerprint(sb, task.getCompId());
        appendFingerprint(sb, task.getUserId());
        appendFingerprint(sb, task.getFlowDefinition());
        return sb.toString();
    }

    private static void appendFingerprint(StringBuilder sb, Object value) {
        if (value != null) {
            sb.append(value);
        }
        sb.append('\u0002');
    }

    /**
     * 移除本节点调度与本节点指纹记录
     *
     * @param name 任务名
     */
    private void removeTaskJob(String name) {
        registeredFingerprints.remove(name);
        jobManager.jobRemove(name);
    }

    /**
     * 对账注册单个任务：单条异常隔离，避免一条坏数据影响其他任务
     */
    private void registerReconcileTask(SysTaskDTO task) {
        try {
            addTask(task);
            log.info("定时任务[{}]对账补注册调度", task.getName());
        } catch (Throwable e) {
            log.error("定时任务[{}]对账注册失败", task.getName(), e);
        }
    }

    /**
     * 解析任务行的调度语义（空值按默认）
     */
    protected JobScheduleMode resolveScheduleMode(SysTaskDTO task) {
        return JobScheduleModes.parse(task.getScheduleMode());
    }

    /**
     * 规范化调度语义：空值取默认，非法值拒绝
     */
    protected String normalizeScheduleMode(String scheduleMode) {
        if (StringUtils.isEmpty(scheduleMode)) {
            return JobScheduleMode.CLUSTER_SINGLE.name();
        }
        try {
            return JobScheduleMode.valueOf(scheduleMode).name();
        } catch (IllegalArgumentException e) {
            throw new ArgumentException("调度语义[" + scheduleMode + "]不正确");
        }
    }

    /**
     * 分页获取定时任务列表
     *
     * @param query 查询参数
     * @return 定时任务列表
     */
    @Override
    public EasyPageResult<SysTaskDTO> getPageList(@NotNull(message = "请求参数不能为null") @Validated TaskQuery query) {
        return query()
                .leftJoin(SysUserEntity.class, (task, user) -> task.userId().eq(user.id()))
                .leftJoin(SysCompEntity.class, (task, _, comp) -> task.compId().eq(comp.id()))
                .whereObject(query)
                .where((task, user, comp) -> {
                    if (StringUtils.isNotEmpty(query.getUser())) {
                        task.userId().isNotNull();
                        user.or(() -> {
                            user.account().like(query.getUser());
                            user.name().like(query.getUser());
                        });
                    }
                    if (StringUtils.isNotEmpty(query.getCompany())) {
                        task.compId().isNotNull();
                        comp.name().like(query.getCompany());
                    }
                })
                .orderByObject(query.getSortParam() != null, query.getSortParam())
                .select((task, user, comp) -> Select.of(SysTaskDTO.class, task.FETCHER.allFields(),
                        task.expression().caseWhen(() -> task.userId().isNotNull())
                                .then(user.expression().stringFormat("{0}({1})", user.account(), user.name()))
                                .elseEnd(null).as(SysTaskDTO.Fields.user),
                        comp.name().as(SysTaskDTO.Fields.company)))
                .toPageResult(query.getPageNum(), query.getPageSize());
    }

    /**
     * 获取内置定时任务列表
     *
     * @return 定时任务列表
     */
    @Override
    public List<SysTaskDTO> getBuildInTasks() {
        var allTasks = jobManager.jobGetAll();
        var allTaskNameInDB = query().select(task -> task.name()).toList();
        List<SysTaskDTO> result = new ArrayList<>();
        allTasks.forEach((name, jobHolder) -> {
            if (!allTaskNameInDB.contains(name)) {
                var task = new SysTaskDTO();
                task.setName(jobHolder.getName());
                task.setConcurrent(true);
                task.setCronExpression(jobHolder.getScheduled().cron());
                task.setEnable(jobHolder.getScheduled().enable());
                task.setLastRunTime(getBuiltInTaskLastRunTime(task.getName()));
                task.setNextRunTime(builtinNextRunTime(task));
                result.add(task);
            }
        });
        return result;
    }

    /**
     * 新增cron定时任务
     *
     * @param task 任务信息
     */
    @Override
    @Lock(value = LockKey.TIMED_TASK_EDIT, name = businessName)
    @Transaction
    public void addOrUpdate(@NotNull(message = "任务信息不能为null") @Validated SysTaskDTO task) {
        AssertUtils.notEmpty(task.getName(), "任务名不能为空");
        AssertUtils.notNull(task.getEnable(), "任务是否启用不能为null");
        //内置任务名保留：同名自定义任务会覆盖内置执行入口，并改走任务行调度语义（缺省全集群一次），导致每节点动作退化为单节点
        if (JobScheduleModes.isBuiltin(task.getName()) && !isSameTaskName(task.getId(), task.getName())) {
            throw new BusinessException("任务名[" + task.getName() + "]为内置任务保留名，请更换任务名");
        }
        var taskType = normalizeTaskType(task.getTaskType());
        task.setTaskType(taskType);
        var dataFlowTask = TASK_TYPE_DATA_FLOW.equals(taskType);
        if (dataFlowTask) {
            //数据流任务内嵌流程定义：保存即固化列结构快照并生效，按 TASK 场景校验（含「接口输出」节点即报错）
            AssertUtils.notEmpty(task.getFlowDefinition(), "数据流任务必须配置流程定义");
            var enriched = DfTableColumnsEnricher.enrich(task.getFlowDefinition());
            if (!enriched.failures().isEmpty()) {
                log.warn("数据流任务列结构固化部分失败，已保留旧快照：{}", enriched.failures());
            }
            task.setFlowDefinition(enriched.flowJson());
            streamValidator.validate(task.getFlowDefinition(), NodeScene.TASK);
            //数据流任务不保存脚本内容：script 为非空历史列，easy-query 插入忽略 null 字段，故以空串占位
            task.setScript("");
        } else {
            AssertUtils.notEmpty(task.getScript(), "脚本不能为空");
        }
        //cron非必填：未填写时强制停用；填写了则必须是合法的cron表达式
        //cron 为非空历史列，空值统一写空串（同时保证更新时能真正覆盖旧 cron）
        if (StringUtils.isEmpty(task.getCronExpression())) {
            task.setCronExpression("");
            task.setEnable(false);
        } else {
            AssertUtils.isTrue(CronUtils.isValid(task.getCronExpression()), "cron表达式不正确");
        }
        task.setScheduleMode(normalizeScheduleMode(task.getScheduleMode()));
        task.setZone(normalizeZone(task.getZone()));
        BusinessType type = task.getId() == null ? BusinessType.ADD : BusinessType.UPDATE;
        if (task.getUserId() != null) {
            AssertUtils.notNull(task.getCompId(), "定时任务绑定的用户不为空时其对应的公司/租户ID也不能为空");
            AssertUtils.notNull(userService.getByIdWithCompId(task.getUserId(), task.getCompId()), "选定的用户不存在！");
        }
        if (task.getCompId() != null) {
            AssertUtils.notNull(companyService.getById(task.getCompId()), "选定的公司/租户不存在！");
        }
        SysTaskEntity oldTask = null;
        if (task.getId() == null) {
            //新增定时任务，需检查任务名是否已存在
            AssertUtils.isTrue(!jobManager.jobExists(task.getName()) && !query(t -> t.name().eq(task.getName())).any(), "任务名[" + task.getName() + "]已存在");
        } else {//更新定时任务
            oldTask = queryById(task.getId());
            AssertUtils.notNull(oldTask, "未找到定时任务ID[" + task.getId() + "]");
            if (!oldTask.getName().equals(task.getName())) {
                //如果更新了任务名则需要检查新的任务名是否已存在
                AssertUtils.isTrue(!jobManager.jobExists(task.getName()) && !query(t -> t.name().eq(task.getName())).any(), "任务名[" + task.getName() + "]已存在");
            }
        }
        //脚本任务编译先于任何写库与job移除：编译失败时库中脚本与已注册调度保持原样
        if (!dataFlowTask) {
            try {
                OpenloomScripts.compile(buildTaskCodeSpec(task.getScript()));
            } catch (Exception e) {
                throw new BusinessException("脚本编译失败", e.getMessage());
            }
        }
        task.setNextRunTime(task.getEnable() ? CronUtils.getExecutionTime(
                task.getCronExpression(), 1, resolveTaskZone(task.getZone())).getFirst().toLocalDateTime() : null);
        if (oldTask == null) {
            var entity = task.toEntity();
            entity.setId(IdUtils.getId());
            entity.setVersion(dataFlowTask ? 0 : 1);
            if (insert(entity) == 0) {
                throw new InsertException();
            }
            if (!dataFlowTask) {
                insertTaskVersion(entity.getId(), 1, entity.getScript());
            }
        } else {
            var oldTaskType = normalizeTaskType(oldTask.getTaskType());
            var oldZone = oldTask.getZone() != null;
            var oldFlowDefinition = oldTask.getFlowDefinition() != null;
            var scriptChanged = !dataFlowTask && !Objects.equals(oldTask.getScript(), task.getScript());
            var newVersion = dataFlowTask
                    ? (TASK_TYPE_DATA_FLOW.equals(oldTaskType) && oldTask.getVersion() != null ? oldTask.getVersion() : 0)
                    : (oldTask.getVersion() == null ? 0 : oldTask.getVersion()) + (scriptChanged ? 1 : 0);
            oldTask.setName(task.getName());
            oldTask.setDescription(task.getDescription());
            oldTask.setScript(task.getScript());
            oldTask.setTaskType(taskType);
            oldTask.setFlowDefinition(task.getFlowDefinition());
            oldTask.setZone(task.getZone());
            oldTask.setCronExpression(task.getCronExpression());
            oldTask.setTimeout(task.getTimeout());
            oldTask.setRunOnce(task.getRunOnce());
            oldTask.setConcurrent(task.getConcurrent());
            oldTask.setScheduleMode(task.getScheduleMode());
            oldTask.setEnable(task.getEnable());
            oldTask.setLastRunTime(task.getLastRunTime());
            oldTask.setNextRunTime(task.getNextRunTime());
            oldTask.setCompId(task.getCompId());
            oldTask.setUserId(task.getUserId());
            oldTask.setVersion(newVersion);
            if (update(oldTask) == 0) {
                throw new UpdateException();
            }
            //update 忽略 null 字段：未启用任务的 next_run_time、类型切换后不再使用的配置需显式清空
            var clearNext = oldTask.getNextRunTime() == null;
            var clearZone = task.getZone() == null && oldZone;
            var clearFlowDefinition = !dataFlowTask && oldFlowDefinition;
            if (clearNext || clearZone || clearFlowDefinition) {
                updatable().setColumns(t -> {
                            if (clearNext) {
                                t.nextRunTime().set((LocalDateTime) null);
                            }
                            if (clearZone) {
                                t.zone().set((String) null);
                            }
                            if (clearFlowDefinition) {
                                t.flowDefinition().set((String) null);
                            }
                        })
                        .whereById(oldTask.getId())
                        .executeRows();
            }
            if (scriptChanged) {
                insertTaskVersion(oldTask.getId(), newVersion, task.getScript());
            }
            //先移除旧的任务，后再新增
            removeTaskJob(oldTask.getName());
        }
        //先清任务缓存，避免保存后立即执行仍取到旧脚本
        cacheService.remove(CacheKey.TASK + ":" + task.getName());
        if (Boolean.TRUE.equals(task.getEnable())) {
            addTask(task);
        }
        //立即执行一次与启用状态解耦：未启用的任务保存后同样可执行一次
        if (Boolean.TRUE.equals(task.getRunOnce())) {
            runTaskAsync(task.getName(), JobTriggerType.MANUAL);
        }
        //所有节点都需同步调度注册，任何变更都要广播
        afterTranCommit(() -> eventBusService.publishAsync(new TaskEvent(type, task)));
        if (task.getId() != null) {
            OpenloomScripts.discard("sys_task", task.getId(), "script");
        }
    }

    /**
     * 目标任务行当前是否就叫这个名字：原地更新同名行放行，新建与改名命中内置保留名一律拦截
     */
    private boolean isSameTaskName(Long id, String name) {
        if (id == null) {
            return false;
        }
        var current = queryById(id);
        return current != null && name.equals(current.getName());
    }

    /**
     * 查询任务脚本版本历史（最多保留最近 {@link #MAX_TASK_VERSIONS} 个版本）
     *
     * @param taskId 任务ID
     * @return 当前版本号与版本行列表
     */
    @Override
    public VersionListDTO<SysTaskVersionDTO> getTaskVersions(@NotNull(message = "任务id不能为空") Long taskId) {
        var task = queryById(taskId);
        AssertUtils.notNull(task, "未找到定时任务ID[" + taskId + "]");
        var rows = db.queryable(SysTaskVersionEntity.class)
                .where(v -> v.taskId().eq(taskId))
                .orderBy(v -> v.version().desc())
                .select(SysTaskVersionDTO.class)
                .toList();
        fillCreatorNames(rows);
        var currentVersion = task.getVersion() == null ? 0 : task.getVersion();
        var result = new VersionListDTO<SysTaskVersionDTO>();
        result.setCurrentVersion(currentVersion);
        result.setLatestVersion(currentVersion);
        result.setList(rows);
        result.setTotal((long) rows.size());
        result.setPageNum(1L);
        result.setPageSize((long) rows.size());
        return result;
    }

    /**
     * 回填版本行保存人姓名
     *
     * @param rows 版本行
     */
    private void fillCreatorNames(List<SysTaskVersionDTO> rows) {
        var ids = rows.stream().map(SysTaskVersionDTO::getCreateBy)
                .filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return;
        }
        var nameById = userService.getByIds(ids, null).stream()
                .collect(Collectors.toMap(SimpleSysUserDTO::getId, SimpleSysUserDTO::getName, (a, _) -> a));
        rows.forEach(row -> row.setCreateByName(nameById.get(row.getCreateBy())));
    }

    /**
     * 恢复历史脚本版本（生成新版本，任务名称/cron/超时等配置不变）
     *
     * @param taskId  任务ID
     * @param version 要恢复的历史版本号
     */
    @Override
    @Lock(value = LockKey.TIMED_TASK_EDIT, name = businessName)
    @Transaction
    public void restoreTaskVersion(@NotNull(message = "任务id不能为空") Long taskId,
                                   @NotNull(message = "版本号不能为空") Integer version) {
        var task = queryById(taskId);
        AssertUtils.notNull(task, "未找到定时任务ID[" + taskId + "]");
        var ver = db.queryable(SysTaskVersionEntity.class)
                .where(v -> {
                    v.taskId().eq(taskId);
                    v.version().eq(version);
                }).firstOrNull();
        AssertUtils.notNull(ver, "版本[" + version + "]不存在");
        AssertUtils.isFalse(Objects.equals(task.getVersion(), version), "版本[" + version + "]已是当前版本");
        //恢复前先编译历史脚本：编译失败不落库、不影响现有调度
        try {
            OpenloomScripts.compile(buildTaskCodeSpec(ver.getScript()));
        } catch (Exception e) {
            throw new BusinessException("脚本编译失败", e.getMessage());
        }
        var newVersion = (task.getVersion() == null ? 0 : task.getVersion()) + 1;
        task.setScript(ver.getScript());
        task.setVersion(newVersion);
        if (update(task) == 0) {
            throw new UpdateException();
        }
        insertTaskVersion(taskId, newVersion, ver.getScript());
        var dto = task.toDTO();
        removeTaskJob(task.getName());
        //cron为空的启用任务不注册调度（与保存、启动加载口径一致）
        if (Boolean.TRUE.equals(task.getEnable()) && CronUtils.isValid(task.getCronExpression())) {
            addTask(dto);
        }
        //所有节点都需同步调度注册，脚本恢复也要广播
        afterTranCommit(() -> eventBusService.publishAsync(new TaskEvent(BusinessType.UPDATE, dto)));
        cacheService.remove(CacheKey.TASK + ":" + task.getName());
        OpenloomScripts.discard("sys_task", taskId, "script");
    }

    /**
     * 写入脚本版本行并裁剪历史（仅保留最近 {@link #MAX_TASK_VERSIONS} 个版本）
     *
     * @param taskId  任务ID
     * @param version 版本号
     * @param script  该版本的脚本内容
     */
    protected void insertTaskVersion(Long taskId, int version, String script) {
        var ver = new SysTaskVersionEntity();
        ver.setId(IdUtils.getId());
        ver.setTaskId(taskId);
        ver.setVersion(version);
        ver.setScript(script);
        if (db.insertable(ver).executeRows() == 0) {
            throw new InsertException();
        }
        var rows = db.queryable(SysTaskVersionEntity.class)
                .where(v -> v.taskId().eq(taskId))
                .orderBy(v -> v.version().desc())
                .select(v -> v.FETCHER.id())
                .toList();
        if (rows.size() > MAX_TASK_VERSIONS) {
            var expiredIds = rows.subList(MAX_TASK_VERSIONS, rows.size()).stream()
                    .map(SysTaskVersionEntity::getId).toList();
            db.deletable(SysTaskVersionEntity.class)
                    .where(v -> v.id().in(expiredIds))
                    .executeRows();
        }
    }

    @Override
    public void runOnce(long id) {
        var task = getTask(id);
        AssertUtils.notNull(task, "未找到定时任务ID[" + id + "]");
        //未启用的任务没有注册调度，同样支持立即执行一次
        runTaskAsync(task.getName(), JobTriggerType.MANUAL);
        //非全集群单次的语义：广播后由各节点按执行范围认领（非主节点上点「立即执行」也能落到主节点）
        if (resolveScheduleMode(task) != JobScheduleMode.CLUSTER_SINGLE) {
            eventBusService.publishAsync(new TaskEvent(BusinessType.OTHER, task, true));
        }
    }

    /**
     * 设置定时任务状态
     *
     * @param id     任务ID
     * @param enable 是否启用
     */
    @Override
    @Lock(value = LockKey.TIMED_TASK_EDIT, name = businessName)
    public void changeStatus(long id, boolean enable) {
        var task = getTask(id);
        AssertUtils.notNull(task, "未找到定时任务ID[" + id + "]");
        if (Boolean.TRUE.equals(task.getEnable()) != enable) {
            if (enable) {
                AssertUtils.notEmpty(task.getCronExpression(), "cron表达式不能为空，请先设置cron表达式后再启用");
                AssertUtils.isTrue(CronUtils.isValid(task.getCronExpression()), "cron表达式不正确");
                task.setNextRunTime(CronUtils.getExecutionTime(
                        task.getCronExpression(), 1, resolveTaskZone(task.getZone())).getFirst().toLocalDateTime());
                addTask(task);
            } else {
                task.setNextRunTime(null);
                removeTaskJob(task.getName());
            }
            task.setEnable(enable);
            update(task.toEntity());
            //修改缓存数据
            var cacheDTO = cacheService.get(CacheKey.TASK + ":" + task.getName(), SysTaskDTO.class);
            if (cacheDTO != null) {
                cacheDTO.setEnable(enable);
                cacheService.store(CacheKey.TASK + ":" + task.getName(), cacheDTO, CACHE_EXPIRE);
            }
            eventBusService.publishAsync(new TaskEvent(BusinessType.UPDATE, task));
        }
    }

    @Override
    @Lock(value = LockKey.TIMED_TASK_EDIT, name = businessName)
    public void changeConcurrent(long id, boolean concurrent) {
        var task = getTask(id);
        AssertUtils.notNull(task, "未找到定时任务ID[" + id + "]");
        if (task.getConcurrent() != concurrent) {
            task.setConcurrent(concurrent);
            update(task.toEntity());
            //修改缓存数据
            var cacheDTO = cacheService.get(CacheKey.TASK + ":" + task.getName(), SysTaskDTO.class);
            if (cacheDTO != null) {
                cacheDTO.setConcurrent(concurrent);
                cacheService.store(CacheKey.TASK + ":" + task.getName(), cacheDTO, CACHE_EXPIRE);
            }
            eventBusService.publishAsync(new TaskEvent(BusinessType.UPDATE, task));
        }
    }

    @Override
    @Lock(value = LockKey.TIMED_TASK_EDIT, name = businessName)
    public void changeScheduleMode(long id, String scheduleMode) {
        var task = getTask(id);
        AssertUtils.notNull(task, "未找到定时任务ID[" + id + "]");
        var mode = normalizeScheduleMode(scheduleMode);
        if (!mode.equals(task.getScheduleMode())) {
            task.setScheduleMode(mode);
            update(task.toEntity());
            //修改缓存数据
            var cacheDTO = cacheService.get(CacheKey.TASK + ":" + task.getName(), SysTaskDTO.class);
            if (cacheDTO != null) {
                cacheDTO.setScheduleMode(mode);
                cacheService.store(CacheKey.TASK + ":" + task.getName(), cacheDTO, CACHE_EXPIRE);
            }
            eventBusService.publishAsync(new TaskEvent(BusinessType.UPDATE, task));
        }
    }

    @Override
    public void replayFire(String jobKey) {
        AssertUtils.notEmpty(jobKey, "任务标识不能为空");
        runTaskAsync(jobKey, JobTriggerType.REPLAY);
    }

    /**
     * 删除定时任务
     *
     * @param ids 任务ID列表
     */
    @Override
    @Lock(value = LockKey.TIMED_TASK_EDIT, name = businessName)
    @Transaction
    public void delete(List<Long> ids) {
        var list = queryByIds(ids);
        ids.forEach(id -> {
            if (list.stream().noneMatch(task -> task.getId().equals(id))) {
                throw new ArgumentException("未找到定时任务ID[" + id + "]");
            }
        });
        list.forEach(task -> {
            removeTaskJob(task.getName());
            cacheService.remove(CacheKey.TASK + ":" + task.getName());
            afterTranCommit(() -> eventBusService.publishAsync(new TaskEvent(BusinessType.DELETE, task.toDTO())));
        });
        deleteByIds(ids);
        db.deletable(SysTaskVersionEntity.class)
                .where(v -> v.taskId().in(ids))
                .executeRows();
    }

    @Override
    @Lock(value = LockKey.TIMED_TASK_EDIT, name = businessName)
    public void updateRunTime(Long id, boolean lastRunTime, boolean nextRunTime) {
        if (id != null) {
            var task = queryById(id);
            if (task != null) {
                var now = LocalDateTime.now();
                //未启用或cron为空的任务没有下次执行时间（立即执行一次后也要保持为空）
                var nextTimes = Boolean.TRUE.equals(task.getEnable()) && CronUtils.isValid(task.getCronExpression())
                        ? CronUtils.getExecutionTime(task.getCronExpression(), 1, resolveTaskZone(task.getZone()))
                        : List.<ZonedDateTime>of();
                var nextTime = nextTimes.isEmpty() ? null : nextTimes.getFirst().toLocalDateTime();
                var cacheDTO = cacheService.get(CacheKey.TASK + ":" + task.getName(), SysTaskDTO.class);
                updatable()
                        .setColumns(t -> {
                            if (lastRunTime) {
                                t.lastRunTime().set(now);
                                if (cacheDTO != null) {
                                    cacheDTO.setLastRunTime(now);
                                }
                            }
                            if (nextRunTime) {
                                t.nextRunTime().set(nextTime);
                                if (cacheDTO != null) {
                                    cacheDTO.setNextRunTime(nextTime);
                                }
                            }
                        })
                        .whereById(id)
                        .executeRows();
                if (cacheDTO != null) {
                    cacheService.store(CacheKey.TASK + ":" + task.getName(), cacheDTO, CACHE_EXPIRE);
                }
            }
        }
    }

    @Override
    public void updateBuildInTaskLastRunTime(String name) {
        var now = LocalDateTime.now();
        buildInTaskLastRunTime.put(name, now);
        try {
            cacheService.store(CacheKey.TASK_BUILTIN_LAST_RUN + name, now.toString(), CACHE_EXPIRE);
        } catch (Exception e) {
            log.warn("==> 写入内置任务[{}]上次运行时间缓存失败：{}", name, e.getMessage());
        }
    }

    /**
     * 获取内置任务上次运行时间（合并本节点内存与共享缓存，取较新值，集群下任一节点执行均可见）
     *
     * @param name 任务名
     * @return 上次运行时间，无记录返回null
     */
    private LocalDateTime getBuiltInTaskLastRunTime(String name) {
        var local = buildInTaskLastRunTime.get(name);
        try {
            var cached = cacheService.getString(CacheKey.TASK_BUILTIN_LAST_RUN + name);
            if (StringUtils.isNotEmpty(cached)) {
                var shared = LocalDateTime.parse(cached);
                if (local == null || shared.isAfter(local)) {
                    return shared;
                }
            }
        } catch (Exception e) {
            log.debug("==> 读取内置任务[{}]上次运行时间缓存失败，回退本节点内存：{}", name, e.getMessage());
        }
        return local;
    }

    /**
     * 获取任务
     *
     * @param id 任务id
     * @return 任务
     */
    @Override
    public SysTaskDTO getTask(@NotNull(message = "任务id不能为空") Long id) {
        return queryById(id, SysTaskDTO.class);
    }

    /**
     * 获取任务
     *
     * @param name 任务名
     * @return 任务
     */
    @Override
    public SysTaskDTO getTask(@NotBlank(message = "任务名不能为空") String name) {
        var cacheDTO = cacheService.get(CacheKey.TASK + ":" + name, SysTaskDTO.class);
        if (cacheDTO != null) {
            return cacheDTO;
        }
        //数据库中的任务做缓存，内置任务不缓存
        var taskDTO = query(task -> task.name().eq(name)).select(SysTaskDTO.class).firstOrNull();
        if (taskDTO != null) {
            cacheService.store(CacheKey.TASK + ":" + name, taskDTO, CACHE_EXPIRE);
            return taskDTO;
        }
        //数据库中没有则尝试从内置任务中获取
        if (jobManager.jobExists(name)) {
            var jobHolder = jobManager.jobGet(name);
            taskDTO = new SysTaskDTO();
            taskDTO.setName(jobHolder.getName());
            taskDTO.setCronExpression(jobHolder.getScheduled().cron());
            taskDTO.setEnable(jobHolder.getScheduled().enable());
            taskDTO.setLastRunTime(getBuiltInTaskLastRunTime(name));
            taskDTO.setNextRunTime(builtinNextRunTime(taskDTO));
        }
        return taskDTO;
    }

    /**
     * 内置任务下次运行时间：fixedRate 内置任务没有 cron，直接返回 null（不能交给 cron 解析器）
     */
    private static LocalDateTime builtinNextRunTime(SysTaskDTO task) {
        if (!Boolean.TRUE.equals(task.getEnable()) || !CronUtils.isValid(task.getCronExpression())) {
            return null;
        }
        return CronUtils.getExecutionTime(task.getCronExpression(), 1).getFirst().toLocalDateTime();
    }

    /**
     * 获取任务下次运行时间
     *
     * @param id    任务id
     * @param count 获取数量
     * @return 任务下次运行时间
     */
    @Override
    public List<ZonedDateTime> getTaskNextRunTime(@NotNull(message = "任务id不能为空") Long id, int count) {
        var task = getTask(id);
        AssertUtils.notNull(task, "未找到定时任务ID[" + id + "]");
        AssertUtils.notEmpty(task.getCronExpression(), "任务[" + task.getName() + "]的cron表达式为空");
        if (count <= 0) {
            return List.of();
        }
        return CronUtils.getExecutionTime(task.getCronExpression(), count, resolveTaskZone(task.getZone()));
    }

    /**
     * 获取任务下次运行时间
     *
     * @param name  任务名
     * @param count 获取数量
     * @return 任务下次运行时间
     */
    @Override
    public List<ZonedDateTime> getTaskNextRunTime(@NotBlank(message = "任务名不能为空") String name, int count) {
        var task = getTask(name);
        AssertUtils.notNull(task, "未找到定时任务[" + name + "]");
        AssertUtils.notEmpty(task.getCronExpression(), "任务[" + name + "]的cron表达式为空");
        if (count <= 0) {
            return List.of();
        }
        return CronUtils.getExecutionTime(task.getCronExpression(), count, resolveTaskZone(task.getZone()));
    }

    /**
     * 获取cron定时任务下次运行时间
     *
     * @param cron  cron表达式
     * @param count 获取数量
     * @return 任务下次运行时间
     */
    @Override
    public List<ZonedDateTime> getCronNextRunTime(@NotBlank(message = "cron表达式不能为空") String cron, int count) {
        return CronUtils.getExecutionTime(cron, count);
    }

    /**
     * 向jobManager中添加定时任务
     *
     * @param task 任务信息
     */
    protected void addTask(SysTaskDTO task) {
        Scheduled scheduled = new ScheduledAnno().name(task.getName()).cron(task.getCronExpression())
                .enable(task.getEnable()).zone(resolveTaskZone(task.getZone()));
        jobManager.jobAdd(task.getName(), scheduled, buildJobHandler(task));
        registeredFingerprints.put(task.getName(), taskFingerprint(task));
    }

    /**
     * 任务调度时区：未配置时沿用历史默认时区，保证 cron 触发与下次运行时间计算口径一致
     *
     * @param zone 任务配置的时区
     * @return 实际生效的时区
     */
    protected static String resolveTaskZone(String zone) {
        return StringUtils.isEmpty(zone) ? DEFAULT_TASK_ZONE : zone;
    }

    /**
     * 校验并规范化调度时区：空值表示沿用默认时区，非法时区拒绝
     *
     * @param zone 时区
     * @return 规范化后的时区（空为null）
     */
    protected String normalizeZone(String zone) {
        if (StringUtils.isEmpty(zone)) {
            return null;
        }
        var trimmed = zone.trim();
        try {
            ZoneId.of(trimmed);
        } catch (RuntimeException e) {
            throw new ArgumentException("调度时区[" + zone + "]不正确");
        }
        return trimmed;
    }

    /**
     * 按任务类型构建调度执行体：脚本任务执行 Java 脚本；数据流任务触发数据处理流运行
     *
     * @param task 任务信息
     * @return 任务执行体
     */
    protected JobHandler buildJobHandler(SysTaskDTO task) {
        var taskType = normalizeTaskType(task.getTaskType());
        if (TASK_TYPE_DATA_FLOW.equals(taskType)) {
            return _ -> runDataFlowTask(resolveLatestTask(task));
        }
        Map<String, Object> context = new HashMap<>();
        context.put("log", log);
        var taskId = task.getId();
        if (taskId == null) {
            var codeSpec = buildTaskCodeSpec(task.getScript());
            var identity = ScriptIdentity.of("sys_task", null, "script", task.getVersion());
            return _ -> OpenloomScripts.eval(ScriptScene.TASK, codeSpec, context, task.getTimeout(), identity);
        }
        return _ -> {
            var latest = resolveLatestTask(task);
            var codeSpec = buildTaskCodeSpec(latest.getScript());
            var identity = ScriptIdentity.of("sys_task", taskId, "script", latest.getVersion());
            OpenloomScripts.eval(ScriptScene.TASK, codeSpec, context, latest.getTimeout(), identity);
        };
    }

    /**
     * 执行时读取任务最新定义，避免执行体固化注册时的旧脚本/旧流程定义
     *
     * @param fallback 注册时的任务快照（任务行已删除或读取失败时兜底）
     * @return 最新任务定义
     */
    private SysTaskDTO resolveLatestTask(SysTaskDTO fallback) {
        if (fallback.getId() == null) {
            return fallback;
        }
        try {
            var latest = queryById(fallback.getId(), SysTaskDTO.class);
            return latest == null ? fallback : latest;
        } catch (RuntimeException e) {
            log.warn("定时任务[{}]读取最新定义失败，使用已注册定义执行", fallback.getName(), e);
            return fallback;
        }
    }

    /**
     * 执行数据流任务：以任务记录内嵌的流程定义（任务保存即生效）触发运行，运行记录关联本次任务日志
     *
     * @param task 任务信息
     */
    protected void runDataFlowTask(SysTaskDTO task) {
        AssertUtils.notEmpty(task.getFlowDefinition(), "数据流任务[" + task.getName() + "]未配置流程定义");
        String operatorName = null;
        if (task.getUserId() != null) {
            var user = userService.getById(task.getUserId());
            operatorName = user == null ? null : user.getName();
        }
        var trigger = TriggerContext.cron(task.getUserId(), operatorName, task.getCompId(), Map.of(),
                TaskUtils.getTaskLogId());
        var result = dataFlowRunService.runDefinition(new FlowRunSpec(DfOwnerTypeEnum.TASK, task.getId(), null,
                task.getFlowDefinition(), trigger));
        assertDataFlowRunSucceeded(result);
    }

    /**
     * 数据流运行状态校验：FAILED/CANCELED 转异常抛出，使定时任务日志与数据流运行记录口径一致
     *
     * @param result 运行结果
     * @throws BusinessException 运行失败或被取消时抛出
     */
    static void assertDataFlowRunSucceeded(SysDataFlowRunResultDTO result) {
        if (result == null || result.getStatus() == null) {
            return;
        }
        if (DfRunStatusEnum.FAILED == result.getStatus()) {
            throw new BusinessException("数据处理流执行失败：" + safeText(result.getErrorMessage())
                    + "（节点：" + safeText(result.getFailNodeId()) + "，运行记录：" + result.getRunId() + "）");
        }
        if (DfRunStatusEnum.CANCELED == result.getStatus()) {
            throw new BusinessException("数据处理流执行被取消（运行记录：" + result.getRunId() + "）");
        }
        if (DfRunStatusEnum.WAITING_PLUGIN == result.getStatus()) {
            throw new BusinessException("数据处理流等待插件装载："
                    + safeText(result.getErrorMessage()) + "（运行记录：" + result.getRunId() + "）");
        }
    }

    /**
     * 异常信息占位（空值统一显示为短横线）
     *
     * @param text 原始文本
     * @return 展示文本
     */
    private static String safeText(String text) {
        return text == null || text.isBlank() ? "-" : text;
    }

    /**
     * 规范化任务类型：空值按脚本任务处理
     *
     * @param taskType 任务类型
     * @return 规范化后的任务类型（SCRIPT/DATA_FLOW）
     */
    protected String normalizeTaskType(String taskType) {
        if (StringUtils.isEmpty(taskType)) {
            return TASK_TYPE_SCRIPT;
        }
        var normalized = taskType.trim().toUpperCase();
        AssertUtils.isTrue(TASK_TYPE_SCRIPT.equals(normalized) || TASK_TYPE_DATA_FLOW.equals(normalized),
                "任务类型[" + taskType + "]不正确");
        return normalized;
    }

    /**
     * 构建定时任务脚本的代码声明：显式声明脚本可用的上下文变量集（与执行时 context 注入的键一致），
     * 保存校验（compile）与执行（eval）共用同一声明，确保校验口径=执行口径。
     * 任务脚本为无返回值口径（returnType 保持 null），脚本内出现 return 语句编译失败属预期。
     *
     * @param script 脚本内容（JAVA 代码）
     * @return 带 log 上下文参数声明的代码声明
     */
    public static CodeSpec buildTaskCodeSpec(String script) {
        return new CodeSpec(script).parameters(new ParamSpec("log", Logger.class));
    }

    /**
     * 运行定时任务（已注册调度与未启用的任务共用同一执行入口）
     *
     * @param name 定时任务名
     */
    protected void runTask(String name) {
        runTask(name, JobTriggerType.MANUAL);
    }

    /**
     * 运行定时任务并标注触发来源：人工触发使用独立 trigger_type，并发控制与认领由拦截器统一处理
     *
     * @param name        定时任务名
     * @param triggerType 触发来源
     */
    protected void runTask(String name, JobTriggerType triggerType) {
        var task = getTask(name);
        AssertUtils.notNull(task, "未找到定时任务[" + name + "]");
        //未启用的任务未注册调度，现场构造执行体，日志与并发控制仍由任务拦截器统一处理
        JobHolder holder = jobManager.jobExists(name) ? jobManager.jobGet(name) : buildJobHolder(task);
        TaskUtils.setTriggerType(triggerType.name());
        try {
            jobInterceptor.doIntercept(new JobImpl(holder, ContextEmpty.create()), holder.getHandler());
        } catch (Throwable e) {
            throw new RuntimeException(e);
        } finally {
            TaskUtils.clear();
        }
    }

    /**
     * 为未注册调度的任务构造临时执行体（脚本上下文与执行超时口径同 {@link #addTask}）
     *
     * @param task 任务信息
     * @return 任务执行体
     */
    protected JobHolder buildJobHolder(SysTaskDTO task) {
        return new JobHolder(jobManager, task.getName(), new ScheduledAnno().name(task.getName()).enable(false),
                buildJobHandler(task));
    }

    /**
     * 异步运行定时任务
     *
     * @param name 定时任务名
     */
    protected void runTaskAsync(String name) {
        runTaskAsync(name, JobTriggerType.MANUAL);
    }

    /**
     * 异步运行定时任务并标注触发来源
     *
     * @param name        定时任务名
     * @param triggerType 触发来源
     */
    protected void runTaskAsync(String name, JobTriggerType triggerType) {
        var context = ContextUtils.getContext();
        var userInfo = AuthSupport.getUserInfo();
        var tokenInfo = AuthSupport.getTokenInfo();
        var compId = AuthSupport.getCompId();
        ThreadUtils.run(() -> {
            try {
                ContextUtils.setContext(context);
                AuthSupport.setUserInfo(userInfo, false);
                AuthSupport.setTokenInfo(tokenInfo, null);
                AuthSupport.setCompId(compId);
                runTask(name, triggerType);
            } catch (Throwable e) {
                log.error("定时任务[{}]执行异常", name, e);
            } finally {
                ContextUtils.clearContext();
                AuthSupport.clear();
            }
        });
    }
}

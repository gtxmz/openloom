package com.openloom.cluster.job;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.utils.ThreadUtils;
import com.openloom.core.constant.JobFireStatus;
import com.openloom.core.constant.JobName;
import com.openloom.core.constant.JobScheduleMode;
import com.openloom.core.constant.JobTriggerType;
import com.openloom.core.domain.cluster.SysJobFireEntity;
import com.openloom.core.service.cluster.ILeaderService;
import com.openloom.core.service.cluster.INodeRegistryService;
import com.openloom.core.service.task.ITaskService;
import com.openloom.core.service.task.JobScheduleModes;
import com.openloom.core.utils.ClusterUtils;
import com.openloom.core.utils.CronUtils;
import com.openloom.core.utils.TaskUtils;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.scheduling.ScheduledAnno;
import org.noear.solon.scheduling.scheduled.JobHolder;
import org.noear.solon.scheduling.scheduled.manager.IJobManager;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 补偿扫描（ALL_NODES、默认 60s）：补登记漏掉的计划行、回收失联认领、派发到期重试、收敛过期未认领计划。
 * <p>派发一律经 {@link com.openloom.core.interceptor.JobInterceptorImpl} 的认领通道执行，
 * 与 Quartz 到点触发共用同一唯一键，因此补发不会造成重复执行。</p>
 */
@Slf4j
@Component
public class JobMisfireScanner {
    private static final String ERROR_CLAIM_EXPIRED = "认领租约到期，执行节点失联";
    private static final String ERROR_OFFLINE = "任务已下线，重试终止";
    private static final String ERROR_NODE_OFFLINE = "原认领节点已下线，重试终止";

    @Inject
    private EasyEntityQuery db;
    @Inject
    private INodeRegistryService nodeRegistry;
    @Inject
    private ILeaderService leaderService;
    @Inject
    private ITaskService taskService;
    @Inject
    private IJobManager jobManager;

    private long misfireWindowSeconds;
    private int maxAttempts;

    @Init
    public void init() {
        misfireWindowSeconds = Solon.cfg().getLong(ConfigKey.JOB_MISFIRE_WINDOW_SECONDS, 60L);
        maxAttempts = Solon.cfg().getInt(ConfigKey.JOB_MAX_ATTEMPTS, 3);
        var scanMs = Solon.cfg().getLong(ConfigKey.JOB_SCAN_SECONDS, 60L) * 1000L;
        if (jobManager.jobExists(JobName.JOB_MISFIRE_SCAN)) {
            return;
        }
        // Quartz 实现不支持 initialDelay（会抛异常），fixedRate 由 startNow 触发首次执行
        var scheduled = new ScheduledAnno()
                .name(JobName.JOB_MISFIRE_SCAN)
                .fixedRate(scanMs)
                .enable(true);
        jobManager.jobAdd(JobName.JOB_MISFIRE_SCAN, scheduled, _ -> scan());
        log.info("定时任务补偿扫描已注册：周期[{}s]", scanMs / 1000);
    }

    private void scan() {
        try {
            reclaimExpiredClaims();
            expireStalePending();
            refillPlans();
            dispatchDueRetries();
        } catch (Throwable e) {
            log.error("定时任务补偿扫描异常", e);
        }
    }

    /**
     * 回收失联认领：租约到期仍未收尾的认领按剩余尝试次数转重试或收敛失败。
     * <p>同时清空认领节点，使失联节点迟到的收尾因节点不匹配而失效（fencing）。</p>
     */
    private void reclaimExpiredClaims() {
        var now = ClusterUtils.now();
        var rows = db.queryable(SysJobFireEntity.class)
                .where(f -> f.status().in(List.of(JobFireStatus.CLAIMED.name(), JobFireStatus.RUNNING.name())))
                .where(f -> f.lockExpireTime().lt(now))
                .toList();
        for (var row : rows) {
            var attempts = row.getAttempts() == null ? 0 : row.getAttempts();
            var max = row.getMaxAttempts() == null ? maxAttempts : row.getMaxAttempts();
            var status = reclaimStatus(attempts, max);
            var affected = db.updatable(SysJobFireEntity.class)
                    .setColumns(f -> {
                        f.status().set(status.name());
                        f.nodeId().setNull();
                        f.error().set(ERROR_CLAIM_EXPIRED);
                        if (status == JobFireStatus.RETRY) {
                            f.nextRetryTime().set(now);
                        } else {
                            f.finishTime().set(now);
                        }
                    })
                    .where(f -> f.id().eq(row.getId()))
                    .where(f -> f.status().eq(row.getStatus()))
                    .where(f -> f.attempts().eq(attempts))
                    .executeRows();
            if (affected > 0) {
                log.warn("定时任务[{}]计划[{}]认领租约到期（节点[{}]），置为{}",
                        row.getJobKey(), row.getFireTime(), row.getNodeId(), status);
            }
        }
    }

    /**
     * 过期未认领计划置 MISSED：登记后无人认领且已超出补执行窗口
     */
    private void expireStalePending() {
        var now = ClusterUtils.now();
        var deadline = now.minusSeconds(misfireWindowSeconds);
        var affected = db.updatable(SysJobFireEntity.class)
                .setColumns(f -> {
                    f.status().set(JobFireStatus.MISSED.name());
                    f.finishTime().set(now);
                })
                .where(f -> f.status().eq(JobFireStatus.PENDING.name()))
                .where(f -> f.fireTime().lt(deadline))
                .executeRows();
        if (affected > 0) {
            log.info("补偿扫描将[{}]条过期未认领计划置为MISSED", affected);
        }
    }

    /**
     * 补登记漏掉的计划行：按已注册任务的 cron 反解上一轮计划时刻，窗口内补 PENDING 并派发，窗口外只记 MISSED
     */
    private void refillPlans() {
        var now = ClusterUtils.now();
        var deadline = now.minusSeconds(misfireWindowSeconds);
        var nodeId = nodeRegistry.getNodeId();
        var leader = leaderService.isLeader();
        for (var entry : jobManager.jobGetAll().entrySet()) {
            var jobKey = entry.getKey();
            if (JobName.JOB_MISFIRE_SCAN.equals(jobKey)) {
                continue;
            }
            var holder = entry.getValue();
            var scheduled = holder.getScheduled();
            if (scheduled == null || StringUtils.isEmpty(scheduled.cron())) {
                continue;
            }
            var task = taskService.getTask(jobKey);
            var mode = task != null && task.getId() != null
                    ? JobScheduleModes.parse(task.getScheduleMode())
                    : JobScheduleModes.builtin(jobKey);
            if (mode == JobScheduleMode.LEADER_ONLY && !leader) {
                continue;
            }
            var fireTime = CronUtils.getLastExecutionTime(scheduled.cron(), scheduled.zone(), ClusterUtils.nowMillis());
            if (fireTime == null) {
                continue;
            }
            var scope = JobScheduleModes.scope(mode, nodeId);
            var existing = findByKey(jobKey, fireTime, scope);
            if (fireTime.isBefore(deadline)) {
                if (existing == null) {
                    insertPlan(jobKey, task == null ? null : task.getId(), fireTime, scope, mode,
                            JobFireStatus.MISSED);
                }
                continue;
            }
            if (existing == null) {
                insertPlan(jobKey, task == null ? null : task.getId(), fireTime, scope, mode,
                        JobFireStatus.PENDING);
                dispatch(jobKey, holder, fireTime, JobTriggerType.CRON);
            } else if (JobFireStatus.PENDING.name().equals(existing.getStatus())) {
                dispatch(jobKey, holder, fireTime, JobTriggerType.CRON);
            }
        }
    }

    /**
     * 派发到期重试：只派发本节点负责的执行范围（ALL_NODES 限本节点，其余仅 leader 可派发 LEADER_ONLY）；
     * ALL_NODES 重试行的原认领节点已下线时无节点会命中该执行范围，收敛为 FAILED 避免滞留
     */
    private void dispatchDueRetries() {
        var now = ClusterUtils.now();
        var nodeId = nodeRegistry.getNodeId();
        var leader = leaderService.isLeader();
        Set<String> aliveNodeIds = new HashSet<>();
        for (var node : nodeRegistry.listNodes()) {
            aliveNodeIds.add(node.nodeId());
        }
        var rows = db.queryable(SysJobFireEntity.class)
                .where(f -> f.status().eq(JobFireStatus.RETRY.name()))
                .where(f -> f.nextRetryTime().le(now))
                .toList();
        for (var row : rows) {
            var mode = JobScheduleModes.parse(row.getScheduleMode());
            if (mode == JobScheduleMode.LEADER_ONLY && !leader) {
                continue;
            }
            if (isRetryOwnerOffline(row.getScheduleMode(), row.getNodeScope(), aliveNodeIds)) {
                markOwnerOffline(row);
                continue;
            }
            var scope = mode == JobScheduleMode.ALL_NODES ? nodeId : JobScheduleModes.SCOPE_ALL;
            if (!scope.equals(row.getNodeScope())) {
                continue;
            }
            var holder = jobManager.jobGet(row.getJobKey());
            if (holder == null) {
                markOffline(row);
                continue;
            }
            dispatch(row.getJobKey(), holder, row.getFireTime(), JobTriggerType.RETRY);
        }
    }

    /**
     * 失联认领回收状态：尝试次数已用尽收敛 FAILED，否则转 RETRY
     */
    static JobFireStatus reclaimStatus(int attempts, int maxAttempts) {
        return attempts >= maxAttempts ? JobFireStatus.FAILED : JobFireStatus.RETRY;
    }

    /**
     * ALL_NODES 重试行是否因原认领节点已下线而无处派发（范围绑定到具体节点且该节点不在存活清单中；
     * scope="*" 的计划行不绑定节点，不算）
     */
    static boolean isRetryOwnerOffline(String scheduleMode, String nodeScope, Set<String> aliveNodeIds) {
        return JobScheduleModes.parse(scheduleMode) == JobScheduleMode.ALL_NODES
                && !JobScheduleModes.SCOPE_ALL.equals(nodeScope)
                && (nodeScope == null || !aliveNodeIds.contains(nodeScope));
    }

    /**
     * 任务已下线（被禁用或删除）：到期重试无处派发，收敛为 FAILED
     */
    private void markOffline(SysJobFireEntity row) {
        if (terminateRetry(row, ERROR_OFFLINE) > 0) {
            log.warn("定时任务[{}]已下线，计划[{}]的重试终止", row.getJobKey(), row.getFireTime());
        }
    }

    /**
     * 原认领节点已下线：ALL_NODES 重试行的执行范围绑定在该节点上，无处派发，收敛为 FAILED
     */
    private void markOwnerOffline(SysJobFireEntity row) {
        if (terminateRetry(row, ERROR_NODE_OFFLINE) > 0) {
            log.warn("定时任务[{}]的认领节点[{}]已下线，计划[{}]的重试终止",
                    row.getJobKey(), row.getNodeScope(), row.getFireTime());
        }
    }

    private long terminateRetry(SysJobFireEntity row, String error) {
        return db.updatable(SysJobFireEntity.class)
                .setColumns(f -> {
                    f.status().set(JobFireStatus.FAILED.name());
                    f.error().set(error);
                    f.finishTime().set(ClusterUtils.now());
                })
                .where(f -> f.id().eq(row.getId()))
                .where(f -> f.status().eq(JobFireStatus.RETRY.name()))
                .executeRows();
    }

    /**
     * 异步派发：沿用协调行上的原计划时刻与触发来源，保证认领命中同一条计划
     */
    private void dispatch(String jobKey, JobHolder holder, LocalDateTime fireTime, JobTriggerType triggerType) {
        ThreadUtils.run(() -> {
            try {
                TaskUtils.setTriggerType(triggerType.name());
                TaskUtils.setFireTimeOverride(fireTime);
                holder.handle(null);
            } catch (Throwable e) {
                log.warn("补偿派发任务[{}]计划[{}]执行异常", jobKey, fireTime, e);
            } finally {
                TaskUtils.clear();
            }
        });
    }

    private SysJobFireEntity findByKey(String jobKey, LocalDateTime fireTime, String scope) {
        return db.queryable(SysJobFireEntity.class)
                .where(f -> f.jobKey().eq(jobKey))
                .where(f -> f.fireTime().eq(fireTime))
                .where(f -> f.nodeScope().eq(scope))
                .firstOrNull();
    }

    private void insertPlan(String jobKey, Long taskId, LocalDateTime fireTime, String scope,
                            JobScheduleMode mode, JobFireStatus status) {
        var entity = new SysJobFireEntity();
        entity.setJobKey(jobKey);
        entity.setTaskId(taskId);
        entity.setFireTime(fireTime);
        entity.setNodeScope(scope);
        entity.setScheduleMode(mode.name());
        entity.setTriggerType(JobTriggerType.CRON.name());
        entity.setStatus(status.name());
        entity.setAttempts(0);
        entity.setMaxAttempts(maxAttempts);
        if (status == JobFireStatus.MISSED) {
            entity.setFinishTime(ClusterUtils.now());
        }
        try {
            db.insertable(entity).executeRows();
        } catch (RuntimeException e) {
            // 唯一键冲突：其他节点已登记同一计划
            log.debug("补偿登记任务[{}]计划[{}]已存在：{}", jobKey, fireTime, e.getMessage());
        }
    }
}

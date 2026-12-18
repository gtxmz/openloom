package com.openloom.cluster.job;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.constant.ConfigKey;
import com.openloom.core.constant.JobFireStatus;
import com.openloom.core.constant.JobScheduleMode;
import com.openloom.core.constant.JobTriggerType;
import com.openloom.core.domain.cluster.SysJobFireEntity;
import com.openloom.core.service.cluster.ILeaderService;
import com.openloom.core.service.cluster.INodeRegistryService;
import com.openloom.core.service.task.IJobCoordinator;
import com.openloom.core.service.task.JobClaim;
import com.openloom.core.service.task.JobScheduleModes;
import com.openloom.core.service.task.JobTrigger;
import com.openloom.core.utils.ClusterUtils;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 集群执行协调：以 sys_job_fire 唯一键登记计划，条件更新抢占执行权。
 * <p>认领条件同时锁定「状态 + 尝试次数」，失联节点迟到的收尾因次数不匹配而失效（fencing）；
 * concurrent=false 的运行锁按 jobKey+nodeScope 隔离，ALL_NODES 任务不跨节点互斥。</p>
 */
@Slf4j
@Component
public class DistributedJobCoordinator implements IJobCoordinator {
    private static final String RUN_LOCK_PREFIX = "sys_job_run:";
    private static final int MAX_ERROR_LENGTH = 2000;

    @Inject
    private EasyEntityQuery db;
    @Inject
    private ILeaderService leaderService;
    @Inject
    private INodeRegistryService nodeRegistry;
    @Inject
    private RedissonClient redisson;

    private long misfireWindowSeconds;
    private int maxAttempts;
    private long claimLeaseSeconds;

    /**
     * 当前线程持有的运行锁（解锁需同一 RLock 实例）
     */
    private final Map<String, RLock> runLocks = new ConcurrentHashMap<>();

    @Init
    public void init() {
        misfireWindowSeconds = Solon.cfg().getLong(ConfigKey.JOB_MISFIRE_WINDOW_SECONDS, 60L);
        maxAttempts = Solon.cfg().getInt(ConfigKey.JOB_MAX_ATTEMPTS, 3);
        claimLeaseSeconds = Solon.cfg().getLong(ConfigKey.JOB_CLAIM_LEASE_SECONDS, 600L);
    }

    @Override
    public Optional<JobClaim> claim(JobTrigger trigger) {
        //节点被排空/离线后停止认领新任务，在途任务继续收尾；重启注册后自动恢复。
        //本地维护型内置任务（如workerId续期、补偿扫描、插件对账）不依赖集群调度，排空节点仍需继续执行
        if (shouldSkipForNodeState(nodeRegistry.canAcceptJobs(), trigger)) {
            return Optional.empty();
        }
        if (trigger.scheduleMode() == JobScheduleMode.LEADER_ONLY && !leaderService.isLeader()) {
            return Optional.empty();
        }
        // 仅 cron 到点需要漏执行判定；重试/补跑/人工触发的 fireTime 天然在过去
        if (trigger.triggerType() == JobTriggerType.CRON
                && isMisfired(trigger.fireTime(), ClusterUtils.now(), misfireWindowSeconds)) {
            markMisfired(trigger);
            return Optional.empty();
        }
        insertIfAbsent(trigger, JobFireStatus.PENDING);
        var row = findRow(trigger);
        if (row == null) {
            return Optional.empty();
        }
        var attempts = row.getAttempts() == null ? 0 : row.getAttempts();
        if (attempts >= maxAttempts) {
            exhaustRetry(row);
            return Optional.empty();
        }
        var expected = trigger.triggerType() == JobTriggerType.RETRY
                ? JobFireStatus.RETRY.name() : JobFireStatus.PENDING.name();
        var now = ClusterUtils.now();
        var nextAttempt = attempts + 1;
        var nodeId = nodeRegistry.getNodeId();
        var epoch = leaderService.epoch();
        var affected = db.updatable(SysJobFireEntity.class)
                .setColumns(f -> {
                    f.status().set(JobFireStatus.CLAIMED.name());
                    f.nodeId().set(nodeId);
                    f.fencingEpoch().set(epoch);
                    f.claimTime().set(now);
                    f.lockExpireTime().set(now.plusSeconds(claimLeaseSeconds));
                    f.attempts().set(nextAttempt);
                })
                .where(f -> f.id().eq(row.getId()))
                .where(f -> f.status().eq(expected))
                .where(f -> f.attempts().eq(attempts))
                .executeRows();
        if (affected == 0) {
            return Optional.empty();
        }
        return Optional.of(new JobClaim(row.getId(), trigger.jobKey(), trigger.taskId(), trigger.fireTime(),
                trigger.nodeScope(), trigger.scheduleMode(), trigger.triggerType(), nextAttempt, maxAttempts,
                nodeId, epoch));
    }

    @Override
    public void markMisfired(JobTrigger trigger) {
        var existing = findRow(trigger);
        if (existing == null) {
            insertIfAbsent(trigger, JobFireStatus.MISSED);
            return;
        }
        if (!JobFireStatus.PENDING.name().equals(existing.getStatus())) {
            return;
        }
        db.updatable(SysJobFireEntity.class)
                .setColumns(f -> {
                    f.status().set(JobFireStatus.MISSED.name());
                    f.finishTime().set(ClusterUtils.now());
                })
                .where(f -> f.id().eq(existing.getId()))
                .where(f -> f.status().eq(JobFireStatus.PENDING.name()))
                .executeRows();
    }

    @Override
    public void markRunning(JobClaim claim) {
        if (claim.fireId() == null) {
            return;
        }
        db.updatable(SysJobFireEntity.class)
                .setColumns(f -> f.status().set(JobFireStatus.RUNNING.name()))
                .where(f -> f.id().eq(claim.fireId()))
                .where(f -> f.status().eq(JobFireStatus.CLAIMED.name()))
                .where(f -> f.attempts().eq(claim.attempt()))
                .where(f -> f.nodeId().eq(claim.nodeKey()))
                .where(f -> f.fencingEpoch().eq(claim.fencingEpoch()))
                .executeRows();
    }

    @Override
    public void finish(JobClaim claim, boolean success, String error, Long resultRef) {
        if (claim.fireId() == null) {
            return;
        }
        var now = ClusterUtils.now();
        var status = finishStatus(success, claim.attempt(), claim.maxAttempts());
        var nextRetryTime = status == JobFireStatus.RETRY ? now.plusSeconds(backoffSeconds(claim.attempt())) : null;
        var message = success ? "" : truncate(error);
        var affected = db.updatable(SysJobFireEntity.class)
                .setColumns(f -> {
                    f.status().set(status.name());
                    f.error().set(message);
                    f.resultRef().set(resultRef);
                    if (nextRetryTime != null) {
                        f.nextRetryTime().set(nextRetryTime);
                    }
                    if (status != JobFireStatus.RETRY) {
                        f.finishTime().set(now);
                    }
                })
                .where(f -> f.id().eq(claim.fireId()))
                .where(f -> f.attempts().eq(claim.attempt()))
                .where(f -> f.nodeId().eq(claim.nodeKey()))
                .where(f -> f.fencingEpoch().eq(claim.fencingEpoch()))
                .executeRows();
        if (affected == 0) {
            log.debug("任务[{}]的收尾被忽略：认领已被其他节点接管", claim.jobKey());
        }
    }

    @Override
    public void skip(JobClaim claim, String reason) {
        if (claim.fireId() == null) {
            return;
        }
        db.updatable(SysJobFireEntity.class)
                .setColumns(f -> {
                    f.status().set(JobFireStatus.SKIPPED.name());
                    f.error().set(truncate(reason));
                    f.finishTime().set(ClusterUtils.now());
                })
                .where(f -> f.id().eq(claim.fireId()))
                .where(f -> f.attempts().eq(claim.attempt()))
                .where(f -> f.nodeId().eq(claim.nodeKey()))
                .where(f -> f.fencingEpoch().eq(claim.fencingEpoch()))
                .executeRows();
    }

    @Override
    public boolean tryLockRun(String jobKey, String nodeScope) {
        var key = RUN_LOCK_PREFIX + jobKey + ":" + nodeScope;
        var lock = redisson.getLock(key);
        try {
            // 不指定 leaseTime 时由 Redisson watchdog 自动续期，避免长任务执行中锁提前过期
            if (lock.tryLock(0, TimeUnit.SECONDS)) {
                runLocks.put(key, lock);
                return true;
            }
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @Override
    public void unlockRun(String jobKey, String nodeScope) {
        var lock = runLocks.remove(RUN_LOCK_PREFIX + jobKey + ":" + nodeScope);
        if (lock == null) {
            return;
        }
        try {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        } catch (RuntimeException e) {
            log.debug("释放任务运行锁失败：{}", e.getMessage());
        }
    }

    @Override
    public boolean renew(JobClaim claim) {
        if (claim.fireId() == null) {
            return true;
        }
        var now = ClusterUtils.now();
        var affected = db.updatable(SysJobFireEntity.class)
                .setColumns(f -> f.lockExpireTime().set(now.plusSeconds(claimLeaseSeconds)))
                .where(f -> f.id().eq(claim.fireId()))
                .where(f -> f.status().in(List.of(JobFireStatus.CLAIMED.name(), JobFireStatus.RUNNING.name())))
                .where(f -> f.attempts().eq(claim.attempt()))
                .where(f -> f.nodeId().eq(claim.nodeKey()))
                .where(f -> f.fencingEpoch().eq(claim.fencingEpoch()))
                .executeRows();
        return affected > 0;
    }

    @Override
    public long claimLeaseSeconds() {
        return claimLeaseSeconds;
    }

    /**
     * 节点排空/离线时是否跳过认领：本地维护型内置任务豁免，其余任务停止认领
     */
    static boolean shouldSkipForNodeState(boolean canAcceptJobs, JobTrigger trigger) {
        return !canAcceptJobs && !isLocalBuiltin(trigger);
    }

    /**
     * 本地维护型内置任务：任务行不存在、只需在本节点执行（ALL_NODES）且任务名登记在内置表
     */
    static boolean isLocalBuiltin(JobTrigger trigger) {
        return trigger.taskId() == null
                && trigger.scheduleMode() == JobScheduleMode.ALL_NODES
                && JobScheduleModes.isBuiltin(trigger.jobKey());
    }

    static boolean isMisfired(LocalDateTime fireTime, LocalDateTime now, long misfireWindowSeconds) {
        return fireTime.isBefore(now.minusSeconds(misfireWindowSeconds));
    }

    /**
     * 收尾状态：成功 SUCCESS；失败时尝试次数耗尽 FAILED，否则 RETRY
     */
    static JobFireStatus finishStatus(boolean success, int attempt, int maxAttempts) {
        if (success) {
            return JobFireStatus.SUCCESS;
        }
        return attempt >= maxAttempts ? JobFireStatus.FAILED : JobFireStatus.RETRY;
    }

    private void insertIfAbsent(JobTrigger trigger, JobFireStatus status) {
        var entity = new SysJobFireEntity();
        entity.setJobKey(trigger.jobKey());
        entity.setTaskId(trigger.taskId());
        entity.setFireTime(trigger.fireTime());
        entity.setNodeScope(trigger.nodeScope());
        entity.setScheduleMode(trigger.scheduleMode().name());
        entity.setTriggerType(trigger.triggerType().name());
        entity.setStatus(status.name());
        entity.setAttempts(0);
        entity.setMaxAttempts(maxAttempts);
        if (status == JobFireStatus.MISSED) {
            entity.setFinishTime(ClusterUtils.now());
        }
        try {
            db.insertable(entity).executeRows();
        } catch (RuntimeException e) {
            // 唯一键冲突：该计划已由其他节点登记，后续条件更新决定归属
            log.debug("任务[{}]计划已存在：{}", trigger.jobKey(), e.getMessage());
        }
    }

    private SysJobFireEntity findRow(JobTrigger trigger) {
        return db.queryable(SysJobFireEntity.class)
                .where(f -> f.jobKey().eq(trigger.jobKey()))
                .where(f -> f.fireTime().eq(trigger.fireTime()))
                .where(f -> f.nodeScope().eq(trigger.nodeScope()))
                .firstOrNull();
    }

    /**
     * 尝试次数耗尽的重试行收敛为 FAILED，避免扫描器反复派发
     */
    private void exhaustRetry(SysJobFireEntity row) {
        if (!JobFireStatus.RETRY.name().equals(row.getStatus())) {
            return;
        }
        db.updatable(SysJobFireEntity.class)
                .setColumns(f -> {
                    f.status().set(JobFireStatus.FAILED.name());
                    f.finishTime().set(ClusterUtils.now());
                })
                .where(f -> f.id().eq(row.getId()))
                .where(f -> f.status().eq(JobFireStatus.RETRY.name()))
                .executeRows();
    }

    /**
     * 重试退避：10s、20s、40s…上限 60s
     */
    static long backoffSeconds(int attempt) {
        return Math.min(60L, 10L << Math.min(3, Math.max(0, attempt - 1)));
    }

    static String truncate(String error) {
        if (error == null || error.length() <= MAX_ERROR_LENGTH) {
            return error;
        }
        return error.substring(0, MAX_ERROR_LENGTH);
    }
}

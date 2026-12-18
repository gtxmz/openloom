package com.openloom.standalone.job;

import com.openloom.common.constant.ConfigKey;
import com.openloom.core.constant.JobTriggerType;
import com.openloom.core.service.cluster.INodeRegistryService;
import com.openloom.core.service.task.IJobCoordinator;
import com.openloom.core.service.task.JobClaim;
import com.openloom.core.service.task.JobTrigger;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 单机执行协调：恒认领、不落协调表，仅在本地维护并发锁与漏执行窗口判定。
 */
@XSlf4j
@Component
public class StandaloneJobCoordinator implements IJobCoordinator {
    @Inject
    private INodeRegistryService nodeRegistry;

    /**
     * 正在运行的任务标识（jobKey:nodeScope）
     */
    private final Set<String> running = ConcurrentHashMap.newKeySet();

    private long misfireWindowSeconds;
    private int maxAttempts;

    @Init
    public void init() {
        misfireWindowSeconds = Solon.cfg().getLong(ConfigKey.JOB_MISFIRE_WINDOW_SECONDS, 60L);
        maxAttempts = Solon.cfg().getInt(ConfigKey.JOB_MAX_ATTEMPTS, 3);
    }

    @Override
    public Optional<JobClaim> claim(JobTrigger trigger) {
        // 仅 cron 到点需要漏执行判定；人工触发/补跑的 fireTime 天然就是当前时刻
        if (trigger.triggerType() == JobTriggerType.CRON && isMisfired(trigger.fireTime())) {
            log.debug("任务[{}]在 {} 的计划已超出漏执行窗口，跳过", trigger.jobKey(), trigger.fireTime());
            return Optional.empty();
        }
        return Optional.of(new JobClaim(null, trigger.jobKey(), trigger.taskId(), trigger.fireTime(),
                trigger.nodeScope(), trigger.scheduleMode(), trigger.triggerType(), 1, maxAttempts,
                nodeRegistry.getNodeId(), 0L));
    }

    @Override
    public void markMisfired(JobTrigger trigger) {
        // 单机不落协调表，漏执行只表现为跳过
    }

    @Override
    public void markRunning(JobClaim claim) {
        // 单机没有协调行需要记录执行态
    }

    @Override
    public void finish(JobClaim claim, boolean success, String error, Long resultRef) {
        // 单机没有协调行需要收尾
    }

    @Override
    public void skip(JobClaim claim, String reason) {
        // 单机没有协调行需要收尾
    }

    @Override
    public boolean tryLockRun(String jobKey, String nodeScope) {
        return running.add(jobKey + ":" + nodeScope);
    }

    @Override
    public void unlockRun(String jobKey, String nodeScope) {
        running.remove(jobKey + ":" + nodeScope);
    }

    @Override
    public boolean renew(JobClaim claim) {
        //单机不落协调表，没有租约需要续期
        return true;
    }

    @Override
    public long claimLeaseSeconds() {
        //单机无租约回收，返回极大值避免调用方派生续租间隔
        return Long.MAX_VALUE / 1000;
    }

    private boolean isMisfired(LocalDateTime fireTime) {
        return fireTime.isBefore(LocalDateTime.now().minusSeconds(misfireWindowSeconds));
    }
}

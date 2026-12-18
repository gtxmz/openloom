package com.openloom.cluster.job;

import com.openloom.core.constant.JobFireStatus;
import com.openloom.core.constant.JobName;
import com.openloom.core.constant.JobScheduleMode;
import com.openloom.core.constant.JobTriggerType;
import com.openloom.core.service.task.JobClaim;
import com.openloom.core.service.task.JobTrigger;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 集群任务协调的关键判定规则钉子：排空节点对本地维护型内置任务的豁免（H4）、
 * 漏执行窗口边界、收尾状态与退避计算、错误信息截断、认领凭证的任期字段。
 */
class DistributedJobCoordinatorTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 15, 10, 0, 0);
    private static final LocalDateTime FIRE_TIME = LocalDateTime.of(2026, 12, 15, 9, 59, 0);

    private static JobTrigger trigger(String jobKey, Long taskId, JobScheduleMode mode, String nodeScope) {
        return new JobTrigger(jobKey, taskId, FIRE_TIME, mode, JobTriggerType.CRON, nodeScope);
    }

    // ===================== H4 排空豁免 =====================

    @Test
    void builtinAllNodesTaskIsLocalBuiltin() {
        var local = trigger(JobName.JOB_MISFIRE_SCAN, null, JobScheduleMode.ALL_NODES, "node-a");
        assertTrue(DistributedJobCoordinator.isLocalBuiltin(local));
    }

    @Test
    void userTaskIsNotLocalBuiltin() {
        var user = trigger("我的任务", 1L, JobScheduleMode.ALL_NODES, "node-a");
        assertFalse(DistributedJobCoordinator.isLocalBuiltin(user));
    }

    @Test
    void builtinTaskWithTaskIdIsNotLocalBuiltin() {
        var builtinWithId = trigger(JobName.JOB_MISFIRE_SCAN, 5L, JobScheduleMode.ALL_NODES, "node-a");
        assertFalse(DistributedJobCoordinator.isLocalBuiltin(builtinWithId));
    }

    @Test
    void builtinLeaderOnlyTaskIsNotLocalBuiltin() {
        //DAILY_CLEANUP 属全局数据维护型，排空节点不认领
        var leaderOnly = trigger(JobName.DAILY_CLEANUP, null, JobScheduleMode.LEADER_ONLY, "*");
        assertFalse(DistributedJobCoordinator.isLocalBuiltin(leaderOnly));
        assertTrue(DistributedJobCoordinator.shouldSkipForNodeState(false, leaderOnly));
    }

    @Test
    void drainingNodeSkipsUserTaskButKeepsLocalBuiltin() {
        var user = trigger("我的任务", 1L, JobScheduleMode.ALL_NODES, "node-a");
        assertTrue(DistributedJobCoordinator.shouldSkipForNodeState(false, user));
        var local = trigger(JobName.MONITOR_COLLECT, null, JobScheduleMode.ALL_NODES, "node-a");
        assertFalse(DistributedJobCoordinator.shouldSkipForNodeState(false, local));
    }

    @Test
    void acceptingNodeNeverSkips() {
        var user = trigger("我的任务", 1L, JobScheduleMode.CLUSTER_SINGLE, "*");
        assertFalse(DistributedJobCoordinator.shouldSkipForNodeState(true, user));
    }

    // ===================== 漏执行窗口 =====================

    @Test
    void misfireWindowBoundary() {
        //窗口 60 秒：严格早于 now-60s 才算漏执行，恰好等于边界不算
        assertTrue(DistributedJobCoordinator.isMisfired(NOW.minusSeconds(61), NOW, 60));
        assertFalse(DistributedJobCoordinator.isMisfired(NOW.minusSeconds(60), NOW, 60));
        assertFalse(DistributedJobCoordinator.isMisfired(NOW.minusSeconds(59), NOW, 60));
        assertFalse(DistributedJobCoordinator.isMisfired(NOW, NOW, 60));
    }

    // ===================== 收尾状态与退避 =====================

    @Test
    void finishStatusDecidesSuccessRetryOrFailed() {
        assertEquals(JobFireStatus.SUCCESS, DistributedJobCoordinator.finishStatus(true, 1, 3));
        //中途成功即使超出尝试次数也按成功处理
        assertEquals(JobFireStatus.SUCCESS, DistributedJobCoordinator.finishStatus(true, 3, 3));
        assertEquals(JobFireStatus.RETRY, DistributedJobCoordinator.finishStatus(false, 1, 3));
        assertEquals(JobFireStatus.RETRY, DistributedJobCoordinator.finishStatus(false, 2, 3));
        //尝试次数耗尽收敛为 FAILED，避免扫描器反复派发
        assertEquals(JobFireStatus.FAILED, DistributedJobCoordinator.finishStatus(false, 3, 3));
        assertEquals(JobFireStatus.FAILED, DistributedJobCoordinator.finishStatus(false, 4, 3));
    }

    @Test
    void backoffGrowsAndCapsAtSixtySeconds() {
        assertEquals(10L, DistributedJobCoordinator.backoffSeconds(1));
        assertEquals(20L, DistributedJobCoordinator.backoffSeconds(2));
        assertEquals(40L, DistributedJobCoordinator.backoffSeconds(3));
        assertEquals(60L, DistributedJobCoordinator.backoffSeconds(4));
        assertEquals(60L, DistributedJobCoordinator.backoffSeconds(10));
        assertEquals(10L, DistributedJobCoordinator.backoffSeconds(0));
    }

    @Test
    void errorMessageIsTruncatedAtTwoThousandChars() {
        assertNull(DistributedJobCoordinator.truncate(null));
        var shortMsg = "执行失败";
        assertEquals(shortMsg, DistributedJobCoordinator.truncate(shortMsg));
        var exact = "x".repeat(2000);
        assertEquals(exact, DistributedJobCoordinator.truncate(exact));
        var longer = "y".repeat(2001);
        var truncated = DistributedJobCoordinator.truncate(longer);
        assertEquals(2000, truncated.length());
        assertEquals(longer.substring(0, 2000), truncated);
    }

    // ===================== 认领凭证任期 =====================

    @Test
    void claimCarriesFencingEpoch() {
        var claim = new JobClaim(1L, "job-a", 2L, FIRE_TIME, "node-a",
                JobScheduleMode.ALL_NODES, JobTriggerType.CRON, 1, 3, "node-a", 7L);
        assertEquals(7L, claim.fencingEpoch());
        assertEquals(1, claim.attempt());
        assertEquals(3, claim.maxAttempts());
    }
}

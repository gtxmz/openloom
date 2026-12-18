package com.openloom.cluster.job;

import com.openloom.cluster.ClusterTestSupport;
import com.openloom.cluster.ClusterTestSupport.FakeDb;
import com.openloom.core.constant.JobFireStatus;
import com.openloom.core.constant.JobName;
import com.openloom.core.constant.JobScheduleMode;
import com.openloom.core.constant.JobTriggerType;
import com.openloom.core.domain.cluster.SysJobFireEntity;
import com.openloom.core.service.cluster.ILeaderService;
import com.openloom.core.service.cluster.INodeRegistryService;
import com.openloom.core.service.task.JobClaim;
import com.openloom.core.service.task.JobTrigger;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static com.openloom.cluster.ClusterTestSupport.callArg;
import static com.openloom.cluster.ClusterTestSupport.called;
import static com.openloom.cluster.ClusterTestSupport.defaultValue;
import static com.openloom.cluster.ClusterTestSupport.proxy;
import static com.openloom.cluster.ClusterTestSupport.setField;
import static com.openloom.cluster.ClusterTestSupport.setTo;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 集群任务协调行为级验证：并发认领互斥、排空节点豁免（H4）、尝试耗尽收敛、
 * 收尾状态落库与 fencing 条件（L1）、续租边界及跳过/运行标记。
 */
class DistributedJobCoordinatorBehaviorTest {

    private static DistributedJobCoordinator coordinator(FakeDb db, boolean canAccept, boolean leader, long epoch) {
        var c = ClusterTestSupport.allocate(DistributedJobCoordinator.class);
        setField(c, "db", db.proxy);
        setField(c, "nodeRegistry", proxy(INodeRegistryService.class, (p, m, a) -> switch (m.getName()) {
            case "canAcceptJobs" -> canAccept;
            case "getNodeId" -> "node-a";
            case "listNodes" -> List.of();
            default -> defaultValue(m);
        }));
        setField(c, "leaderService", proxy(ILeaderService.class, (p, m, a) -> switch (m.getName()) {
            case "isLeader" -> leader;
            case "epoch" -> epoch;
            default -> defaultValue(m);
        }));
        setField(c, "misfireWindowSeconds", 60L);
        setField(c, "maxAttempts", 3);
        setField(c, "claimLeaseSeconds", 600L);
        return c;
    }

    private static SysJobFireEntity row(long id, String status, int attempts) {
        var row = new SysJobFireEntity();
        row.setId(id);
        row.setJobKey("job-a");
        row.setFireTime(LocalDateTime.now());
        row.setNodeScope("node-a");
        row.setScheduleMode(JobScheduleMode.ALL_NODES.name());
        row.setStatus(status);
        row.setAttempts(attempts);
        row.setMaxAttempts(3);
        return row;
    }

    private static JobTrigger trigger(String jobKey, Long taskId, JobScheduleMode mode, JobTriggerType type) {
        return new JobTrigger(jobKey, taskId, LocalDateTime.now(), mode, type, "node-a");
    }

    private static JobClaim claim(long fireId, int attempt, int maxAttempts) {
        return new JobClaim(fireId, "job-a", 1L, LocalDateTime.now(), "node-a",
                JobScheduleMode.ALL_NODES, JobTriggerType.CRON, attempt, maxAttempts, "node-a", 7L);
    }

    @Test
    void concurrentClaimAllowsOnlyOneWinner() throws Exception {
        var db = new FakeDb();
        var row = row(1L, JobFireStatus.PENDING.name(), 0);
        db.firstOrNull = _ -> row;
        var claimed = new AtomicInteger();
        db.affected = () -> claimed.compareAndSet(0, 1) ? 1L : 0L;
        var coordinator = coordinator(db, true, true, 7L);
        var trigger = trigger("job-a", 1L, JobScheduleMode.ALL_NODES, JobTriggerType.CRON);

        var start = new CountDownLatch(1);
        var results = Collections.synchronizedList(new ArrayList<Optional<JobClaim>>());
        var threads = new Thread[2];
        for (int i = 0; i < threads.length; i++) {
            threads[i] = new Thread(() -> {
                try {
                    start.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                results.add(coordinator.claim(trigger));
            });
            threads[i].start();
        }
        start.countDown();
        for (var thread : threads) {
            thread.join(5000);
        }

        assertEquals(2, results.size());
        assertEquals(1, results.stream().filter(Optional::isPresent).count(), "并发认领只能有一个成功");
        assertEquals(2, db.updates.size(), "两个节点都发起了条件更新");
        var winner = results.stream().flatMap(Optional::stream).findFirst().orElseThrow();
        assertEquals(1, winner.attempt());
        assertEquals("node-a", winner.nodeKey());
        assertEquals(7L, winner.fencingEpoch());
        assertEquals(2, db.inserts.size(), "内存桩不模拟唯一键冲突，两端都会尝试登记触发计划");
    }

    @Test
    void exhaustedRetryRowIsConvergedToFailed() {
        var db = new FakeDb();
        db.firstOrNull = _ -> row(9L, JobFireStatus.RETRY.name(), 3);
        var coordinator = coordinator(db, true, true, 7L);

        var result = coordinator.claim(trigger("job-a", 1L, JobScheduleMode.ALL_NODES, JobTriggerType.CRON));

        assertTrue(result.isEmpty());
        assertEquals(1, db.updates.size());
        var calls = db.updates.get(0).calls;
        assertTrue(setTo(calls, "status", JobFireStatus.FAILED.name()));
        assertTrue(called(calls, "finishTime", "set"));
        assertEquals(9L, callArg(calls, "id", "eq").orElse(null));
    }

    @Test
    void drainingNodeStillClaimsLocalBuiltinTasks() {
        var db = new FakeDb();
        db.firstOrNull = _ -> row(1L, JobFireStatus.PENDING.name(), 0);
        var coordinator = coordinator(db, false, true, 7L);

        var builtin = coordinator.claim(trigger(JobName.MONITOR_COLLECT, null, JobScheduleMode.ALL_NODES, JobTriggerType.CRON));
        assertTrue(builtin.isPresent(), "排空节点仍需执行本地维护型内置任务");
    }

    @Test
    void drainingNodeSkipsUserTaskAndLeaderOnlyTask() {
        var db = new FakeDb();
        db.firstOrNull = _ -> row(1L, JobFireStatus.PENDING.name(), 0);
        var coordinator = coordinator(db, false, true, 7L);

        assertTrue(coordinator.claim(trigger("我的任务", 1L, JobScheduleMode.ALL_NODES, JobTriggerType.CRON)).isEmpty());
        assertTrue(coordinator.claim(trigger(JobName.DAILY_CLEANUP, null, JobScheduleMode.LEADER_ONLY, JobTriggerType.CRON)).isEmpty());
        assertEquals(0, db.queryCalls.get(), "被跳过的认领不访问数据库");
        assertEquals(0, db.updatableCalls.get());
    }

    @Test
    void finishWritesSuccessStatusAndFencingConditions() {
        var db = new FakeDb();
        var coordinator = coordinator(db, true, true, 7L);

        coordinator.finish(claim(10L, 1, 3), true, "不应写入的错误", 55L);

        assertEquals(1, db.updates.size());
        var calls = db.updates.get(0).calls;
        assertTrue(setTo(calls, "status", JobFireStatus.SUCCESS.name()));
        assertTrue(setTo(calls, "error", ""));
        assertTrue(setTo(calls, "resultRef", 55L));
        assertTrue(called(calls, "finishTime", "set"));
        assertFalse(called(calls, "nextRetryTime", "set"));
        assertEquals(10L, callArg(calls, "id", "eq").orElse(null));
        assertEquals(1, callArg(calls, "attempts", "eq").orElse(null));
        assertEquals("node-a", callArg(calls, "nodeId", "eq").orElse(null));
        assertEquals(7L, callArg(calls, "fencingEpoch", "eq").orElse(null));
    }

    @Test
    void finishFailureBeforeMaxAttemptsSchedulesRetryWithoutFinishTime() {
        var db = new FakeDb();
        var coordinator = coordinator(db, true, true, 7L);

        coordinator.finish(claim(10L, 1, 3), false, "执行出错", null);

        var calls = db.updates.get(0).calls;
        assertTrue(setTo(calls, "status", JobFireStatus.RETRY.name()));
        assertTrue(setTo(calls, "error", "执行出错"));
        assertTrue(called(calls, "nextRetryTime", "set"));
        assertFalse(called(calls, "finishTime", "set"));
    }

    @Test
    void finishFailureAtMaxAttemptsMarksFailedWithFinishTime() {
        var db = new FakeDb();
        var coordinator = coordinator(db, true, true, 7L);

        coordinator.finish(claim(10L, 3, 3), false, "最终失败", null);

        var calls = db.updates.get(0).calls;
        assertTrue(setTo(calls, "status", JobFireStatus.FAILED.name()));
        assertTrue(called(calls, "finishTime", "set"));
        assertFalse(called(calls, "nextRetryTime", "set"));
    }

    @Test
    void finishWithNoAffectedRowDoesNotThrow() {
        var db = new FakeDb();
        db.affected = () -> 0L;
        var coordinator = coordinator(db, true, true, 7L);

        assertDoesNotThrow(() -> coordinator.finish(claim(10L, 1, 3), true, null, 1L));
    }

    @Test
    void renewWithoutFireIdReturnsTrueWithoutDatabaseAccess() {
        var db = new FakeDb();
        var coordinator = coordinator(db, true, true, 7L);

        JobClaim claim = new JobClaim(null, "job-a", null, LocalDateTime.now(), "node-a",
                JobScheduleMode.ALL_NODES, JobTriggerType.CRON, 1, 3, "node-a", 7L);
        assertTrue(coordinator.renew(claim));
        assertEquals(0, db.updatableCalls.get());
    }

    @Test
    void renewReturnsFalseWhenClaimLost() {
        var db = new FakeDb();
        db.affected = () -> 0L;
        var coordinator = coordinator(db, true, true, 7L);

        assertFalse(coordinator.renew(claim(10L, 1, 3)));
        assertEquals(1, db.updates.size());
    }

    @Test
    void renewUpdatesLeaseWithStatusInClaimedOrRunningAndFencing() {
        var db = new FakeDb();
        db.affected = () -> 1L;
        var coordinator = coordinator(db, true, true, 7L);

        assertTrue(coordinator.renew(claim(10L, 2, 3)));
        var run = db.updates.get(0);
        assertTrue(called(run.calls, "lockExpireTime", "set"));
        @SuppressWarnings("unchecked")
        var statuses = (List<String>) callArg(run.calls, "status", "in").orElseThrow();
        assertTrue(statuses.contains(JobFireStatus.CLAIMED.name()));
        assertTrue(statuses.contains(JobFireStatus.RUNNING.name()));
        assertEquals(2, callArg(run.calls, "attempts", "eq").orElse(null));
        assertEquals("node-a", callArg(run.calls, "nodeId", "eq").orElse(null));
        assertEquals(7L, callArg(run.calls, "fencingEpoch", "eq").orElse(null));
    }

    @Test
    void markRunningSetsStatusWithFencingConditions() {
        var db = new FakeDb();
        var coordinator = coordinator(db, true, true, 7L);

        coordinator.markRunning(claim(10L, 1, 3));

        var calls = db.updates.get(0).calls;
        assertTrue(setTo(calls, "status", JobFireStatus.RUNNING.name()));
        assertEquals(JobFireStatus.CLAIMED.name(), callArg(calls, "status", "eq").orElse(null));
        assertEquals(10L, callArg(calls, "id", "eq").orElse(null));
        assertEquals(1, callArg(calls, "attempts", "eq").orElse(null));
        assertEquals("node-a", callArg(calls, "nodeId", "eq").orElse(null));
        assertEquals(7L, callArg(calls, "fencingEpoch", "eq").orElse(null));
    }

    @Test
    void skipWritesSkippedStatusErrorAndFencingConditions() {
        var db = new FakeDb();
        var coordinator = coordinator(db, true, true, 7L);

        coordinator.skip(claim(10L, 1, 3), "任务已禁用");

        var calls = db.updates.get(0).calls;
        assertTrue(setTo(calls, "status", JobFireStatus.SKIPPED.name()));
        assertTrue(setTo(calls, "error", "任务已禁用"));
        assertTrue(called(calls, "finishTime", "set"));
        assertEquals(7L, callArg(calls, "fencingEpoch", "eq").orElse(null));
    }

    @Test
    void markRunningAndSkipIgnoreNullFireId() {
        var db = new FakeDb();
        var coordinator = coordinator(db, true, true, 7L);
        JobClaim claim = new JobClaim(null, "job-a", null, LocalDateTime.now(), "node-a",
                JobScheduleMode.ALL_NODES, JobTriggerType.CRON, 1, 3, "node-a", 7L);

        coordinator.markRunning(claim);
        coordinator.skip(claim, "无行");
        coordinator.finish(claim, true, null, null);

        assertEquals(0, db.updatableCalls.get());
        assertNotNull(claim);
    }
}

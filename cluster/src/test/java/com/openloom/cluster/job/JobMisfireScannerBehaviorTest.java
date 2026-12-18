package com.openloom.cluster.job;

import com.openloom.cluster.ClusterTestSupport;
import com.openloom.cluster.ClusterTestSupport.FakeDb;
import com.openloom.core.constant.JobFireStatus;
import com.openloom.core.constant.JobName;
import com.openloom.core.constant.JobScheduleMode;
import com.openloom.core.domain.cluster.NodeInfo;
import com.openloom.core.domain.cluster.NodeRole;
import com.openloom.core.domain.cluster.NodeStatus;
import com.openloom.core.domain.cluster.SysJobFireEntity;
import com.openloom.core.service.cluster.ILeaderService;
import com.openloom.core.service.cluster.INodeRegistryService;
import com.openloom.core.service.task.ITaskService;
import com.openloom.core.utils.TaskUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.noear.solon.core.handle.Context;
import org.noear.solon.scheduling.ScheduledAnno;
import org.noear.solon.scheduling.scheduled.JobHolder;
import org.noear.solon.scheduling.scheduled.manager.IJobManager;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static com.openloom.cluster.ClusterTestSupport.callArg;
import static com.openloom.cluster.ClusterTestSupport.called;
import static com.openloom.cluster.ClusterTestSupport.defaultValue;
import static com.openloom.cluster.ClusterTestSupport.invoke;
import static com.openloom.cluster.ClusterTestSupport.proxy;
import static com.openloom.cluster.ClusterTestSupport.setAction;
import static com.openloom.cluster.ClusterTestSupport.setField;
import static com.openloom.cluster.ClusterTestSupport.setTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 补偿扫描行为级验证：失联认领回收（转入重试/失败、清空认领节点）、到期重试派发（原节点下线收敛、任务下线收敛、
 * 存活节点异步派发、LEADER_ONLY 非主节点跳过）与补登记计划（窗口外 MISSED、窗口内 PENDING 并派发）。
 */
class JobMisfireScannerBehaviorTest {

    @AfterEach
    void clearTaskContext() {
        TaskUtils.clear();
    }

    private static NodeInfo node(String id) {
        var now = LocalDateTime.now();
        return new NodeInfo(id, "10.0.0.1", 8080, "http://10.0.0.1:8080", NodeRole.FOLLOWER, 1L,
                NodeStatus.ONLINE, now, now, "1.0.0");
    }

    private static JobMisfireScanner scanner(FakeDb db, boolean leader, List<String> aliveNodeIds,
                                             IJobManager jobManager, ITaskService taskService) {
        var scanner = ClusterTestSupport.allocate(JobMisfireScanner.class);
        setField(scanner, "db", db.proxy);
        setField(scanner, "nodeRegistry", proxy(INodeRegistryService.class, (p, m, a) -> switch (m.getName()) {
            case "getNodeId" -> "node-a";
            case "listNodes" -> aliveNodeIds.stream().map(JobMisfireScannerBehaviorTest::node).toList();
            default -> defaultValue(m);
        }));
        setField(scanner, "leaderService", proxy(ILeaderService.class, (p, m, a) -> switch (m.getName()) {
            case "isLeader" -> leader;
            default -> defaultValue(m);
        }));
        setField(scanner, "taskService", taskService);
        setField(scanner, "jobManager", jobManager);
        setField(scanner, "misfireWindowSeconds", 60L);
        setField(scanner, "maxAttempts", 3);
        return scanner;
    }

    private static SysJobFireEntity fireRow(long id, String status, int attempts, int maxAttempts,
                                            String mode, String scope, String jobKey, LocalDateTime fireTime) {
        var row = new SysJobFireEntity();
        row.setId(id);
        row.setJobKey(jobKey);
        row.setFireTime(fireTime);
        row.setNodeScope(scope);
        row.setScheduleMode(mode);
        row.setStatus(status);
        row.setAttempts(attempts);
        row.setMaxAttempts(maxAttempts);
        row.setNodeId("old-node");
        row.setNextRetryTime(LocalDateTime.now().minusSeconds(1));
        return row;
    }

    private static ITaskService nullTaskService() {
        return proxy(ITaskService.class, (p, m, a) -> defaultValue(m));
    }

    private static IJobManager emptyJobManager() {
        return proxy(IJobManager.class, (p, m, a) -> switch (m.getName()) {
            case "jobGetAll" -> Map.of();
            default -> defaultValue(m);
        });
    }

    @Test
    void reclaimExpiredClaimWithRemainingAttemptsTurnsIntoRetry() {
        var db = new FakeDb();
        db.toList = _ -> List.of(fireRow(1L, JobFireStatus.RUNNING.name(), 1, 3,
                JobScheduleMode.ALL_NODES.name(), "node-a", "job-a", LocalDateTime.now()));
        var scanner = scanner(db, true, List.of("node-a"), emptyJobManager(), nullTaskService());

        invoke(scanner, "reclaimExpiredClaims", new Class<?>[0]);

        assertEquals(1, db.updates.size());
        var calls = db.updates.get(0).calls;
        assertTrue(setTo(calls, "status", JobFireStatus.RETRY.name()));
        assertTrue(setAction(calls, "nodeId", "setNull"), "回收时必须清空原认领节点（fencing）");
        assertTrue(setTo(calls, "error", "认领租约到期，执行节点失联"));
        assertTrue(called(calls, "nextRetryTime", "set"));
        assertFalse(called(calls, "finishTime", "set"));
    }

    @Test
    void reclaimExpiredClaimAtMaxAttemptsTurnsIntoFailed() {
        var db = new FakeDb();
        db.toList = _ -> List.of(fireRow(2L, JobFireStatus.CLAIMED.name(), 3, 3,
                JobScheduleMode.ALL_NODES.name(), "node-a", "job-a", LocalDateTime.now()));
        var scanner = scanner(db, true, List.of("node-a"), emptyJobManager(), nullTaskService());

        invoke(scanner, "reclaimExpiredClaims", new Class<?>[0]);

        var calls = db.updates.get(0).calls;
        assertTrue(setTo(calls, "status", JobFireStatus.FAILED.name()));
        assertTrue(setAction(calls, "nodeId", "setNull"));
        assertTrue(called(calls, "finishTime", "set"));
        assertFalse(called(calls, "nextRetryTime", "set"));
    }

    @Test
    void retryOwnedByOfflineNodeIsTerminatedAsFailed() {
        var db = new FakeDb();
        var row = fireRow(3L, JobFireStatus.RETRY.name(), 1, 3,
                JobScheduleMode.ALL_NODES.name(), "node-gone", "job-a", LocalDateTime.now());
        db.toList = _ -> List.of(row);
        var scanner = scanner(db, true, List.of("node-a"), emptyJobManager(), nullTaskService());

        invoke(scanner, "dispatchDueRetries", new Class<?>[0]);

        assertEquals(1, db.updates.size());
        var calls = db.updates.get(0).calls;
        assertTrue(setTo(calls, "status", JobFireStatus.FAILED.name()));
        assertTrue(setTo(calls, "error", "原认领节点已下线，重试终止"));
        assertTrue(called(calls, "finishTime", "set"));
    }

    @Test
    void retryForOfflineTaskIsTerminatedAsFailed() {
        var db = new FakeDb();
        var row = fireRow(4L, JobFireStatus.RETRY.name(), 1, 3,
                JobScheduleMode.ALL_NODES.name(), "node-a", "job-gone", LocalDateTime.now());
        db.toList = _ -> List.of(row);
        var jobManager = proxy(IJobManager.class, (p, m, a) -> switch (m.getName()) {
            case "jobGetAll" -> Map.of();
            case "jobGet" -> null;
            default -> defaultValue(m);
        });
        var scanner = scanner(db, true, List.of("node-a"), jobManager, nullTaskService());

        invoke(scanner, "dispatchDueRetries", new Class<?>[0]);

        assertEquals(1, db.updates.size());
        var calls = db.updates.get(0).calls;
        assertTrue(setTo(calls, "status", JobFireStatus.FAILED.name()));
        assertTrue(setTo(calls, "error", "任务已下线，重试终止"));
        assertTrue(called(calls, "finishTime", "set"));
    }

    @Test
    void dueRetryWithAliveHolderIsDispatchedAsynchronouslyWithoutDbUpdate() throws Exception {
        var db = new FakeDb();
        var fireTime = LocalDateTime.of(2026, 12, 15, 10, 0, 0);
        var row = fireRow(5L, JobFireStatus.RETRY.name(), 1, 3,
                JobScheduleMode.ALL_NODES.name(), "node-a", "job-a", fireTime);
        db.toList = _ -> List.of(row);
        var holder = new CountingHolder("job-a");
        var jobManager = proxy(IJobManager.class, (p, m, a) -> switch (m.getName()) {
            case "jobGetAll" -> Map.of();
            case "jobGet" -> holder;
            default -> defaultValue(m);
        });
        var scanner = scanner(db, true, List.of("node-a"), jobManager, nullTaskService());

        invoke(scanner, "dispatchDueRetries", new Class<?>[0]);

        assertTrue(holder.latch.await(5, TimeUnit.SECONDS), "到期重试应被异步派发");
        assertEquals(fireTime, holder.overrideFireTime);
        assertEquals("RETRY", holder.triggerType);
        assertEquals(0, db.updates.size());
    }

    @Test
    void leaderOnlyRetryIsSkippedOnNonLeader() {
        var db = new FakeDb();
        var row = fireRow(6L, JobFireStatus.RETRY.name(), 1, 3,
                JobScheduleMode.LEADER_ONLY.name(), "*", "job-a", LocalDateTime.now());
        db.toList = _ -> List.of(row);
        var jobGetCalls = new AtomicInteger();
        var jobManager = proxy(IJobManager.class, (p, m, a) -> switch (m.getName()) {
            case "jobGetAll" -> Map.of();
            case "jobGet" -> {
                jobGetCalls.incrementAndGet();
                yield null;
            }
            default -> defaultValue(m);
        });
        var scanner = scanner(db, false, List.of("node-a"), jobManager, nullTaskService());

        invoke(scanner, "dispatchDueRetries", new Class<?>[0]);

        assertEquals(0, db.updates.size());
        assertEquals(0, jobGetCalls.get());
    }

    @Test
    void refillPlansInsertsMissedRowForOldCronWithoutDispatch() {
        var db = new FakeDb();
        var scheduled = new ScheduledAnno().name("job-old").cron("0 0 0 1 1 ? *").zone("Asia/Shanghai").enable(true);
        var oldHolder = new CountingHolder("job-old", scheduled);
        var jobManager = proxy(IJobManager.class, (p, m, a) -> switch (m.getName()) {
            case "jobGetAll" -> Map.of("job-old", oldHolder);
            default -> defaultValue(m);
        });
        var scanner = scanner(db, true, List.of("node-a"), jobManager, nullTaskService());

        invoke(scanner, "refillPlans", new Class<?>[0]);

        assertEquals(1, db.inserts.size());
        var inserted = (SysJobFireEntity) db.inserts.get(0);
        assertEquals(JobFireStatus.MISSED.name(), inserted.getStatus());
        assertEquals("job-old", inserted.getJobKey());
        assertNotNull(inserted.getFinishTime());
        assertNull(oldHolder.overrideFireTime, "MISSED 不应派发执行");
        assertEquals(1, oldHolder.latch.getCount());
    }

    @Test
    void refillPlansInsertsPendingRowAndDispatchesForRecentCron() throws Exception {
        var db = new FakeDb();
        var scheduled = new ScheduledAnno().name(JobName.MONITOR_COLLECT).cron("* * * * * ? *").zone("Asia/Shanghai").enable(true);
        var holder = new CountingHolder(JobName.MONITOR_COLLECT, scheduled);
        var jobManager = proxy(IJobManager.class, (p, m, a) -> switch (m.getName()) {
            case "jobGetAll" -> Map.of(JobName.MONITOR_COLLECT, holder);
            default -> defaultValue(m);
        });
        var scanner = scanner(db, true, List.of("node-a"), jobManager, nullTaskService());

        invoke(scanner, "refillPlans", new Class<?>[0]);

        assertEquals(1, db.inserts.size());
        var inserted = (SysJobFireEntity) db.inserts.get(0);
        assertEquals(JobFireStatus.PENDING.name(), inserted.getStatus());
        assertNull(inserted.getFinishTime());
        assertEquals("node-a", inserted.getNodeScope());
        assertTrue(holder.latch.await(5, TimeUnit.SECONDS), "窗口内补登记应派发执行");
        assertEquals("CRON", holder.triggerType);
    }

    /**
     * 记录派发上下文的调度体桩
     */
    private static final class CountingHolder extends JobHolder {
        final CountDownLatch latch = new CountDownLatch(1);
        volatile LocalDateTime overrideFireTime;
        volatile String triggerType;

        CountingHolder(String name) {
            this(name, new ScheduledAnno().name(name).cron("0 0 * * * ? *").zone("Asia/Shanghai").enable(true));
        }

        CountingHolder(String name, ScheduledAnno scheduled) {
            super(null, name, scheduled, null);
        }

        @Override
        public void handle(Context ctx) {
            overrideFireTime = TaskUtils.getFireTimeOverride();
            triggerType = TaskUtils.getTriggerType();
            latch.countDown();
        }
    }

    @Test
    void refillPlansSkipsScannerSelfAndLeaderOnlyOnFollower() {
        var db = new FakeDb();
        var scheduled = new ScheduledAnno().name("job-x").cron("* * * * * ? *").zone("Asia/Shanghai").enable(true);
        var leaderOnlyHolder = new CountingHolder(JobName.DAILY_CLEANUP, scheduled);
        var scannerSelf = new CountingHolder(JobName.JOB_MISFIRE_SCAN, scheduled);
        var jobManager = proxy(IJobManager.class, (p, m, a) -> switch (m.getName()) {
            case "jobGetAll" -> Map.of(
                    JobName.JOB_MISFIRE_SCAN, scannerSelf,
                    JobName.DAILY_CLEANUP, leaderOnlyHolder);
            default -> defaultValue(m);
        });
        var taskService = proxy(ITaskService.class, (p, m, a) -> {
            if ("getTask".equals(m.getName()) && "任务".equals(m.getReturnType().getSimpleName())) {
                return null;
            }
            return defaultValue(m);
        });
        var scanner = scanner(db, false, List.of("node-a"), jobManager, taskService);

        invoke(scanner, "refillPlans", new Class<?>[0]);

        assertEquals(0, db.inserts.size(), "扫描任务自身与非主节点的 LEADER_ONLY 不应补登记");
    }
}

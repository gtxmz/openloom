package com.openloom.core.service.impl.task;

import com.openloom.common.constant.ConfigKey;
import com.openloom.core.constant.JobName;
import com.openloom.core.constant.JobScheduleMode;
import com.openloom.core.service.task.JobScheduleModes;
import org.junit.jupiter.api.Test;
import org.noear.solon.scheduling.ScheduledAnno;
import org.noear.solon.scheduling.annotation.Scheduled;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 定时任务期望态对账（H3）判定规则钉子：本地调度与期望态差异判定、对账内置任务的调度语义、
 * 定时任务触发记录保留天数配置键。
 */
class TaskReconcileTest {
    private static final String CRON_A = "0 0/5 * * * ? *";
    private static final String CRON_B = "0 0/10 * * * ? *";
    private static final String ZONE = "Asia/Shanghai";

    private static Scheduled scheduled(String cron, String zone) {
        return new ScheduledAnno().name("test-task").cron(cron).zone(zone).enable(true);
    }

    @Test
    void missingScheduleNeedsResync() {
        assertTrue(TaskService.scheduleNeedsResync(null, CRON_A, ZONE));
    }

    @Test
    void sameCronAndZoneNeedsNoResync() {
        assertFalse(TaskService.scheduleNeedsResync(scheduled(CRON_A, ZONE), CRON_A, ZONE));
    }

    @Test
    void changedCronOrZoneNeedsResync() {
        assertTrue(TaskService.scheduleNeedsResync(scheduled(CRON_A, ZONE), CRON_B, ZONE));
        assertTrue(TaskService.scheduleNeedsResync(scheduled(CRON_A, ZONE), CRON_A, "UTC"));
        assertTrue(TaskService.scheduleNeedsResync(scheduled(CRON_A, null), CRON_A, ZONE));
    }

    @Test
    void reconcileJobIsBuiltinAllNodes() {
        assertTrue(JobScheduleModes.isBuiltin(JobName.TASK_RECONCILE));
        assertEquals(JobScheduleMode.ALL_NODES, JobScheduleModes.builtin(JobName.TASK_RECONCILE));
        //ALL_NODES 任务每节点各自执行，执行范围绑定本节点
        assertEquals("node-a", JobScheduleModes.scope(JobScheduleMode.ALL_NODES, "node-a"));
    }

    @Test
    void reconcileAndRetentionConfigKeys() {
        assertEquals("open-loom.cluster.task-reconcile-seconds", ConfigKey.CLUSTER_TASK_RECONCILE_SECONDS);
        assertEquals("open-loom.job.fire-retain-days", ConfigKey.JOB_FIRE_RETAIN_DAYS);
    }
}

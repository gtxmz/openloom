package com.openloom.cluster.job;

import com.openloom.core.constant.JobFireStatus;
import com.openloom.core.constant.JobScheduleMode;
import com.openloom.core.service.task.JobScheduleModes;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 补偿扫描关键判定规则钉子：失联认领回收后的状态收敛（剩下次数则重试、用尽则失败）、
 * ALL_NODES 重试行的原认领节点下线判定（M1：范围绑定到离线节点时无处派发，需收敛 FAILED）。
 */
class JobMisfireScannerTest {
    private static final Set<String> ALIVE = Set.of("node-a", "node-b");

    @Test
    void reclaimStatusRetriesUntilAttemptsExhausted() {
        assertEquals(JobFireStatus.RETRY, JobMisfireScanner.reclaimStatus(1, 3));
        assertEquals(JobFireStatus.RETRY, JobMisfireScanner.reclaimStatus(2, 3));
        assertEquals(JobFireStatus.FAILED, JobMisfireScanner.reclaimStatus(3, 3));
        assertEquals(JobFireStatus.FAILED, JobMisfireScanner.reclaimStatus(4, 3));
    }

    @Test
    void retryOwnedByAliveNodeIsNotOrphaned() {
        assertFalse(JobMisfireScanner.isRetryOwnerOffline(
                JobScheduleMode.ALL_NODES.name(), "node-a", ALIVE));
    }

    @Test
    void retryOwnedByOfflineNodeIsOrphaned() {
        //ALL_NODES 重试行的 scope 绑定已下线节点：没有节点会命中该范围，需收敛 FAILED
        assertTrue(JobMisfireScanner.isRetryOwnerOffline(
                JobScheduleMode.ALL_NODES.name(), "node-gone", ALIVE));
    }

    @Test
    void allNodesRetryWithoutNodeBindingIsNotOrphaned() {
        assertFalse(JobMisfireScanner.isRetryOwnerOffline(
                JobScheduleMode.ALL_NODES.name(), JobScheduleModes.SCOPE_ALL, ALIVE));
    }

    @Test
    void nonAllNodesRetryIsNeverOrphanedByOwnerCheck() {
        assertFalse(JobMisfireScanner.isRetryOwnerOffline(
                JobScheduleMode.CLUSTER_SINGLE.name(), JobScheduleModes.SCOPE_ALL, ALIVE));
        assertFalse(JobMisfireScanner.isRetryOwnerOffline(
                JobScheduleMode.LEADER_ONLY.name(), JobScheduleModes.SCOPE_ALL, ALIVE));
        //空值调度语义按默认 CLUSTER_SINGLE 处理
        assertFalse(JobMisfireScanner.isRetryOwnerOffline(null, "node-gone", ALIVE));
    }
}

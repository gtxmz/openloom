package com.openloom.cluster.leader;

import com.openloom.core.domain.cluster.NodeInfo;
import com.openloom.core.domain.cluster.NodeRole;
import com.openloom.core.domain.cluster.NodeStatus;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * leader 视图回退候选判定钉子（M6）：租约键不可用时只认「在线且角色为 LEADER」的节点行，
 * 并取任期号最大者，避免旧主节点尚未心跳过期的行压过新主。
 */
class LeaderViewTest {
    private static final LocalDateTime HEARTBEAT = LocalDateTime.of(2026, 12, 15, 10, 0, 0);

    private static NodeInfo node(String id, NodeRole role, long epoch, NodeStatus status) {
        return new NodeInfo(id, "10.0.0.1", 8080, "http://10.0.0.1:8080", role, epoch, status,
                HEARTBEAT, HEARTBEAT, "1.0.0");
    }

    @Test
    void nullOrEmptyNodesYieldNoCandidate() {
        assertNull(RedissonLeaderService.bestLeaderCandidate(null));
        assertNull(RedissonLeaderService.bestLeaderCandidate(List.of()));
    }

    @Test
    void picksOnlineLeaderWithHighestEpoch() {
        var nodes = List.of(
                node("node-a", NodeRole.LEADER, 2, NodeStatus.ONLINE),
                node("node-b", NodeRole.FOLLOWER, 9, NodeStatus.ONLINE),
                node("node-c", NodeRole.LEADER, 5, NodeStatus.ONLINE),
                node("node-d", NodeRole.LEADER, 8, NodeStatus.OFFLINE));
        var best = RedissonLeaderService.bestLeaderCandidate(nodes);
        assertEquals("node-c", best.nodeId());
        assertEquals(5L, best.epoch());
    }

    @Test
    void ignoresOfflineAndDrainingLeaders() {
        var nodes = List.of(
                node("node-a", NodeRole.LEADER, 3, NodeStatus.OFFLINE),
                node("node-b", NodeRole.LEADER, 4, NodeStatus.DRAINING),
                node("node-c", NodeRole.FOLLOWER, 6, NodeStatus.ONLINE));
        assertNull(RedissonLeaderService.bestLeaderCandidate(nodes));
    }
}

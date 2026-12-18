package com.openloom.cluster.leader;

import com.openloom.cluster.ClusterTestSupport;
import com.openloom.core.domain.cluster.NodeInfo;
import com.openloom.core.domain.cluster.NodeRole;
import com.openloom.core.domain.cluster.NodeStatus;
import com.openloom.core.service.cluster.INodeRegistryService;
import org.junit.jupiter.api.Test;
import org.redisson.api.RBucket;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static com.openloom.cluster.ClusterTestSupport.defaultValue;
import static com.openloom.cluster.ClusterTestSupport.invoke;
import static com.openloom.cluster.ClusterTestSupport.proxy;
import static com.openloom.cluster.ClusterTestSupport.setField;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Redisson 选主 tick 行为级验证：排空节点主动退位释放租约、从节点以租约键为准刷新 leader、
 * 租约键不可用时按节点表最大任期兜底、抢到新任期与续租路径。
 */
class RedissonLeaderServiceTest {
    private static final String LEADER_KEY = "open-loom:cluster:leader";
    private static final String URL_A = "http://10.0.0.1:8080";

    private static NodeInfo node(String id, NodeRole role, long epoch, NodeStatus status) {
        var now = LocalDateTime.now();
        return new NodeInfo(id, "10.0.0.2", 8080, "http://" + id + ":8080", role, epoch, status, now, now, "1.0.0");
    }

    private record Fixture(RedissonLeaderService service, MasterState state,
                           AtomicLong evalResult, AtomicReference<String> leaderValue,
                           List<String> scripts, List<Boolean> canAccept,
                           List<NodeInfo> listNodes, Function<String, NodeInfo> detail,
                           List<long[]> heartbeats) {
    }

    private static Fixture fixture(boolean canAccept, long evalResult,
                                   String leaderValue,
                                   List<NodeInfo> listNodes,
                                   Function<String, NodeInfo> detail) {
        var state = new MasterState();
        var eval = new AtomicLong(evalResult);
        var bucketValue = new AtomicReference<>(leaderValue);
        var scripts = Collections.synchronizedList(new ArrayList<String>());
        var heartbeats = Collections.synchronizedList(new ArrayList<long[]>());
        var listNodesRef = new ArrayList<>(listNodes);
        var canAcceptRef = new ArrayList<>(List.of(canAccept));
        var detailRef = detail;

        var script = proxy(RScript.class, (p, m, a) -> switch (m.getName()) {
            case "eval" -> {
                scripts.add(String.valueOf(a[1]));
                yield eval.get();
            }
            default -> defaultValue(m);
        });
        var bucket = proxy(RBucket.class, (p, m, a) -> switch (m.getName()) {
            case "get" -> bucketValue.get();
            default -> defaultValue(m);
        });
        var client = proxy(RedissonClient.class, (p, m, a) -> switch (m.getName()) {
            case "getScript" -> script;
            case "getBucket" -> bucket;
            default -> defaultValue(m);
        });
        var registry = proxy(INodeRegistryService.class, (p, m, a) -> switch (m.getName()) {
            case "getNodeId" -> "node-a";
            case "canAcceptJobs" -> canAcceptRef.get(0);
            case "heartbeat" -> {
                heartbeats.add(new long[]{(Long) a[0], Boolean.TRUE.equals(a[1]) ? 1L : 0L});
                yield null;
            }
            case "detail" -> detailRef.apply((String) a[0]);
            case "listNodes" -> listNodesRef;
            default -> defaultValue(m);
        });
        var service = ClusterTestSupport.allocate(RedissonLeaderService.class);
        setField(service, "redissonClient", client);
        setField(service, "masterState", state);
        setField(service, "nodeRegistryService", registry);
        setField(service, "leaseMs", 15000L);
        setField(service, "intervalMs", 5000L);
        setField(service, "advertiseUrl", URL_A);
        return new Fixture(service, state, eval, bucketValue, scripts, canAcceptRef, listNodesRef, detailRef, heartbeats);
    }

    @Test
    void drainingLeaderReleasesLeaseAndStepsDown() {
        var f = fixture(false, 0L, null, List.of(), _ -> null);
        f.state().becomeLeader("node-a", URL_A, 3L, 15000L);
        assertTrue(f.state().isLeader());

        invoke(f.service(), "tick", new Class<?>[0]);

        assertEquals(1, f.scripts().size());
        assertTrue(f.scripts().get(0).contains("DEL"), "排空节点必须执行释放脚本删除 leader 键");
        assertFalse(f.state().isLeader());
        assertEquals(1, f.heartbeats().size());
        assertEquals(3L, f.heartbeats().get(0)[0]);
        assertEquals(0L, f.heartbeats().get(0)[1]);
    }

    @Test
    void followerPrefersLeaseKeyOverStaleLeaderRow() {
        var f = fixture(true, -1L, "node-b", List.of(
                        node("node-b", NodeRole.LEADER, 4, NodeStatus.ONLINE),
                        node("node-old", NodeRole.LEADER, 9, NodeStatus.ONLINE)),
                id -> "node-b".equals(id) ? node("node-b", NodeRole.LEADER, 4, NodeStatus.ONLINE) : null);

        invoke(f.service(), "tick", new Class<?>[0]);

        assertFalse(f.state().isLeader());
        assertEquals("node-b", f.state().leaderNodeId());
        assertEquals("http://node-b:8080", f.state().leaderAdvertiseUrl());
        assertEquals(4L, f.state().epoch());
        assertEquals(1, f.heartbeats().size());
        assertEquals(4L, f.heartbeats().get(0)[0]);
        assertEquals(0L, f.heartbeats().get(0)[1]);
    }

    @Test
    void missingLeaseKeyFallsBackToHighestEpochOnlineLeader() {
        var f = fixture(true, -1L, null, List.of(
                        node("node-c", NodeRole.LEADER, 5, NodeStatus.ONLINE),
                        node("node-d", NodeRole.LEADER, 8, NodeStatus.ONLINE),
                        node("node-e", NodeRole.LEADER, 9, NodeStatus.OFFLINE),
                        node("node-f", NodeRole.FOLLOWER, 10, NodeStatus.ONLINE)),
                _ -> null);

        invoke(f.service(), "tick", new Class<?>[0]);

        assertEquals("node-d", f.state().leaderNodeId());
        assertEquals(8L, f.state().epoch());
        assertEquals("http://node-d:8080", f.state().leaderAdvertiseUrl());
    }

    @Test
    void positiveEvalResultBecomesLeaderWithNewEpoch() {
        var f = fixture(true, 2L, null, List.of(), _ -> null);

        invoke(f.service(), "tick", new Class<?>[0]);

        assertTrue(f.service().isLeader());
        assertEquals(2L, f.service().epoch());
        assertEquals("node-a", f.service().leaderNodeId());
        assertEquals(URL_A, f.service().leaderAdvertiseUrl());
        assertEquals(1, f.heartbeats().size());
        assertEquals(2L, f.heartbeats().get(0)[0]);
        assertEquals(1L, f.heartbeats().get(0)[1]);
    }

    @Test
    void zeroEvalResultRenewsExistingLeadership() {
        var f = fixture(true, 0L, null, List.of(), _ -> null);
        f.state().becomeLeader("node-a", URL_A, 5L, 15000L);

        invoke(f.service(), "tick", new Class<?>[0]);

        assertTrue(f.service().isLeader());
        assertEquals(5L, f.service().epoch());
        assertEquals(1, f.heartbeats().size());
        assertEquals(5L, f.heartbeats().get(0)[0]);
        assertEquals(1L, f.heartbeats().get(0)[1]);
    }
}

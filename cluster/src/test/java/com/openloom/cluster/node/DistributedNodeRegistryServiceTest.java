package com.openloom.cluster.node;

import com.openloom.cluster.ClusterTestSupport;
import com.openloom.cluster.ClusterTestSupport.FakeDb;
import com.openloom.core.domain.cluster.NodeRole;
import com.openloom.core.domain.cluster.NodeStatus;
import com.openloom.core.domain.cluster.SysNodeEntity;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static com.openloom.cluster.ClusterTestSupport.callArg;
import static com.openloom.cluster.ClusterTestSupport.called;
import static com.openloom.cluster.ClusterTestSupport.setField;
import static com.openloom.cluster.ClusterTestSupport.setTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 集群节点注册表行为级验证：首次注册落库、重注册刷新展示字段并清除排空/离线标记、
 * 心跳保留排空/离线状态（不把运维意图改回在线）与接单能力判定。
 */
class DistributedNodeRegistryServiceTest {
    private static final LocalDateTime START = LocalDateTime.of(2026, 12, 15, 9, 0, 0);

    private static DistributedNodeRegistryService service(FakeDb db) {
        var service = ClusterTestSupport.allocate(DistributedNodeRegistryService.class);
        setField(service, "db", db.proxy);
        setField(service, "nodeId", "node-a");
        setField(service, "advertiseUrl", "http://10.0.0.1:8080");
        setField(service, "host", "10.0.0.1");
        setField(service, "port", 8080);
        setField(service, "version", "1.2.3");
        setField(service, "aliveTtlMs", 30000L);
        setField(service, "startTime", START);
        setField(service, "initialized", true);
        return service;
    }

    private static SysNodeEntity existing(String status) {
        var row = new SysNodeEntity();
        row.setNodeId("node-a");
        row.setStatus(NodeStatus.valueOf(status));
        return row;
    }

    @Test
    void firstRegisterInsertsOnlineFollowerRow() {
        var db = new FakeDb();
        db.firstOrNull = _ -> null;
        var service = service(db);

        service.register(5L);

        assertEquals(1, db.inserts.size());
        var inserted = assertInstanceOf(SysNodeEntity.class, db.inserts.get(0));
        assertEquals("node-a", inserted.getNodeId());
        assertEquals("http://10.0.0.1:8080", inserted.getAdvertiseUrl());
        assertEquals("10.0.0.1", inserted.getHost());
        assertEquals(8080, inserted.getPort());
        assertEquals("1.2.3", inserted.getVersion());
        assertEquals(NodeRole.FOLLOWER, inserted.getRole());
        assertEquals(5L, inserted.getEpoch());
        assertEquals(NodeStatus.ONLINE, inserted.getStatus());
        assertEquals(START, inserted.getStartTime());
        assertEquals(0, db.updates.size());
    }

    @Test
    void reRegisterUpdatesDisplayFieldsAndClearsDrainingStatus() {
        var db = new FakeDb();
        db.firstOrNull = _ -> existing(NodeStatus.DRAINING.name());
        var service = service(db);

        service.register(6L);

        assertEquals(0, db.inserts.size());
        assertEquals(1, db.updates.size());
        var calls = db.updates.get(0).calls;
        assertTrue(setTo(calls, "advertiseUrl", "http://10.0.0.1:8080"));
        assertTrue(setTo(calls, "host", "10.0.0.1"));
        assertTrue(setTo(calls, "port", 8080));
        assertTrue(setTo(calls, "version", "1.2.3"));
        assertTrue(setTo(calls, "startTime", START));
        assertTrue(called(calls, "heartbeatTime", "set"));
        assertTrue(setTo(calls, "role", NodeRole.FOLLOWER.name()) || setTo(calls, "role", NodeRole.FOLLOWER));
        assertTrue(setTo(calls, "epoch", 6L));
        assertTrue(setTo(calls, "status", NodeStatus.ONLINE.name()) || setTo(calls, "status", NodeStatus.ONLINE));
        assertEquals("node-a", callArg(calls, "nodeId", "eq").orElse(null));
    }

    @Test
    void heartbeatKeepsDrainingStatusWhileRefreshingLeaseFields() {
        var db = new FakeDb();
        db.firstOrNull = _ -> existing(NodeStatus.DRAINING.name());
        var service = service(db);

        service.heartbeat(7L, true);

        assertEquals(1, db.updates.size());
        var calls = db.updates.get(0).calls;
        assertTrue(setTo(calls, "status", NodeStatus.DRAINING.name()) || setTo(calls, "status", NodeStatus.DRAINING));
        assertTrue(setTo(calls, "role", NodeRole.LEADER.name()) || setTo(calls, "role", NodeRole.LEADER));
        assertTrue(setTo(calls, "epoch", 7L));
        assertTrue(called(calls, "heartbeatTime", "set"));
        assertEquals("node-a", callArg(calls, "nodeId", "eq").orElse(null));
    }

    @Test
    void heartbeatKeepsOfflineStatus() {
        var db = new FakeDb();
        db.firstOrNull = _ -> existing(NodeStatus.OFFLINE.name());
        var service = service(db);

        service.heartbeat(8L, false);

        var calls = db.updates.get(0).calls;
        assertTrue(setTo(calls, "status", NodeStatus.OFFLINE.name()) || setTo(calls, "status", NodeStatus.OFFLINE));
        assertTrue(setTo(calls, "role", NodeRole.FOLLOWER.name()) || setTo(calls, "role", NodeRole.FOLLOWER));
    }

    @Test
    void canAcceptJobsOnlyWhenOnlineOrRowMissing() {
        var db = new FakeDb();
        var service = service(db);
        db.firstOrNull = _ -> null;
        assertTrue(service.canAcceptJobs(), "注册行缺失时 fail-open 可接任务");
        db.firstOrNull = _ -> existing(NodeStatus.ONLINE.name());
        assertTrue(service.canAcceptJobs());
        db.firstOrNull = _ -> existing(NodeStatus.DRAINING.name());
        assertFalse(service.canAcceptJobs());
        db.firstOrNull = _ -> existing(NodeStatus.OFFLINE.name());
        assertFalse(service.canAcceptJobs());
    }
}

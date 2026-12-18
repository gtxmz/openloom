package com.openloom.core.service.impl.log;

import com.openloom.core.domain.monitor.SysMonitorSnapshotDTO;
import com.openloom.core.service.monitor.IMonitorNodeService;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 系统监控快照节点标识补齐（L4）：采集快照必须带上注册表 nodeKey 及节点 IP/机器名，
 * 并补齐采样时间与毫秒时间戳，保证跨节点展示与历史曲线口径一致。
 */
class LogServiceMonitorNodeTest {

    @Test
    void fillMonitorNodeCopiesNodeKeyAndFillsTime() throws Exception {
        var node = new SysMonitorSnapshotDTO();
        node.setNodeId(7);
        node.setNodeKey("node-a");
        node.setNodeIp("10.0.0.2");
        node.setHostName("host-a");
        var service = service(node);
        var dto = new SysMonitorSnapshotDTO();

        invokeFill(service, dto);

        assertEquals(7, dto.getNodeId());
        assertEquals("node-a", dto.getNodeKey());
        assertEquals("10.0.0.2", dto.getNodeIp());
        assertEquals("host-a", dto.getHostName());
        assertNotNull(dto.getTime());
        assertEquals(dto.getTime().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), dto.getTimeMillis());
    }

    @Test
    void fillMonitorNodeKeepsExistingTimeAndRecalculatesMillis() throws Exception {
        var node = new SysMonitorSnapshotDTO();
        node.setNodeId(7);
        node.setNodeKey("node-a");
        var service = service(node);
        var dto = new SysMonitorSnapshotDTO();
        var time = LocalDateTime.of(2026, 12, 15, 10, 30, 0);
        dto.setTime(time);

        invokeFill(service, dto);

        assertEquals(time, dto.getTime());
        assertEquals(time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), dto.getTimeMillis());
    }

    private static LogService service(SysMonitorSnapshotDTO node) {
        var service = new LogService();
        service.monitorNodeService = (IMonitorNodeService) Proxy.newProxyInstance(
                LogServiceMonitorNodeTest.class.getClassLoader(), new Class<?>[]{IMonitorNodeService.class},
                (p, method, args) -> "currentNode".equals(method.getName()) ? node : null);
        return service;
    }

    private static void invokeFill(LogService service, SysMonitorSnapshotDTO dto) throws Exception {
        Method fill = LogService.class.getDeclaredMethod("fillMonitorNode", SysMonitorSnapshotDTO.class);
        fill.setAccessible(true);
        fill.invoke(service, dto);
    }
}

package com.openloom.cluster.service;

import com.openloom.cluster.ClusterTestSupport;
import com.openloom.core.domain.monitor.SysMonitorSnapshotDTO;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.cluster.INodeRegistryService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.openloom.cluster.ClusterTestSupport.defaultValue;
import static com.openloom.cluster.ClusterTestSupport.invoke;
import static com.openloom.cluster.ClusterTestSupport.proxy;
import static com.openloom.cluster.ClusterTestSupport.setField;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 集群监控兜底快照行为级验证（L4）：旧版本写入的兜底快照缺少集群节点标识时按注册节点ID补齐，
 * 已带 nodeKey 的快照保持原值。
 */
class DistributedMonitorNodeServiceTest {

    private static DistributedMonitorNodeService service(SysMonitorSnapshotDTO latest) {
        var service = ClusterTestSupport.allocate(DistributedMonitorNodeService.class);
        setField(service, "cacheService", proxy(ICacheService.class, (p, m, a) -> switch (m.getName()) {
            case "get" -> latest;
            default -> defaultValue(m);
        }));
        setField(service, "nodeRegistryService", proxy(INodeRegistryService.class, (p, m, a) -> switch (m.getName()) {
            case "getNodeId" -> "node-a";
            default -> defaultValue(m);
        }));
        return service;
    }

    @SuppressWarnings("unchecked")
    private static List<SysMonitorSnapshotDTO> fallback(DistributedMonitorNodeService service) {
        return (List<SysMonitorSnapshotDTO>) invoke(service, "fallbackSelf", new Class<?>[0]);
    }

    @Test
    void fallbackFillsMissingNodeKeyFromRegistry() {
        var dto = new SysMonitorSnapshotDTO();
        dto.setNodeId(1);
        dto.setHostName("host-a");
        var result = fallback(service(dto));

        assertEquals(1, result.size());
        assertEquals("node-a", result.get(0).getNodeKey());
        assertEquals("host-a", result.get(0).getHostName());
    }

    @Test
    void fallbackKeepsExistingNodeKey() {
        var dto = new SysMonitorSnapshotDTO();
        dto.setNodeId(1);
        dto.setNodeKey("node-existing");
        var result = fallback(service(dto));

        assertEquals(1, result.size());
        assertEquals("node-existing", result.get(0).getNodeKey());
    }

    @Test
    void fallbackReturnsEmptyWhenNoSnapshot() {
        var result = fallback(service(null));
        assertEquals(0, result.size());
    }
}

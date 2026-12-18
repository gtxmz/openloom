package com.openloom.standalone.service;

import com.openloom.core.domain.monitor.MonitorForwardDTO;
import com.openloom.core.domain.monitor.MonitorSeriesPointDTO;
import com.openloom.core.domain.monitor.SysMonitorSnapshotDTO;
import com.openloom.core.service.monitor.IMonitorNodeService;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.utils.IpUtils;
import com.openloom.core.service.impl.monitor.MonitorSupport;
import org.noear.solon.annotation.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 单机形态的监控节点服务：快照与实时趋势只保存在本进程内存中，不做序列化
 */
@Component
public class LocalMonitorNodeService implements IMonitorNodeService {
    /**
     * 本节点最新快照
     */
    private volatile SysMonitorSnapshotDTO latest;
    /**
     * 本节点静态信息（IP枚举成本较高，缓存一份）
     */
    private volatile SysMonitorSnapshotDTO nodeInfo;
    /**
     * 实时趋势环形缓冲（节点ID -> 采样点队列），按时间升序，读写均持有队列锁
     */
    private final Map<Integer, Deque<MonitorSeriesPointDTO>> trends = new ConcurrentHashMap<>();
    /**
     * 本节点最近上报的转发指标快照
     */
    private final Map<Integer, MonitorForwardDTO> forwards = new ConcurrentHashMap<>();

    @Override
    public SysMonitorSnapshotDTO currentNode() {
        SysMonitorSnapshotDTO info = nodeInfo;
        if (info == null) {
            synchronized (this) {
                info = nodeInfo;
                if (info == null) {
                    info = buildNodeInfo();
                    nodeInfo = info;
                }
            }
        }
        SysMonitorSnapshotDTO dto = new SysMonitorSnapshotDTO();
        dto.setNodeId(info.getNodeId());
        dto.setNodeIp(info.getNodeIp());
        dto.setHostName(info.getHostName());
        return dto;
    }

    @Override
    public void saveLatest(SysMonitorSnapshotDTO snapshot) {
        this.latest = snapshot;
    }

    @Override
    public SysMonitorSnapshotDTO getLatest(int nodeId) {
        SysMonitorSnapshotDTO snapshot = latest;
        if (snapshot == null || snapshot.getNodeId() == null || snapshot.getNodeId() != nodeId) {
            return null;
        }
        return snapshot;
    }

    @Override
    public List<SysMonitorSnapshotDTO> listLatestSnapshots() {
        SysMonitorSnapshotDTO snapshot = latest;
        return snapshot == null ? List.of() : List.of(snapshot);
    }

    @Override
    public void appendTrend(int nodeId, MonitorSeriesPointDTO point) {
        if (point == null || point.getTimeMillis() == null) {
            return;
        }
        Deque<MonitorSeriesPointDTO> queue = trends.computeIfAbsent(nodeId, _ -> new ArrayDeque<>());
        synchronized (queue) {
            MonitorSeriesPointDTO tail = queue.peekLast();
            if (tail != null && Objects.equals(tail.getTimeMillis(), point.getTimeMillis())) {
                return;
            }
            queue.addLast(point);
            long cutoff = point.getTimeMillis() - TREND_KEEP_MINUTES * 60_000L;
            while (!queue.isEmpty() && isBefore(queue.peekFirst(), cutoff)) {
                queue.removeFirst();
            }
            while (queue.size() > TREND_MAX_POINTS) {
                queue.removeFirst();
            }
        }
    }

    @Override
    public List<MonitorSeriesPointDTO> listTrend(int nodeId, long sinceMillis) {
        Deque<MonitorSeriesPointDTO> queue = trends.get(nodeId);
        if (queue == null) {
            return List.of();
        }
        synchronized (queue) {
            List<MonitorSeriesPointDTO> result = new ArrayList<>(queue.size());
            for (MonitorSeriesPointDTO point : queue) {
                if (point.getTimeMillis() != null && point.getTimeMillis() >= sinceMillis) {
                    result.add(point);
                }
            }
            return result;
        }
    }

    private boolean isBefore(MonitorSeriesPointDTO point, long cutoff) {
        return point.getTimeMillis() == null || point.getTimeMillis() < cutoff;
    }

    @Override
    public void saveForward(int nodeId, MonitorForwardDTO forward) {
        if (forward == null) {
            return;
        }
        forwards.put(nodeId, forward);
    }

    @Override
    public Map<Integer, MonitorForwardDTO> listLatestForwards() {
        return new TreeMap<>(forwards);
    }

    private SysMonitorSnapshotDTO buildNodeInfo() {
        SysMonitorSnapshotDTO info = new SysMonitorSnapshotDTO();
        info.setNodeId(IdUtils.getWorkerId());
        info.setNodeIp(String.join(",", IpUtils.getLocal()));
        info.setHostName(MonitorSupport.hostName());
        return info;
    }
}

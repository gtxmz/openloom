package com.openloom.core.controller.monitor;

import com.openloom.core.annotation.auth.AccessLogIgnore;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.domain.monitor.MonitorForwardDTO;
import com.openloom.core.domain.monitor.MonitorForwardSummaryDTO;
import com.openloom.core.domain.monitor.MonitorLiveDTO;
import com.openloom.core.domain.monitor.MonitorLiveQuery;
import com.openloom.core.domain.monitor.MonitorQuery;
import com.openloom.core.domain.monitor.MonitorSeriesQuery;
import com.openloom.core.domain.monitor.MonitorTrendQuery;
import com.openloom.core.domain.monitor.SysMonitorSnapshotDTO;
import com.openloom.core.service.impl.monitor.ForwardMetrics;
import com.openloom.core.service.log.ILogService;
import com.openloom.core.service.monitor.IMonitorNodeService;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.Valid;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;

/**
 * 系统监控：实时看板与历史数据
 * <p>
 * 仅超级管理员可访问（服务器与 JVM 运行态信息不对外开放）
 */
@Controller
@Mapping("/monitor")
@Post
@SuperAdmin
@Valid
@XSlf4j
public class MonitorController {
    @Inject
    protected ILogService logService;
    @Inject
    protected IMonitorNodeService monitorNodeService;

    /**
     * 实时快照：不查库、不触发磁盘采集。本节点按需刷新（5秒内复用缓存），其他节点读分钟任务写入的缓存
     *
     * @param query 查询参数（可选，nodeId为空表示在线清单中节点ID最小的稳定节点）
     * @return 全部在线节点快照（仅选中节点保留明细）
     */
    @Mapping("/live")
    @AccessLogIgnore
    public MonitorLiveDTO live(MonitorLiveQuery query) {
        boolean enabled = logService.isMonitorEnabled();
        MonitorLiveDTO result = new MonitorLiveDTO();
        result.setEnabled(enabled);
        result.setServerTime(System.currentTimeMillis());
        Integer requestedNodeId = query != null ? query.getNodeId() : null;
        if (!enabled) {
            result.setSelectedNodeId(requestedNodeId != null ? requestedNodeId : IdUtils.getWorkerId());
            result.setSnapshots(new ArrayList<>());
            return result;
        }
        SysMonitorSnapshotDTO current = logService.currentSnapshot();
        List<SysMonitorSnapshotDTO> snapshots = new ArrayList<>(monitorNodeService.listLatestSnapshots());
        if (current != null) {
            //本机结果来自刚刚的采样，必须覆盖缓存列表中的同名项，避免集群侧的微缓存让本机展示倒退
            boolean replaced = false;
            for (int i = 0; i < snapshots.size(); i++) {
                if (Objects.equals(snapshots.get(i).getNodeId(), current.getNodeId())) {
                    snapshots.set(i, current);
                    replaced = true;
                    break;
                }
            }
            if (!replaced) {
                snapshots.add(current);
            }
        }
        snapshots.removeIf(Objects::isNull);
        snapshots.sort(Comparator.comparing(SysMonitorSnapshotDTO::getNodeId, Comparator.nullsLast(Integer::compareTo)));
        //未显式指定时取在线清单中节点ID最小的节点（跨节点稳定），避免默认选中值随处理请求的节点漂移
        Integer selectedNodeId = requestedNodeId != null ? requestedNodeId
                : snapshots.stream().map(SysMonitorSnapshotDTO::getNodeId).filter(Objects::nonNull)
                .min(Integer::compareTo).orElse(IdUtils.getWorkerId());
        result.setSelectedNodeId(selectedNodeId);
        //明细体积较大，只保留选中节点，避免多节点时响应体膨胀
        for (SysMonitorSnapshotDTO snapshot : snapshots) {
            if (!Objects.equals(snapshot.getNodeId(), selectedNodeId)) {
                snapshot.setDetail(null);
            }
        }
        result.setSnapshots(snapshots);
        return result;
    }

    /**
     * 转发指标视图：各节点上报的本节点 leader 转发指标（集群共享缓存带TTL，按节点ID升序）+ 全集群汇总
     *
     * @return 各节点与汇总转发指标
     */
    @Mapping("/forward")
    @AccessLogIgnore
    public MonitorForwardSummaryDTO forward() {
        var forwards = new TreeMap<Integer, MonitorForwardDTO>(monitorNodeService.listLatestForwards());
        //本节点实时指标覆盖共享缓存里的旧值
        var local = ForwardMetrics.snapshot();
        forwards.put(IdUtils.getWorkerId(), local == null ? ForwardMetrics.zero() : local);
        var nodeMap = new HashMap<Integer, SysMonitorSnapshotDTO>();
        for (var snapshot : monitorNodeService.listLatestSnapshots()) {
            if (snapshot != null && snapshot.getNodeId() != null) {
                nodeMap.put(snapshot.getNodeId(), snapshot);
            }
        }
        var nodes = new ArrayList<MonitorForwardSummaryDTO.NodeForward>(forwards.size());
        for (var entry : forwards.entrySet()) {
            var node = new MonitorForwardSummaryDTO.NodeForward();
            node.setNodeId(entry.getKey());
            var snapshot = nodeMap.get(entry.getKey());
            if (snapshot != null) {
                node.setNodeKey(snapshot.getNodeKey());
                node.setHostName(snapshot.getHostName());
            }
            node.setForward(entry.getValue());
            nodes.add(node);
        }
        var summary = new MonitorForwardSummaryDTO();
        summary.setNodes(nodes);
        summary.setTotal(ForwardMetrics.aggregate(forwards.values()));
        return summary;
    }

    /**
     * 实时趋势回填：读取后端内存保留的最近30分钟采样点，页面打开即出曲线
     *
     * @param query 查询参数（nodeId为空表示在线清单中节点ID最小的稳定节点，minutes上限30）
     * @return 按时间升序的采样点
     */
    @Mapping("/live/trend")
    @AccessLogIgnore
    public Object liveTrend(MonitorTrendQuery query) {
        return logService.getMonitorTrend(query);
    }

    /**
     * 历史采样分页查询（只返回标量列，不含明细大文本）
     *
     * @param query 查询参数
     * @return 采样分页列表
     */
    @Mapping("/history/list")
    @AccessLogIgnore
    public Object historyList(MonitorQuery query) {
        return logService.getMonitorHistory(query);
    }

    /**
     * 历史曲线（服务端按时间桶聚合，最多720点）
     *
     * @param query 查询参数
     * @return 曲线点列表
     */
    @Mapping("/history/series")
    @AccessLogIgnore
    public Object historySeries(MonitorSeriesQuery query) {
        return logService.getMonitorSeries(query);
    }
}

package com.openloom.core.service.monitor;

import com.openloom.core.domain.monitor.MonitorForwardDTO;
import com.openloom.core.domain.monitor.MonitorSeriesPointDTO;
import com.openloom.core.domain.monitor.SysMonitorSnapshotDTO;

import java.util.List;
import java.util.Map;

/**
 * 系统监控节点服务
 * <p>
 * 部署形态差异的唯一收敛点：单机形态只需保存本节点快照，集群形态需要把各节点快照放进共享缓存，
 * 并据此得到"在线节点清单"。core 只定义契约，openloom-standalone 与 openloom-cluster 各自实现。
 */
public interface IMonitorNodeService {
    /**
     * 实时趋势缓冲保留时长（分钟）
     */
    int TREND_KEEP_MINUTES = 30;
    /**
     * 实时趋势缓冲单节点最大点数（30分钟 × 12点/分钟 = 360，留余量）
     */
    int TREND_MAX_POINTS = 400;
    /**
     * 当前节点信息（节点ID、IP、机器名），不含指标
     *
     * @return 当前节点信息
     */
    SysMonitorSnapshotDTO currentNode();

    /**
     * 保存本节点最新快照（集群形态需带 TTL，节点下线后自动从清单中消失）
     *
     * @param snapshot 最新快照
     */
    void saveLatest(SysMonitorSnapshotDTO snapshot);

    /**
     * 获取指定节点的最新快照
     *
     * @param nodeId 节点ID
     * @return 最新快照，不存在或已过期时返回 null
     */
    SysMonitorSnapshotDTO getLatest(int nodeId);

    /**
     * 获取全部在线节点的最新快照（按节点ID升序）
     *
     * @return 快照列表，永不为 null
     */
    List<SysMonitorSnapshotDTO> listLatestSnapshots();

    /**
     * 向实时趋势缓冲追加一个采样点（同刻重复点由实现自行去重）
     *
     * @param nodeId 节点ID
     * @param point  采样点（标量指标）
     */
    void appendTrend(int nodeId, MonitorSeriesPointDTO point);

    /**
     * 读取指定节点在给定时刻之后的实时趋势采样点（按时间升序）
     *
     * @param nodeId     节点ID
     * @param sinceMillis 起始时间戳（毫秒，含）
     * @return 采样点列表，永不为 null
     */
    List<MonitorSeriesPointDTO> listTrend(int nodeId, long sinceMillis);

    /**
     * 上报本节点 leader 转发指标快照（集群形态带 TTL 写入共享缓存，节点下线后自动消失）
     *
     * @param nodeId  节点ID
     * @param forward 转发指标快照
     */
    void saveForward(int nodeId, MonitorForwardDTO forward);

    /**
     * 获取全部在线节点最近上报的转发指标快照（按节点ID升序）
     *
     * @return 节点ID到转发指标快照的映射，永不为 null
     */
    Map<Integer, MonitorForwardDTO> listLatestForwards();
}

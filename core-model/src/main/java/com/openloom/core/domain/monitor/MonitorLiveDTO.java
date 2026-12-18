package com.openloom.core.domain.monitor;

import lombok.Data;

import java.util.List;

/**
 * 实时监控出参：全部在线节点最新快照 + 默认选中节点
 */
@Data
public class MonitorLiveDTO {
    /**
     * 全部在线节点最新快照（仅选中节点保留 detail）
     */
    private List<SysMonitorSnapshotDTO> snapshots;
    /**
     * 默认选中的节点ID
     */
    private Integer selectedNodeId;
    /**
     * 服务端当前时间（epoch毫秒），用于前端计算数据滞后
     */
    private Long serverTime;
    /**
     * 是否已开启系统监控采集
     */
    private Boolean enabled;
}

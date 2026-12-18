package com.openloom.core.domain.cluster;

/**
 * 节点状态
 */
public enum NodeStatus {
    /**
     * 在线
     */
    ONLINE,
    /**
     * 正在排空（滚动发布前停止接新任务）
     */
    DRAINING,
    /**
     * 离线
     */
    OFFLINE
}

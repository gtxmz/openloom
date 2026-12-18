package com.openloom.core.domain.monitor;

import lombok.Data;

/**
 * 实时快照查询参数
 */
@Data
public class MonitorLiveQuery {
    /**
     * 选中的节点ID，为空表示在线清单中节点ID最小的稳定节点
     */
    private Integer nodeId;
}

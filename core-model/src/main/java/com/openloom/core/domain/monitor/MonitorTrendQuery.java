package com.openloom.core.domain.monitor;

import lombok.Data;

/**
 * 实时趋势回填查询参数
 */
@Data
public class MonitorTrendQuery {
    /**
     * 节点ID，为空表示本节点
     */
    private Integer nodeId;
    /**
     * 回填分钟数（默认与上限均为30分钟）
     */
    private Integer minutes;
}

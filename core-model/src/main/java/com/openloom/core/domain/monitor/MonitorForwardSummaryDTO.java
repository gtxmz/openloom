package com.openloom.core.domain.monitor;

import lombok.Data;

import java.util.List;

/**
 * 集群转发指标汇总视图：各节点本地上报的转发指标 + 全集群汇总
 */
@Data
public class MonitorForwardSummaryDTO {
    /**
     * 各节点转发指标（按节点ID升序）
     */
    private List<NodeForward> nodes;
    /**
     * 全集群汇总（按 total 加权合并）
     */
    private MonitorForwardDTO total;

    /**
     * 单节点的转发指标视图
     */
    @Data
    public static class NodeForward {
        /**
         * 节点ID
         */
        private Integer nodeId;
        /**
         * 集群节点标识（无则为null）
         */
        private String nodeKey;
        /**
         * 机器名
         */
        private String hostName;
        /**
         * 该节点的转发指标
         */
        private MonitorForwardDTO forward;
    }
}

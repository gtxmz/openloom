package com.openloom.core.domain.flow;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 退回候选目标（任务详情下发；候选多于一个时由审批人在退回弹窗内选择）
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class FlowRejectTargetDTO {
    /**
     * 目标节点ID
     */
    private String nodeId;
    /**
     * 目标节点名称
     */
    private String nodeName;
    /**
     * 命中来源：prev上一节点/initiator发起人/specified指定节点（驳回线目标）
     */
    private String kind;
}

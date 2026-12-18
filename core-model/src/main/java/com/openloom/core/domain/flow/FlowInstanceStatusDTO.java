package com.openloom.core.domain.flow;

import lombok.Data;

import java.util.List;

/**
 * 流程实例状态（对齐前端 FlowInstanceStatus 类型，供流程图高亮展示）
 */
@Data
public class FlowInstanceStatusDTO {
    /**
     * 工作流定义ID（实例所属工作流）
     */
    private Long definitionId;
    /**
     * 流程实例ID
     */
    private Long instanceId;
    /**
     * 实例状态（见 FlowConst.STATE_*；前端据此判断流程已结束，终态时不再对未到达节点提示"待处理"）
     */
    private String state;
    /**
     * 各节点状态列表（未到达节点不返回）
     */
    private List<FlowNodeStatusDTO> nodeStatuses;
    /**
     * 已激活的连线ID列表（按实例全部令牌的激活边取并集，即实际走过的边；前端据此点亮连线，避免用两端节点都到达反推）
     */
    private List<String> activatedEdgeIds;
}

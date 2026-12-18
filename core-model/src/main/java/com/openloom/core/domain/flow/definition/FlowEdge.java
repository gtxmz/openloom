package com.openloom.core.domain.flow.definition;

import lombok.Data;

/**
 * 工作流连线（对齐前端 WorkflowEditor/types.ts 的 WorkflowEdge，仅保留引擎所需字段）
 */
@Data
public class FlowEdge {
    /**
     * 连线唯一ID
     */
    private String id;
    /**
     * 源节点ID
     */
    private String sourceNodeId;
    /**
     * 目标节点ID
     */
    private String targetNodeId;
    /**
     * 是否为驳回线（仅设计器展示用，引擎正向推进忽略）
     */
    private Boolean isReject;
    /**
     * 驳回条件表达式（仅设计器展示用）
     */
    private String rejectCondition;
}

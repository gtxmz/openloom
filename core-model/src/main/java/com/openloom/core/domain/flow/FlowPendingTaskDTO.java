package com.openloom.core.domain.flow;

import lombok.Data;

/**
 * 我在流程实例中的待办任务摘要（同一实例可并行存在多条：会签/加签/退回重新生成）
 */
@Data
public class FlowPendingTaskDTO {
    /**
     * 待办任务ID
     */
    private Long id;
    /**
     * 任务所属节点ID
     */
    private String nodeId;
    /**
     * 任务所属节点名称
     */
    private String nodeName;
}

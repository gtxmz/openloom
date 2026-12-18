package com.openloom.core.domain.flow;

import lombok.Data;

import java.util.Map;

/**
 * 「由上一节点指定人员」探测入参（提交前探测本次推进将到达的待指定节点）。
 * <p>两种模式：审批/退回重提交 = taskId + instanceId（与提交同款归属校验）；
 * 发起/编辑流程 = workflowId（编辑流程另带 modelId+dataId 读库行参与条件求值）。</p>
 */
@Data
public class FlowProbeDTO {
    /**
     * 待办任务ID（审批/退回重提交模式必传；与 workflowId 二选一）
     */
    private Long taskId;
    /**
     * 流程实例ID（taskId 模式随任务校验一致性）
     */
    private Long instanceId;
    /**
     * 工作流ID（发起/编辑流程模式必传；与 taskId 二选一）
     */
    private Long workflowId;
    /**
     * 数据模型ID（编辑流程提交模式可选，配合 dataId 读库行参与条件求值）
     */
    private Long modelId;
    /**
     * 业务数据ID（编辑流程提交模式可选，配合 modelId 读库行参与条件求值）
     */
    private Long dataId;
    /**
     * 本次提交的表单数据（条件求值用；可为null）
     */
    private Map<String, Object> data;
}

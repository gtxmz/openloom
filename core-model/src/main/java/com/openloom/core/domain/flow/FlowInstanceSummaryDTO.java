package com.openloom.core.domain.flow;

import lombok.Data;

/**
 * 业务数据关联的最新流程实例摘要（按业务行查询流程状态用）
 */
@Data
public class FlowInstanceSummaryDTO {
    /**
     * 实例ID（无关联实例时整个对象为null）
     */
    private Long instanceId;
    /**
     * 业务ID（动态权限码校验/详情页跳转用）
     */
    private Long businessId;
    /**
     * 实例状态（见 FlowConst.STATE_*）
     */
    private String state;
    /**
     * 流程标题
     */
    private String title;
    /**
     * 当前节点名称（逗号分隔）
     */
    private String currentNodeNames;
    /**
     * 工作流ID（重新发起/查看定义用）
     */
    private Long workflowId;
    /**
     * 当前登录人在该实例中的待办任务ID（无待办为null；打开流程处理页用）
     */
    private Long myPendingTaskId;
    /**
     * 编辑流程在途标记：true=该数据的修改审批中（详情页显示正式旧值+提示条"通过后生效"）；发起草稿/新增未入库恒为 false
     */
    private Boolean pendingEdit;
}

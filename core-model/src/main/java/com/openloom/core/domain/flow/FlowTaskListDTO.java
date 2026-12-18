package com.openloom.core.domain.flow;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 待办/已办任务列表行（联查实例冗余展示字段，不含长文本）
 */
@Data
public class FlowTaskListDTO {
    /**
     * 任务ID
     */
    private Long id;
    /**
     * 办理人用户ID
     */
    private Long assigneeId;
    /**
     * 办理人姓名（已回填）
     */
    private String assigneeName;
    /**
     * 实例ID（打开流程表单页用）
     */
    private Long instanceId;
    /**
     * 节点ID
     */
    private String nodeId;
    /**
     * 节点名称
     */
    private String nodeName;
    /**
     * 任务类型（见 FlowConst.KIND_*）
     */
    private String taskKind;
    /**
     * 任务状态（见 FlowConst.TASK_*）
     */
    private String state;
    /**
     * 办理动作（已办时有值）
     */
    private String action;
    /**
     * 超时截止时间（配置了超时才有值）
     */
    private LocalDateTime dueTime;
    /**
     * 办结时间
     */
    private LocalDateTime finishTime;
    /**
     * 任务创建时间（到达时间）
     */
    private LocalDateTime createTime;
    /**
     * 是否已查看（流程中心：待办NEW标记，查看后消除）
     */
    private Boolean isRead;
    /**
     * 流程标题（实例冗余）
     */
    private String instanceTitle;
    /**
     * 实例状态（实例冗余）
     */
    private String instanceState;
    /**
     * 所属业务ID（实例冗余，打开表单页用）
     */
    private Long businessId;
    /**
     * 所属工作流ID（实例冗余，打印模板按工作流/节点匹配绑定用）
     */
    private Long workflowId;
    /**
     * 数据模型ID（实例冗余）
     */
    private Long modelId;
    /**
     * 业务数据ID（实例冗余）
     */
    private Long dataId;
    /**
     * 发起人用户ID（实例冗余，用于姓名回填）
     */
    private Long initiatorId;
    /**
     * 实例当前节点名称（实例冗余，逗号拼接；详情页「当前节点」列）
     */
    private String currentNodeNames;
    /**
     * 发起人姓名（实例冗余，已回填）
     */
    private String initiatorName;
    /**
     * 工作流名称（实例关联工作流，已回填）
     */
    private String workflowName;
    /**
     * 流程发起时间（实例 startTime，已回填）
     */
    private LocalDateTime submitTime;
    /**
     * 单据号（业务数据动态表 bill_no 列，已回填）
     */
    private String billNo;
    /**
     * 业务名称（实例冗余 businessId 关联 sys_business，已回填）
     */
    private String businessName;
    /**
     * 数据模型名称（实例冗余 modelId 关联 sys_biz_data_model，已回填）
     */
    private String modelName;
    /**
     * 当前登录人是否该任务办理人（管理端待办按此决定打开业务表单的办理态/只读详情）
     */
    private Boolean ownTask;
    /**
     * 引用模型是否已删除/不存在（模型缺失时业务表单无法加载，管理端待办据此不可点击打开）
     */
    private Boolean modelMissing;
}

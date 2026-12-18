package com.openloom.core.domain.flow;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 流程实例列表行（不含定义）
 */
@Data
public class FlowInstanceListDTO {
    /**
     * 实例ID
     */
    private Long id;
    /**
     * 流程标题
     */
    private String title;
    /**
     * 工作流ID
     */
    private Long workflowId;
    /**
     * 工作流名称（已回填）
     */
    private String workflowName;
    /**
     * 实例状态（见 FlowConst.STATE_*）
     */
    private String state;
    /**
     * 当前节点名称（逗号分隔）
     */
    private String currentNodeNames;
    /**
     * 所属业务ID（打开表单页用）
     */
    private Long businessId;
    /**
     * 所属业务名称（已回填，仅管理端实例列表）
     */
    private String businessName;
    /**
     * 所属模块名称（已回填，仅管理端实例列表）
     */
    private String moduleName;
    /**
     * 数据模型ID
     */
    private Long modelId;
    /**
     * 业务数据ID
     */
    private Long dataId;
    /**
     * 发起人ID
     */
    private Long initiatorId;
    /**
     * 发起人姓名（已回填）
     */
    private String initiatorName;
    /**
     * 发起时间
     */
    private LocalDateTime startTime;
    /**
     * 结束时间（未结束为空）
     */
    private LocalDateTime endTime;
    /**
     * 是否被管理员干预过（存在强制跳转/强制结束的流转记录），仅管理端实例列表回填，便于快速审计
     */
    private Boolean intervened;
    /**
     * 业务模型是否缺失（模型行已逻辑删除或从未创建），仅管理端实例列表回填：
     * true=模型缺失，表单页将降级提示，可在流程干预中强制结束
     */
    private Boolean modelMissing;
}

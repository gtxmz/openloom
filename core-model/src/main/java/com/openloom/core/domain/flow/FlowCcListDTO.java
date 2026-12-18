package com.openloom.core.domain.flow;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 抄送列表行（联查实例冗余展示字段，不含长文本；字段顺序与 FlowQueryService.ccPage 的 Select 表达式一致）
 */
@Data
public class FlowCcListDTO {
    /**
     * 抄送记录ID
     */
    private Long id;
    /**
     * 实例ID（打开流程表单页用）
     */
    private Long instanceId;
    /**
     * 是否已查看（列表恒为 false，查看后不再出现在列表中）
     */
    private Boolean isRead;
    /**
     * 查看时间
     */
    private LocalDateTime readTime;
    /**
     * 抄送时间（记录创建时间，详情页「接收日期」列）
     */
    private LocalDateTime ccTime;
    /**
     * 流程标题（实例冗余）
     */
    private String instanceTitle;
    /**
     * 实例状态（实例冗余）
     */
    private String instanceState;
    /**
     * 实例当前节点名称（实例冗余，逗号拼接；详情页「当前节点」列）
     */
    private String currentNodeNames;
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
     * 流程发起时间（实例 startTime，详情页「创建日期」列）
     */
    private LocalDateTime submitTime;
    /**
     * 发起人姓名（实例冗余，已回填）
     */
    private String initiatorName;
}

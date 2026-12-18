package com.openloom.core.domain.flow;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 流程操作/意见记录（分页接口 id 倒序=最新在前）
 */
@Data
public class FlowRecordDTO {
    /**
     * 记录ID
     */
    private Long id;
    /**
     * 节点ID（系统动作为空）
     */
    private String nodeId;
    /**
     * 节点名称（冗余展示）
     */
    private String nodeName;
    /**
     * 流程去向节点名（该操作后流程到达的节点：强制跳转取extra目标，其余取后一条记录所在节点，最新记录按实例状态推导，终态为空）
     */
    private String nextNodeName;
    /**
     * 来源节点名清单（仅强制跳转记录有值，可能逗号分隔多节点）
     */
    private String fromNodeNames;
    /**
     * 操作人ID（系统动作为空）
     */
    private Long operatorId;
    /**
     * 操作人姓名（已回填，系统动作为“系统”）
     */
    private String operatorName;
    /**
     * 操作人岗位名称（主岗位，无则空）
     */
    private String operatorPost;
    /**
     * 操作人部门名称（主岗位首个部门，无则空）
     */
    private String operatorDept;
    /**
     * 接收人用户ID列表（与targetNames一一对应，供前端人员卡片查询）
     */
    private List<Long> targetIds;
    /**
     * 接收人姓名列表（加签/抄送解析自extra；转办取目标人，其前一条记录取被转走的原办理人；其余动作为后一条记录操作人，无则空列表）
     */
    private List<String> targetNames;
    /**
     * 操作动作（见 FlowConst.ACTION_*）
     */
    private String action;
    /**
     * 操作动作中文标签（展示用）
     */
    private String actionLabel;
    /**
     * 处理意见/说明
     */
    private String comment;
    /**
     * 操作时间（记录创建时间）
     */
    private LocalDateTime createTime;
    /**
     * 待办停留时长毫秒（本记录与时间上更早一条记录的时差，最早一条为null；展示侧仅对任务完成类动作展示）
     */
    private Long durationMillis;
}

package com.openloom.core.domain.flow;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 节点操作人信息（对齐前端 NodeOperator 类型）
 */
@Data
public class FlowNodeOperatorDTO {
    /**
     * 操作人用户ID
     */
    private Long userId;
    /**
     * 操作人姓名（已回填）
     */
    private String userName;
    /**
     * 操作动作（见 FlowConst.ACTION_*；进行中节点的操作人可为空表示待办人）
     */
    private String action;
    /**
     * 处理意见
     */
    private String comment;
    /**
     * 操作时间
     */
    private LocalDateTime operateTime;
}

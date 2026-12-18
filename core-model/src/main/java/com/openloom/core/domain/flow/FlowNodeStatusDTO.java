package com.openloom.core.domain.flow;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 节点状态（对齐前端 NodeStatus 类型；未到达的节点不返回，前端自动置灰为 pending）
 */
@Data
public class FlowNodeStatusDTO {
    /**
     * 节点ID
     */
    private String nodeId;
    /**
     * 节点状态：completed已完成/active进行中/pending未到达（不返回）/skipped已跳过
     */
    private String status;
    /**
     * 操作人列表（已完成取操作记录；进行中取当前待办人）
     */
    private List<FlowNodeOperatorDTO> operators;
    /**
     * 节点开始时间（最近一轮）
     */
    private LocalDateTime startTime;
    /**
     * 节点结束时间（最近一轮，未完成为空）
     */
    private LocalDateTime endTime;
}

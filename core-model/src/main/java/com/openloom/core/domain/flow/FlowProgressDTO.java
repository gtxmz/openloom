package com.openloom.core.domain.flow;

import lombok.Data;

import java.util.Map;

/**
 * 流程进度（生效定义 + 各节点状态，供前端流程图只读渲染）
 */
@Data
public class FlowProgressDTO {
    /**
     * 实例引用版本的流程定义（实时读取反序列化后的完整对象，含nodes/edges）
     */
    private Map<String, Object> definition;
    /**
     * 实例各节点状态（对齐前端 FlowInstanceStatus）
     */
    private FlowInstanceStatusDTO status;
}

package com.openloom.core.domain.flow.definition;

import lombok.Data;

import java.util.Map;

/**
 * 工作流节点（对齐前端 WorkflowEditor/types.ts 的 WorkflowNode，仅保留引擎所需字段）
 */
@Data
public class FlowNode {
    /**
     * 节点唯一ID（前端生成的字符串）
     */
    private String id;
    /**
     * 节点类型（见 FlowConst.TYPE_*）
     */
    private String type;
    /**
     * 节点名称
     */
    private String name;
    /**
     * 节点属性（原始键值，按节点类型用 FlowNodeProps 转换）
     */
    private Map<String, Object> properties;
}

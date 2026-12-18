package com.openloom.core.domain.flow;

import lombok.Data;

/**
 * 工作流下拉选项（详情页「工作流名称」筛选数据源，按业务联动）
 */
@Data
public class FlowWorkflowOptionDTO {
    /**
     * 工作流ID
     */
    private Long id;
    /**
     * 工作流名称
     */
    private String name;
}

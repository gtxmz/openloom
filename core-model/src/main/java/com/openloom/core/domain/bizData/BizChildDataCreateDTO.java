package com.openloom.core.domain.bizData;

import lombok.Data;

import java.util.Map;

/**
 * 子流程数据创建参数：父流程触发子流程节点时按输入映射系统代建独立子数据
 */
@Data
public class BizChildDataCreateDTO {
    /**
     * 子业务主表模型ID
     */
    private Long childModelId;
    /**
     * 子流程工作流ID（落流程关联记录）
     */
    private Long childWorkflowId;
    /**
     * 子流程标题（流程关联记录当前节点名初值）
     */
    private String title;
    /**
     * 子实例发起人用户ID（子数据创建人审计列同口径写入，不依赖登录态）
     */
    private Long initiatorId;
    /**
     * 子数据租户列取值（父实例compId；租户/公司隔离业务写入）
     */
    private Long compId;
    /**
     * 输入映射：子侧寻址键→父侧寻址键（子表列=子模型code$字段key）
     */
    private Map<String, String> inputMapping;
    /**
     * 父侧主表模型ID
     */
    private Long sourceModelId;
    /**
     * 父侧数据ID
     */
    private Long sourceDataId;
}

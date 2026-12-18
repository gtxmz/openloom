package com.openloom.core.domain.bizData;

import lombok.Data;

/**
 * 业务数据保存结果
 */
@Data
public class BizDataSaveResult {
    /**
     * 数据ID
     */
    private Long id;
    /**
     * 单据号（主表且配置了单据号规则时生成）
     */
    private String billNo;
    /**
     * 工作流关联记录ID（发起了工作流时返回）
     */
    private Long flowRelId;
    /**
     * 流程实例ID（发起了工作流时返回）
     */
    private Long instanceId;
    /**
     * 开始节点待办任务ID（保存发起草稿时返回，供前端直接切到该草稿的办理态）
     */
    private Long taskId;
    /**
     * 未生效数据版本号（保存发起草稿时返回，作为后续保存与提交的乐观锁基线）
     */
    private Long version;
}

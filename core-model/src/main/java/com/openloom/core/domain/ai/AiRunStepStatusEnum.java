package com.openloom.core.domain.ai;

/**
 * AI 生成步骤状态
 */
public enum AiRunStepStatusEnum {
    /**
     * 执行中
     */
    RUNNING,
    /**
     * 正常结束
     */
    SUCCEEDED,
    /**
     * 失败
     */
    FAILED,
    /**
     * 跳过（条件不满足或前置失败）
     */
    SKIPPED
}

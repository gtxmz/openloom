package com.openloom.core.domain.ai;

/**
 * AI 生成任务（run）状态
 */
public enum AiRunStatusEnum {
    /**
     * 执行中
     */
    RUNNING,
    /**
     * 正常结束
     */
    SUCCEEDED,
    /**
     * 失败（按 failCategory 归因）
     */
    FAILED,
    /**
     * 被中断（用户主动停止或页面关闭导致连接断开）
     */
    INTERRUPTED,
    /**
     * 超时（整 run 或单步超时）
     */
    TIMEOUT
}

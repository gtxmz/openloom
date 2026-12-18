package com.openloom.core.domain.ai;

import lombok.Data;

/**
 * AI生成任务统计总览
 */
@Data
public class AiRunStatsSummaryDTO {
    /**
     * 任务总数（含执行中）
     */
    private Long total;
    /**
     * 执行中任务数
     */
    private Long running;
    /**
     * 正常结束任务数
     */
    private Long succeeded;
    /**
     * 失败任务数
     */
    private Long failed;
    /**
     * 超时任务数
     */
    private Long timeout;
    /**
     * 被中断任务数
     */
    private Long interrupted;
    /**
     * 成功率（成功数 / 已结束任务数，取值 0~1；执行中不计入分母）
     */
    private Double successRate;
    /**
     * 平均步数（全部任务的步骤总数 / 任务总数）
     */
    private Double avgSteps;
    /**
     * 平均耗时毫秒（仅已结束任务参与）
     */
    private Long avgDurationMs;
    /**
     * 输入token合计（仅精确usage）
     */
    private Long inputTokens;
    /**
     * 输出token合计（仅精确usage）
     */
    private Long outputTokens;
}

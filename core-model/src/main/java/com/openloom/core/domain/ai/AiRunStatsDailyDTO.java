package com.openloom.core.domain.ai;

import lombok.Data;

/**
 * AI生成任务按天趋势项（按任务开始时间分天）
 */
@Data
public class AiRunStatsDailyDTO {
    /**
     * 日期（yyyy-MM-dd）
     */
    private String day;
    /**
     * 当天任务数
     */
    private Long total;
    /**
     * 当天成功数
     */
    private Long succeeded;
    /**
     * 当天失败数（含超时与中断）
     */
    private Long failed;
    /**
     * 当天成功率（成功数 / 当天已结束任务数，0~1）
     */
    private Double successRate;
    /**
     * 当天平均耗时毫秒（仅已结束任务参与）
     */
    private Long avgDurationMs;
}

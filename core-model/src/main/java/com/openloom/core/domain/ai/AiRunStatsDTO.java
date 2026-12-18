package com.openloom.core.domain.ai;

import lombok.Data;

import java.util.List;

/**
 * AI生成任务运行统计结果
 */
@Data
public class AiRunStatsDTO {
    /**
     * 总览指标
     */
    private AiRunStatsSummaryDTO summary;
    /**
     * 状态分布
     */
    private List<AiRunStatsStatusDTO> statusStats;
    /**
     * 场景分布
     */
    private List<AiRunStatsSceneDTO> sceneStats;
    /**
     * 失败归因分布
     */
    private List<AiRunStatsFailDTO> failStats;
    /**
     * 按天趋势（按开始时间分天，升序）
     */
    private List<AiRunStatsDailyDTO> dailyStats;
}

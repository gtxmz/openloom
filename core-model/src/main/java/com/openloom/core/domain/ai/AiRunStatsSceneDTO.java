package com.openloom.core.domain.ai;

import lombok.Data;

/**
 * AI生成任务场景分布项
 */
@Data
public class AiRunStatsSceneDTO {
    /**
     * 场景键
     */
    private String sceneKey;
    /**
     * 任务数
     */
    private Long count;
    /**
     * 成功任务数
     */
    private Long succeeded;
    /**
     * 成功率（成功数 / 已结束任务数，0~1）
     */
    private Double successRate;
    /**
     * 平均步数
     */
    private Double avgSteps;
    /**
     * 平均耗时毫秒（仅已结束任务参与）
     */
    private Long avgDurationMs;
}

package com.openloom.core.domain.ai;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI生成任务统计用精简行（仅取聚合所需列，避免加载需求原文与失败详情等长文本）
 */
@Data
public class AiRunStatsRowDTO {
    /**
     * 场景键
     */
    private String sceneKey;
    /**
     * 执行状态
     */
    private AiRunStatusEnum status;
    /**
     * 步骤数
     */
    private Integer stepCount;
    /**
     * 输入token累计
     */
    private Integer inputTokens;
    /**
     * 输出token累计
     */
    private Integer outputTokens;
    /**
     * 开始时间（按此列分天）
     */
    private LocalDateTime startedAt;
    /**
     * 结束时间（运行中为空，不参与耗时聚合）
     */
    private LocalDateTime endedAt;
    /**
     * 失败归因分类
     */
    private AiRunFailCategoryEnum failCategory;
}

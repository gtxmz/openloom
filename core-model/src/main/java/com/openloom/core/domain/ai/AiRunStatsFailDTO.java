package com.openloom.core.domain.ai;

import lombok.Data;

/**
 * AI生成任务失败归因分布项
 */
@Data
public class AiRunStatsFailDTO {
    /**
     * 失败归因分类
     */
    private AiRunFailCategoryEnum failCategory;
    /**
     * 该分类任务数
     */
    private Long count;
    /**
     * 占全部有归因任务的比例（0~1）
     */
    private Double rate;
}

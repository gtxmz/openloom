package com.openloom.core.domain.ai;

import lombok.Data;

/**
 * AI生成任务状态分布项
 */
@Data
public class AiRunStatsStatusDTO {
    /**
     * 执行状态
     */
    private AiRunStatusEnum status;
    /**
     * 该状态任务数
     */
    private Long count;
    /**
     * 占任务总数的比例（0~1）
     */
    private Double rate;
}

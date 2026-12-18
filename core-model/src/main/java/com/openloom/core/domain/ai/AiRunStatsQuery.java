package com.openloom.core.domain.ai;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI生成任务运行统计条件
 */
@Data
public class AiRunStatsQuery {
    /**
     * 统计窗口开始时间（为空默认结束时间前 7 天）
     */
    private LocalDateTime startTime;
    /**
     * 统计窗口结束时间（为空默认当前时间）
     */
    private LocalDateTime endTime;
    /**
     * 场景键（为空统计全部场景）
     */
    private String sceneKey;
}

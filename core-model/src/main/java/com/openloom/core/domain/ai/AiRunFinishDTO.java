package com.openloom.core.domain.ai;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

/**
 * AI生成任务结束/中断入参
 */
@Data
public class AiRunFinishDTO {
    /**
     * 任务id
     */
    @NotNull(message = "参数[任务id]不能为空")
    private Long runId;
    /**
     * 结束状态（SUCCEEDED=正常结束，FAILED=失败，INTERRUPTED=被中断，TIMEOUT=超时）
     */
    @NotNull(message = "参数[结束状态]不能为空")
    private AiRunStatusEnum status;
    /**
     * 累计步骤数（为空时以已落库步骤数为准）
     */
    private Integer stepCount;
    /**
     * 输入token累计（仅精确usage）
     */
    private Integer inputTokens;
    /**
     * 输出token累计（仅精确usage）
     */
    private Integer outputTokens;
    /**
     * 失败归因分类（失败时有值）
     */
    private AiRunFailCategoryEnum failCategory;
    /**
     * 失败详情
     */
    private String errorMessage;
}

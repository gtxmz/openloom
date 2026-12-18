package com.openloom.core.domain.ai;

import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.Min;
import org.noear.solon.validation.annotation.NotNull;

import java.time.LocalDateTime;

/**
 * AI生成步骤入参（单个步骤）
 */
@Data
public class AiRunStepDTO {
    /**
     * 步骤序号（任务内从1开始递增）
     */
    @NotNull(message = "参数[步骤序号]不能为空")
    @Min(value = 1, message = "参数[步骤序号]不能小于1")
    private Integer seq;
    /**
     * 步骤类型（MODEL=模型调用，TOOL=工具调用，VALIDATE=校验，PLAN=结构计划，NOTICE=提示）
     */
    @NotNull(message = "参数[步骤类型]不能为空")
    private AiRunStepKindEnum kind;
    /**
     * 步骤名称（工具名或步骤标识）
     */
    @Length(max = 100, message = "参数[步骤名称]长度不能大于100")
    private String name;
    /**
     * 步骤标题（时间线展示用）
     */
    @Length(max = 200, message = "参数[步骤标题]长度不能大于200")
    private String title;
    /**
     * 步骤摘要（结果概要）
     */
    private String summary;
    /**
     * 步骤载荷（JSON，按步骤类型由场景解释）
     */
    private String payload;
    /**
     * 步骤状态
     */
    private AiRunStepStatusEnum status;
    /**
     * 开始时间
     */
    private LocalDateTime startedAt;
    /**
     * 结束时间
     */
    private LocalDateTime endedAt;
    /**
     * 耗时毫秒
     */
    private Integer durationMs;
    /**
     * 输入token（仅模型调用步骤，精确usage）
     */
    private Integer inputTokens;
    /**
     * 输出token（仅模型调用步骤，精确usage）
     */
    private Integer outputTokens;
    /**
     * 错误详情
     */
    private String errorMessage;
    /**
     * 模型正文（仅模型调用步骤，超长由前端截断）
     */
    private String content;
    /**
     * 模型思考过程（仅模型调用步骤，超长由前端截断）
     */
    private String reasoning;
    /**
     * 工具入参快照（仅工具步骤，JSON字符串，超长由前端截断）
     */
    private String input;
}

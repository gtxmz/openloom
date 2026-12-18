package com.openloom.core.domain.ai;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI生成步骤出参
 */
@Data
public class AiRunStepListDTO {
    /**
     * 步骤id
     */
    private Long id;
    /**
     * 所属任务id
     */
    private Long runId;
    /**
     * 步骤序号
     */
    private Integer seq;
    /**
     * 步骤类型
     */
    private AiRunStepKindEnum kind;
    /**
     * 步骤名称
     */
    private String name;
    /**
     * 步骤标题
     */
    private String title;
    /**
     * 步骤摘要
     */
    private String summary;
    /**
     * 步骤载荷（JSON）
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
     * 输入token（仅模型调用步骤）
     */
    private Integer inputTokens;
    /**
     * 输出token（仅模型调用步骤）
     */
    private Integer outputTokens;
    /**
     * 错误详情
     */
    private String errorMessage;
    /**
     * 模型正文（仅模型调用步骤）
     */
    private String content;
    /**
     * 模型思考过程（仅模型调用步骤）
     */
    private String reasoning;
    /**
     * 工具入参快照（仅工具步骤，JSON字符串）
     */
    private String inputPayload;
}

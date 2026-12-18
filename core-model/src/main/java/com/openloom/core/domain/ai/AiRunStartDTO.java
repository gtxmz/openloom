package com.openloom.core.domain.ai;

import lombok.Data;

/**
 * AI生成任务启动出参（含场景策略与模型能力，供前端启动循环）
 */
@Data
public class AiRunStartDTO {
    /**
     * 任务id
     */
    private Long runId;
    /**
     * 场景键
     */
    private String sceneKey;
    /**
     * 业务类型
     */
    private String bizType;
    /**
     * 业务对象id
     */
    private Long bizId;
    /**
     * 使用的对话模型id
     */
    private Long modelId;
    /**
     * 模型标识
     */
    private String modelName;
    /**
     * 系统提示词
     */
    private String systemPrompt;
    /**
     * 单次任务步数上限
     */
    private Integer maxSteps;
    /**
     * 单次任务token上限
     */
    private Integer maxTokensPerRun;
    /**
     * 工具白名单（逗号分隔工具id，空表示全部可用）
     */
    private String toolWhitelist;
    /**
     * 策略覆盖（JSON）
     */
    private String policyJson;
    /**
     * 上下文窗口大小（token，可空）
     */
    private Integer contextWindow;
    /**
     * 是否支持工具调用
     */
    private Boolean supportTools;
    /**
     * 是否支持流式输出
     */
    private Boolean supportStream;
    /**
     * 父任务id（续跑时指向上一轮任务，首轮为空）
     */
    private Long parentRunId;
    /**
     * 续跑层级（沿父链计数，首轮为1）
     */
    private Integer sequence;
}

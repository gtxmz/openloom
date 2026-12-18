package com.openloom.core.domain.ai;

/**
 * AI 生成步骤类型
 */
public enum AiRunStepKindEnum {
    /**
     * 模型调用（一轮请求与回复）
     */
    MODEL,
    /**
     * 工具调用（工具边界产生，工具内部循环折叠为一步）
     */
    TOOL,
    /**
     * 校验（四档校验合并为一步，档位作为其结果属性）
     */
    VALIDATE,
    /**
     * 结构计划（presentPlan）
     */
    PLAN,
    /**
     * 提示信息（压缩、告警等非工具步骤）
     */
    NOTICE
}

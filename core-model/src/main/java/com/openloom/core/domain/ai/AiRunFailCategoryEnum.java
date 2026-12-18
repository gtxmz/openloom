package com.openloom.core.domain.ai;

/**
 * AI 生成失败归因分类
 */
public enum AiRunFailCategoryEnum {
    /**
     * 模型侧（上游返回错误、内容不合规、工具调用参数无法解析）
     */
    MODEL,
    /**
     * 工具侧（工具执行异常、目标定位失败）
     */
    TOOL,
    /**
     * 校验未通过（编译、类型、元数据、冒烟）
     */
    VALIDATE,
    /**
     * 平台边界（权限、场景禁用、能力不支持）
     */
    PLATFORM,
    /**
     * 预算耗尽（token 或步数达上限）
     */
    BUDGET
}

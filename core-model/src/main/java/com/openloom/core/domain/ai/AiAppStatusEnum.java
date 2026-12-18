package com.openloom.core.domain.ai;

/**
 * AI应用状态
 */
public enum AiAppStatusEnum {
    /**
     * 草稿（不可被聊天组件选用）
     */
    DRAFT,
    /**
     * 已发布（可被动态页面的聊天组件选用）
     */
    PUBLISHED
}

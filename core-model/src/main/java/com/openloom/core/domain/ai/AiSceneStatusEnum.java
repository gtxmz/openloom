package com.openloom.core.domain.ai;

/**
 * AI 生成场景配置的版本状态
 */
public enum AiSceneStatusEnum {
    /**
     * 草稿（已修改未发布，生成任务不读取）
     */
    DRAFT,
    /**
     * 已发布（生成任务读取该版本的配置快照）
     */
    PUBLISHED,
    /**
     * 已归档（历史发布版本被新版本替换后归档）
     */
    ARCHIVED
}

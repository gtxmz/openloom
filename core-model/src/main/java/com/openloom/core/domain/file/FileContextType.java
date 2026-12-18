package com.openloom.core.domain.file;

/**
 * 文件上下文类型
 */
public enum FileContextType {
    /**
     * 流程实例（保存/迁移时归一化为 BIZ_DATA）
     */
    FLOW,
    /**
     * 业务数据行（已保存的真实数据）
     */
    BIZ_DATA,
    /**
     * 业务数据草稿（创建模式尚未保存数据行）
     */
    BIZ_DATA_DRAFT,
    /**
     * 动态页面（含匿名分享页）
     */
    PAGE
}

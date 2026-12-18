package com.openloom.core.domain.ai;

/**
 * 知识块图片来源
 */
public enum AiImageSourceEnum {
    /**
     * 内嵌图片（已保存到文件服务，通过图片id访问）
     */
    EMBED,
    /**
     * 外链图片（文档中引用的http(s)地址）
     */
    URL
}

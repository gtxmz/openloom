package com.openloom.core.domain.msg;

/**
 * 消息推送能力。
 * <p>仅涵盖多厂商公共子集：文本、媒体、基础卡片、撤回。图文（news）与素材图文（mpnews）
 * 是企业微信独有能力，不在本枚举中，由具体实现的专有方法提供。</p>
 */
public enum PushCapability {
    /**
     * 文本消息
     */
    TEXT,
    /**
     * Markdown 消息
     */
    MARKDOWN,
    /**
     * 媒体消息（图片、语音、视频、文件）
     */
    MEDIA,
    /**
     * 基础卡片（标题 + 描述 + 跳转 + 单按钮）
     */
    CARD,
    /**
     * 撤回消息
     */
    RECALL
}

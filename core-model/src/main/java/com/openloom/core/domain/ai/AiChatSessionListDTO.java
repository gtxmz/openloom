package com.openloom.core.domain.ai;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI聊天会话列表出参
 */
@Data
public class AiChatSessionListDTO {
    /**
     * 会话id
     */
    private Long id;
    /**
     * 所属应用id
     */
    private Long appId;
    /**
     * 发起对话的动态页面id
     */
    private Long pageId;
    /**
     * 会话标题（取首问前若干字符）
     */
    private String title;
    /**
     * 最后对话时间
     */
    private LocalDateTime lastTime;
    /**
     * 会话创建时间
     */
    private LocalDateTime createTime;
}

package com.openloom.core.domain.ai;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI聊天记录会话列表出参（管理端）
 */
@Data
public class AiChatRecordListDTO {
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
     * 会话归属用户id
     */
    private Long userId;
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
    /**
     * 会话归属用户姓名（sys_user查无时回退sys_admin超管，查询后回填）
     */
    private String userName;
    /**
     * 消息条数（查询后回填）
     */
    private Long messageCount;
}

package com.openloom.core.domain.ai;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * AI聊天消息出参
 */
@Data
public class SysAiChatMessageDTO {
    /**
     * 消息id
     */
    private Long id;
    /**
     * 所属会话id
     */
    private Long sessionId;
    /**
     * 消息序号（会话内从0开始递增）
     */
    private Integer seq;
    /**
     * 消息角色（USER=用户，ASSISTANT=AI助手）
     */
    private AiChatRoleEnum role;
    /**
     * 消息文本内容
     */
    private String content;
    /**
     * 检索引用（含命中块与配图，仅助手消息）
     */
    private List<SysAiChatReference> references;
    /**
     * 推理内容（仅助手消息且上游返回时）
     */
    private String reasoning;
    /**
     * 生成该消息的模型标识
     */
    private String modelName;
    /**
     * 消息状态（OK=正常完成，INTERRUPTED=被中断，ERROR=出错）
     */
    private AiChatMessageStatusEnum status;
    /**
     * 消息创建时间
     */
    private LocalDateTime createTime;
}

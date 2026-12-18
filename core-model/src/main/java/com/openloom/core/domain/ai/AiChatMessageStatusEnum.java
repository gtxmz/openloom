package com.openloom.core.domain.ai;

/**
 * 聊天消息状态
 */
public enum AiChatMessageStatusEnum {
    /**
     * 正常完成
     */
    OK,
    /**
     * 被中断（用户主动断开或流未正常结束，内容为已接收的部分）
     */
    INTERRUPTED,
    /**
     * 出错（上游调用失败等）
     */
    ERROR
}

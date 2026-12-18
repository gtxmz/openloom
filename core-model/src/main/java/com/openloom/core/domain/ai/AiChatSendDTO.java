package com.openloom.core.domain.ai;

import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * AI对话发送入参
 */
@Data
public class AiChatSendDTO {
    /**
     * 发起对话的动态页面id（权限校验用）
     */
    @NotNull(message = "参数[动态页面]不能为空")
    private Long pageId;
    /**
     * AI应用id
     */
    @NotNull(message = "参数[AI应用]不能为空")
    private Long appId;
    /**
     * 会话id（为空时新建会话）
     */
    private Long sessionId;
    /**
     * 用户提问内容
     */
    @NotBlank(message = "参数[提问内容]不能为空")
    @Length(max = 4000, message = "参数[提问内容]长度不能大于4000")
    private String content;
}

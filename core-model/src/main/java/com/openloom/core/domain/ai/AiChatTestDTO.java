package com.openloom.core.domain.ai;

import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * AI应用试聊入参（管理端调试用，不落会话）
 */
@Data
public class AiChatTestDTO {
    /**
     * AI应用id（草稿与已发布均可试聊）
     */
    @NotNull(message = "参数[AI应用]不能为空")
    private Long appId;
    /**
     * 提问内容
     */
    @NotBlank(message = "参数[提问内容]不能为空")
    @Length(max = 4000, message = "参数[提问内容]长度不能大于4000")
    private String content;
}

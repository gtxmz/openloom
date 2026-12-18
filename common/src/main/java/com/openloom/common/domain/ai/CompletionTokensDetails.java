package com.openloom.common.domain.ai;

import lombok.Data;

@Data
public class CompletionTokensDetails {
    /**
     * 模型输出的音频转换为 Token 后的长度
     */
    private Integer audio_tokens;
    /**
     * 模型思考过程转换为 Token 后的长度
     */
    private Integer reasoning_tokens;
    /**
     * 视觉类模型或多模态模型输出的文本转换为 Token 后的长度
     */
    private Integer text_tokens;
}

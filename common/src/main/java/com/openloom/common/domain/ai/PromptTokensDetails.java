package com.openloom.common.domain.ai;

import lombok.Data;

@Data
public class PromptTokensDetails {
    /**
     * 多模态模型输入的音频转换为 Token 后的长度
     */
    private Integer audio_tokens;
    /**
     * 多模态模型输入的文本转换为 Token 后的长度
     */
    private Integer text_tokens;
    /**
     * 视觉类或多模态模型输入的视频（图片列表形式或视频文件）转换为 Token 后的长度
     * 如果输入的是视频文件，则video_tokens 不包含音频的 Token，音频的 Token 在audio_tokens中体现
     */
    private Integer video_tokens;
    /**
     * 视觉类或多模态模型输入的图片转换为 Token 后的长度
     */
    private Integer image_tokens;
    /**
     * 命中 Cache 的 Token 数
     */
    private Integer cached_tokens;
}

package com.openloom.common.domain.ai;

import com.openloom.common.annotation.JsonField;
import lombok.Data;

import java.util.List;

/**
 * 对话模型流式响应分片（OpenAI兼容协议的chat.completion.chunk）
 */
@Data
public class ChatStreamChunk {
    /**
     * 本次调用的唯一标识符
     */
    private String id;
    /**
     * 始终为chat.completion.chunk
     */
    private String object;
    /**
     * 本次chat请求被创建时的时间戳
     */
    private Long created;
    /**
     * 本次chat请求使用的模型名称
     */
    private String model;
    /**
     * 模型生成内容的分片数组
     */
    private List<StreamChoice> choices;
    /**
     * 本次chat请求使用的 Token 信息（部分上游仅最后一个分片携带）
     */
    private Usage usage;

    /**
     * 流式响应的选项分片
     */
    @Data
    public static class StreamChoice {
        /**
         * 当前分片在choices数组中的序列编号
         */
        private Integer index;
        /**
         * 本分片的增量内容
         */
        private StreamDelta delta;
        /**
         * 结束原因（生成中为null，因触发stop条件或自然停止输出时为stop，因生成长度过长而结束为length）
         */
        private String finish_reason;
    }

    /**
     * 流式响应的增量内容
     */
    @Data
    public static class StreamDelta {
        /**
         * 消息的角色（仅首个分片携带）
         */
        private String role;
        /**
         * 增量文本内容
         */
        private String content;
        /**
         * 增量推理内容（部分推理模型携带）
         */
        private String reasoning_content;
        /**
         * 工具调用增量（模型决定调用工具时携带，按index聚合函数名与参数JSON片段）
         */
        @JsonField(name = "tool_calls")
        private List<ToolCall> toolCalls;
    }
}

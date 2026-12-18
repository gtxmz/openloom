package com.openloom.common.domain.ai;

import com.openloom.common.annotation.JsonField;
import lombok.Data;

import java.util.List;

@Data
public class Message {
    /**
     * 消息的角色（system/user/assistant/tool）
     */
    private String role;
    /**
     * 发送给模型或者模型响应的文本内容
     * 如果是图片或视频，则content是List<Object>类型
     * 其中的Object包含TextMessage、ImageMessage、VideoMessage、ImageListMessage中的一个或多个
     * 如果是文本模型，则content就是字符串类型
     */
    private Object content;
    /**
     * 模型请求发起的工具调用（assistant消息回填用，可空；JSON键名按OpenAI协议tool_calls）
     */
    @JsonField(name = "tool_calls")
    private List<ToolCall> toolCalls;
    /**
     * 工具结果对应的调用ID（role=tool消息必填，可空；JSON键名按OpenAI协议tool_call_id）
     */
    @JsonField(name = "tool_call_id")
    private String toolCallId;
}

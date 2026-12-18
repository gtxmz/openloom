package com.openloom.common.domain.ai;

import lombok.Data;
import com.openloom.common.annotation.JsonField;

import java.math.BigDecimal;
import java.util.List;

@Data
public class ModelRequest {
    private String model;
    private List<Message> messages;
    private Boolean stream;
    /**
     * 采样温度（可空，为空时序列化不输出该字段，由上游或模型默认）
     */
    private BigDecimal temperature;
    /**
     * 核采样（可空，为空时序列化不输出该字段，由上游或模型默认；JSON键名按OpenAI协议top_p）
     */
    @JsonField(name = "top_p")
    private BigDecimal topP;
    /**
     * 单次生成最大token数（可空，为空时序列化不输出该字段，由上游或模型默认；JSON键名按OpenAI协议max_tokens）
     */
    @JsonField(name = "max_tokens")
    private Integer maxTokens;
    /**
     * 流式附加选项（可空，为空时序列化不输出该字段；JSON键名按OpenAI协议stream_options）
     */
    @JsonField(name = "stream_options")
    private StreamOptions streamOptions;
    /**
     * 可调用的工具定义（可空，为空时序列化不输出该字段；仅模型开启工具调用能力时携带）
     */
    private List<ToolDef> tools;
    /**
     * 工具选择策略（可空，为空时序列化不输出该字段，由上游按默认auto处理；JSON键名按OpenAI协议tool_choice）
     */
    @JsonField(name = "tool_choice")
    private String toolChoice;
}

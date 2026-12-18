package com.openloom.common.domain.ai;

import lombok.Data;
import com.openloom.common.annotation.JsonField;

/**
 * 对话模型流式请求选项（OpenAI兼容协议的stream_options）
 */
@Data
public class StreamOptions {
    /**
     * 是否在流末尾回传token用量（开启后上游在流结束前返回usage分片；不支持的上游忽略该参数）
     */
    @JsonField(name = "include_usage")
    private Boolean includeUsage;
}

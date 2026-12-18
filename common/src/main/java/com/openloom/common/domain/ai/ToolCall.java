package com.openloom.common.domain.ai;

import lombok.Data;

/**
 * 模型的工具调用（流式分片与回填消息共用）
 * <p>流式分片按index聚合函数名与参数JSON片段；回填assistant消息时不携带index</p>
 */
@Data
public class ToolCall {
    /**
     * 工具调用ID（上游生成，用于role=tool消息回填关联）
     */
    private String id;
    /**
     * 调用类型，固定为function
     */
    private String type;
    /**
     * 调用在本次响应中的序号（仅流式分片携带，回填消息时序列化不输出）
     */
    private Integer index;
    /**
     * 函数调用
     */
    private Function function;

    /**
     * 函数调用内容
     */
    @Data
    public static class Function {
        /**
         * 工具名（流式分片可能只有首个分片携带）
         */
        private String name;
        /**
         * 参数JSON文本（流式分片为增量片段，需按index拼接）
         */
        private String arguments;
    }
}
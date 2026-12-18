package com.openloom.common.domain.ai;

import lombok.Data;

import java.util.List;

@Data
public class ModelResponse {
    /**
     * 本次调用的唯一标识符
     */
    private String id;
    /**
     * 始终为chat.completion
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
     * 模型生成内容的数组，可以包含一个或多个choices对象
     */
    private List<Choice> choices;
    /**
     * 本次chat请求使用的 Token 信息
     */
    private Usage usage;
}

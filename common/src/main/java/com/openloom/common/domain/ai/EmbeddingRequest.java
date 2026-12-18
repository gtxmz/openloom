package com.openloom.common.domain.ai;

import lombok.Data;

import java.util.List;

@Data
public class EmbeddingRequest {
    /**
     * 模型标识（如 text-embedding-3-small）
     */
    private String model;
    /**
     * 要向量化的输入文本，可以是一条或多条
     */
    private List<String> input;
}

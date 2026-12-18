package com.openloom.common.domain.ai;

import lombok.Data;

import java.util.List;

@Data
public class EmbeddingResponse {
    /**
     * 本次调用的唯一标识符
     */
    private String id;
    /**
     * 始终为list
     */
    private String object;
    /**
     * 本次向量化使用的模型名称
     */
    private String model;
    /**
     * 向量化结果数组
     */
    private List<EmbeddingData> data;
    /**
     * 本次请求使用的 Token 信息
     */
    private Usage usage;

    @Data
    public static class EmbeddingData {
        /**
         * 始终为embedding
         */
        private String object;
        /**
         * 向量数据（float32精度的数值列表）
         */
        private List<Float> embedding;
        /**
         * 对应输入数组中的下标
         */
        private Integer index;
    }
}

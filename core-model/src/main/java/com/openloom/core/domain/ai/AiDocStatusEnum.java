package com.openloom.core.domain.ai;

/**
 * 知识库文档编码状态
 */
public enum AiDocStatusEnum {
    /**
     * 待编码（刚上传，等待后台处理）
     */
    PENDING,
    /**
     * 编码中（解析、分块、向量化进行中）
     */
    ENCODING,
    /**
     * 编码完成（可被检索命中）
     */
    READY,
    /**
     * 编码失败（可重新编码）
     */
    FAILED
}

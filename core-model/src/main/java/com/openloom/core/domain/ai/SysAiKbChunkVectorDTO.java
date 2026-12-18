package com.openloom.core.domain.ai;

import lombok.Data;

/**
 * 知识块向量投影（索引构建与全量精确检索时分页读取，仅取id与向量，避免加载文本内容）
 */
@Data
public class SysAiKbChunkVectorDTO {
    /**
     * 知识块id
     */
    private Long id;
    /**
     * 向量（float32小端字节的base64编码）
     */
    private String vector;
}

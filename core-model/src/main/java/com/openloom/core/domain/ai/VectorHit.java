package com.openloom.core.domain.ai;

/**
 * 向量检索命中结果
 *
 * @param chunkId 命中的知识块id
 * @param score   相似度得分（余弦相似度，越大越相关）
 */
public record VectorHit(Long chunkId, double score) {
}

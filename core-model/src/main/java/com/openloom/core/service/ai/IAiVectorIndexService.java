package com.openloom.core.service.ai;

import com.openloom.core.domain.ai.VectorHit;
import org.jspecify.annotations.NonNull;

import java.util.List;

/**
 * AI向量索引服务
 * 向量与文本以关系库为权威数据，内存HNSW索引为可再生的派生结构，索引快照经文件服务托管（多实例共享、可由库数据重建）
 */
public interface IAiVectorIndexService {
    /**
     * 知识库向量数据变化后触发索引快照预热（异步构建并发布；失败不影响业务数据，下次检索自动兜底重建）
     *
     * @param kbId 知识库id
     */
    void warmup(Long kbId);

    /**
     * 使知识库内存索引失效（下次检索时按最新指纹重新加载或重建）
     *
     * @param kbId 知识库id
     */
    void invalidate(Long kbId);

    /**
     * 释放快照文件（知识库删除后调用：删除无其他引用的快照文件，跨库/跨租户内容共享时不误删）
     *
     * @param fileId 快照文件id，可为null
     */
    void releaseSnapshotFile(Long fileId);

    /**
     * 向量相似度检索
     * 索引快照未就绪或重建期间自动降级为全量精确计算，保证检索结果始终基于当前库数据
     *
     * @param kbId        知识库id
     * @param queryVector 查询向量（float32）
     * @param topK        返回条数上限
     * @param minScore    最低相似度（低于该值的命中被过滤）
     * @return 命中的知识块列表（按相似度降序）
     */
    @NonNull
    List<VectorHit> search(Long kbId, float[] queryVector, int topK, double minScore);
}

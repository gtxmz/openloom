package com.openloom.core.service.ai;

import com.openloom.core.domain.ai.SysAiModelEntity;

import java.util.List;

/**
 * AI文档编码处理服务
 * 负责文档「解析→分块→向量化→落库」的后台流水线，以文档为单位CAS幂等执行，跨实例并发安全
 */
public interface IAiDocProcessService {
    /**
     * 异步触发文档编码（后台线程执行，自动透传公司/租户上下文）
     *
     * @param docId  文档id
     * @param compId 公司/租户id
     */
    void triggerEncode(Long docId, Long compId);

    /**
     * 同步执行文档编码（要求当前上下文已具备公司/租户）
     *
     * @param docId 文档id
     */
    void encode(Long docId);

    /**
     * 知识库配置变更后重建
     * 将库内所有非编码中的文档重置为待编码，并逐个重新排队编码
     *
     * @param kbId 知识库id
     */
    void triggerKbReencode(Long kbId);

    /**
     * 删除文档的编码数据（知识块与块关联图片行；涉及的知识库向量版本递增）
     *
     * @param docIds 文档id列表
     */
    void deleteByDocs(List<Long> docIds);

    /**
     * 删除知识库的全部编码数据（知识块与块关联图片行，并释放内存索引）
     *
     * @param kbId 知识库id
     */
    void deleteByKb(Long kbId);

    /**
     * 单条文本向量化（供检索等场景使用，失败自动重试）
     *
     * @param model 向量化模型
     * @param text  待向量化文本
     * @return 向量（float32）
     */
    float[] embedText(SysAiModelEntity model, String text);
}

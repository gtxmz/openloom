package com.openloom.core.service.bizData;

import com.openloom.core.domain.bizData.SysBizDataDraftEntity;

/**
 * 业务数据草稿服务：为创建模式（含发起流程）提供临时文件上下文
 */
public interface IBizDataDraftService {

    /**
     * 创建业务数据草稿，返回草稿ID（24小时有效）
     *
     * @param businessId 业务ID
     * @param modelId    数据模型ID
     * @return 草稿ID
     */
    Long prepareDraft(Long businessId, Long modelId);

    /**
     * 将草稿下的文件上下文迁移到真实业务数据行，并删除草稿
     *
     * @param draftId 草稿ID
     * @param modelId 数据模型ID
     * @param dataId  业务数据ID
     */
    void migrateToData(Long draftId, Long modelId, Long dataId);

    /**
     * 按ID查询草稿
     *
     * @param draftId 草稿ID
     * @return 草稿实体；不存在时为null
     */
    SysBizDataDraftEntity getById(Long draftId);

    /**
     * 清理已过期的业务数据草稿（由定时任务调用）
     */
    void cleanExpiredDrafts();
}

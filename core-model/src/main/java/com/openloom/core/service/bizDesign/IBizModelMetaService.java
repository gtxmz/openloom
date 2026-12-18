package com.openloom.core.service.bizDesign;

import com.openloom.core.domain.bizDesign.ModelMeta;

/**
 * 数据模型聚合元数据读取入口：按模型ID返回模型行+字段行+子模型行。
 * <p>供权限/字段过滤等跨模块能力读取模型元数据，实现留在设计域。</p>
 */
public interface IBizModelMetaService {
    /**
     * 按模型ID取聚合元数据（模型行+字段行+子模型行）
     *
     * @param modelId 数据模型ID
     * @return 聚合元数据；模型不存在时为 null
     */
    ModelMeta getMeta(Long modelId);
}

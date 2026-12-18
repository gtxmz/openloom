package com.openloom.core.domain.ai;

import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * AI模型分页查询条件
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class AiModelQuery extends SortPageInfo {
    /**
     * 模型名称（模糊匹配）
     */
    private String name;
    /**
     * 模型类型（DIALOG=对话模型，EMBEDDING=向量化模型）
     */
    private AiModelTypeEnum type;
    /**
     * 是否启用
     */
    private Boolean enabled;
}

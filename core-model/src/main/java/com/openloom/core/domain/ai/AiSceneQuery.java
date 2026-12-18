package com.openloom.core.domain.ai;

import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * AI生成场景分页查询条件
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class AiSceneQuery extends SortPageInfo {
    /**
     * 场景键（模糊匹配）
     */
    private String sceneKey;
    /**
     * 场景名称（模糊匹配）
     */
    private String name;
    /**
     * 是否启用
     */
    private Boolean enabled;
}

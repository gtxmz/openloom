package com.openloom.core.domain.ai;

import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * AI应用分页查询条件
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class AiAppQuery extends SortPageInfo {
    /**
     * 应用名称（模糊匹配）
     */
    private String name;
    /**
     * 应用状态（DRAFT=草稿，PUBLISHED=已发布）
     */
    private AiAppStatusEnum status;
}

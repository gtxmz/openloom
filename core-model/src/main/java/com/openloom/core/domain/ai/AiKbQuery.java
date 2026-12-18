package com.openloom.core.domain.ai;

import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * AI知识库分页查询条件
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class AiKbQuery extends SortPageInfo {
    /**
     * 知识库名称（模糊匹配）
     */
    private String name;
}

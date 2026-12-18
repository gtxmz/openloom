package com.openloom.core.domain.ai;

import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * AI聊天会话分页查询条件
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class AiChatSessionQuery extends SortPageInfo {
    /**
     * 动态页面id（可空，过滤条件）
     */
    private Long pageId;
    /**
     * AI应用id（可空，过滤条件）
     */
    private Long appId;
}

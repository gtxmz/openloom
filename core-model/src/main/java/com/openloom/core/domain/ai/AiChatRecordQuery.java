package com.openloom.core.domain.ai;

import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * AI聊天记录分页查询条件（管理端）
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class AiChatRecordQuery extends SortPageInfo {
    /**
     * AI应用id（必填，按应用维度查询）
     */
    private Long appId;
    /**
     * 会话标题（可空，模糊匹配）
     */
    private String title;
    /**
     * 会话归属用户id（可空，精确匹配）
     */
    private Long userId;
}

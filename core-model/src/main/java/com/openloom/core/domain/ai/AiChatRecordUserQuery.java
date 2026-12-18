package com.openloom.core.domain.ai;

import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * AI聊天记录人员筛选项分页查询条件（管理端）
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class AiChatRecordUserQuery extends SortPageInfo {
    /**
     * AI应用id（必填，按应用维度枚举有会话的用户）
     */
    private Long appId;
    /**
     * 用户姓名或账号关键字（可空，模糊匹配，基于应用下全部有会话用户搜索）
     */
    private String keyword;
}

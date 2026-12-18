package com.openloom.core.domain.ai;

import lombok.Data;

/**
 * AI聊天记录人员筛选项出参（管理端）
 */
@Data
public class AiChatRecordUserDTO {
    /**
     * 用户id
     */
    private Long userId;
    /**
     * 用户姓名（sys_user查无时回退sys_admin超管，均无者为空）
     */
    private String userName;
    /**
     * 用户账号（sys_user查无时回退sys_admin超管，均无者为空）
     */
    private String account;
}

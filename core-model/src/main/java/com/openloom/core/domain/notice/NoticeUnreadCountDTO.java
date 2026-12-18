package com.openloom.core.domain.notice;

import lombok.Data;

/**
 * 当前用户的未读公告/消息数量
 */
@Data
public class NoticeUnreadCountDTO {
    /**
     * 未读的公告数量
     */
    private Long announcementCount = 0L;
    /**
     * 未读的消息通知数量
     */
    private Long messageCount = 0L;
}

package com.openloom.core.domain.notice;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 通知接收人分页查询参数（管理端，校验风格与NoticePageSortQuery一致）
 */
@Data
@EqualsAndHashCode(callSuper = false)
public class NoticeRecipientPageQuery {
    /**
     * 通知ID
     */
    @NotNull(message = "通知ID不能为空")
    private Long noticeId;
    /**
     * 页码
     */
    @NotNull(message = "页码不能为空")
    private Integer pageNum;
    /**
     * 每页行数
     */
    @NotNull(message = "每页行数不能为空")
    private Integer pageSize;
    /**
     * 工号模糊搜索（LIKE %xxx%，可选，空不过滤）
     */
    private String account;
    /**
     * 姓名模糊搜索（LIKE %xxx%，可选，空不过滤）
     */
    private String name;
}

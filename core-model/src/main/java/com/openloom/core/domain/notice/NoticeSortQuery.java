package com.openloom.core.domain.notice;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.core.kernel.common.Sort;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

@EqualsAndHashCode(callSuper = true)
@Data
public class NoticeSortQuery extends Sort {
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private NoticeType type;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Boolean urgent;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.RANGE_CLOSED)
    private List<LocalDateTime> urgentExp;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Boolean top;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Boolean enable;
    /**
     * 已读筛选（仅用户端列表 getPageList 使用）：false=只看未读，true=只看已读，null=全部。
     * <p>已读由 sys_notice_user 接收行的 is_read 存在性判定，不是 sys_notice 的列，
     * 故不加注解、不参与 whereObject，由 getPageList 手工拼 EXISTS 条件。</p>
     */
    private Boolean read;
}

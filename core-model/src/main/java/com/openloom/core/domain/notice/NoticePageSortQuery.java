package com.openloom.core.domain.notice;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.noear.solon.validation.annotation.NotNull;

@EqualsAndHashCode(callSuper = true)
@Data
public class NoticePageSortQuery extends NoticeSortQuery {
    @NotNull(message = "页码不能为空")
    private Integer pageNum;
    @NotNull(message = "每页行数不能为空")
    private Integer pageSize;
}

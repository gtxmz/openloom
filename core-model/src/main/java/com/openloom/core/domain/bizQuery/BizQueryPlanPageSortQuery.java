package com.openloom.core.domain.bizQuery;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 查询方案分页查询条件。
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class BizQueryPlanPageSortQuery extends BizQueryPlanSortQuery {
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
}

package com.openloom.core.domain.bizQuery;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.core.kernel.common.Sort;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 查询方案列表筛选条件。
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class BizQueryPlanSortQuery extends Sort {
    /**
     * 数据模型ID
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Long modelId;
    /**
     * 读场景
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private String scene;
    /**
     * 查询方式
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private String mode;
    /**
     * 绑定的查询脚本ID
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Long scriptId;
    /**
     * 是否启用
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Boolean enabled;
}

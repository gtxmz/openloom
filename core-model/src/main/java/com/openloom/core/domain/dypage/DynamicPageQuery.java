package com.openloom.core.domain.dypage;

import com.easy.query.core.annotation.EasyWhereCondition;
import lombok.Data;

@Data
public class DynamicPageQuery {
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String name;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Boolean enable;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Boolean shareable;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Boolean shareLoginRequired;
}

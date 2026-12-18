package com.openloom.core.domain.security;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

@EqualsAndHashCode(callSuper = true)
@Data
public class TokenQuery extends SortPageInfo {
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String token;
    private String user;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String allowedIpList;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.RANGE_CLOSED)
    private List<LocalDateTime> overdueTime;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Boolean enable;
}

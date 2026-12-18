package com.openloom.core.domain.log;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.core.kernel.common.SortPageInfo;
import com.openloom.core.domain.security.LoginEventType;
import com.openloom.core.domain.security.LoginMethod;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

@EqualsAndHashCode(callSuper = true)
@Data
public class SysLoginLogQuery extends SortPageInfo {
    private String userName;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String ip;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String browser;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private LoginMethod loginMethod;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private LoginEventType loginEvent;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.RANGE_CLOSED)
    private List<LocalDateTime> time;
}

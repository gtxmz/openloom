package com.openloom.core.domain.log;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

@EqualsAndHashCode(callSuper = true)
@Data
public class SysErrorLogQuery extends SortPageInfo {
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Long id;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String stackTrace;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.RANGE_CLOSED)
    private List<LocalDateTime> createTime;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Long traceId;
    private String user;
}

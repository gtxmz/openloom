package com.openloom.core.domain.task;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

@EqualsAndHashCode(callSuper = true)
@Data
public class TaskQuery extends SortPageInfo {
    @EasyWhereCondition
    private String name;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Boolean enable;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.RANGE_CLOSED)
    private List<LocalDateTime> lastRunTime;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.RANGE_CLOSED)
    private List<LocalDateTime> nextRunTime;
    private String user;
    private String company;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private String scheduleMode;
}

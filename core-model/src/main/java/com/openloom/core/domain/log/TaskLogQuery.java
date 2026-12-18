package com.openloom.core.domain.log;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

@EqualsAndHashCode(callSuper = true)
@Data
public class TaskLogQuery extends SortPageInfo {
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Long taskId;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Integer nodeId;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String name;
    private String user;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.RANGE_CLOSED)
    private List<Long> cost;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Boolean success;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.RANGE_CLOSED)
    private List<LocalDateTime> time;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String machineIp;
}

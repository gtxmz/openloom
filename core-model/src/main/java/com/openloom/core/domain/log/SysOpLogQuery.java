package com.openloom.core.domain.log;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

@EqualsAndHashCode(callSuper = true)
@Data
public class SysOpLogQuery  extends SortPageInfo {
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String url;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Long traceId;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String module;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private BusinessType businessType;
    private String user;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String ip;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Boolean success;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.RANGE_CLOSED)
    private List<LocalDateTime> time;
    @EasyWhereCondition(type = EasyWhereCondition.Condition.RANGE_CLOSED)
    private List<Long> cost;
}

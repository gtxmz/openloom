package com.openloom.core.domain.log;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.common.constant.HttpMethodEnum;
import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

import static com.easy.query.core.annotation.EasyWhereCondition.Condition.*;

@EqualsAndHashCode(callSuper = true)
@Data
public class SysReqLogQuery extends SortPageInfo {
    @EasyWhereCondition(type = EQUAL)
    private Long configId;
    @EasyWhereCondition(type = LIKE)
    private String code;
    @EasyWhereCondition(type = LIKE)
    private String name;
    @EasyWhereCondition(type = LIKE)
    private String url;
    @EasyWhereCondition(type = EQUAL)
    private HttpMethodEnum method;
    @EasyWhereCondition(type = EQUAL)
    private Integer httpStatus;
    @EasyWhereCondition(type = EQUAL)
    private Boolean success;
    @EasyWhereCondition(type = RANGE_CLOSED)
    private List<LocalDateTime> time;
    @EasyWhereCondition(type = RANGE_CLOSED)
    private List<Long> cost;
    @EasyWhereCondition(type = RANGE_CLOSED)
    private List<Integer> retryCount;
    @EasyWhereCondition(type = EQUAL)
    private Boolean finish;
    private String user;
}

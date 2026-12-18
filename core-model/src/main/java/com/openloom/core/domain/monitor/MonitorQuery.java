package com.openloom.core.domain.monitor;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 系统监控历史分页查询
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class MonitorQuery extends SortPageInfo {
    /**
     * 采集节点ID
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Integer nodeId;
    /**
     * 采样时间范围（闭区间）
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.RANGE_CLOSED)
    private List<LocalDateTime> time;
}

package com.openloom.core.domain.task;

import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 任务触发协调记录查询条件
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class JobFireQuery extends SortPageInfo {
    /**
     * 任务标识（模糊）
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.LIKE)
    private String jobKey;
    /**
     * 用户任务ID
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private Long taskId;
    /**
     * 执行状态
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private String status;
    /**
     * 触发来源
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private String triggerType;
    /**
     * 调度语义
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.EQUAL)
    private String scheduleMode;
    /**
     * 计划触发时刻范围
     */
    @EasyWhereCondition(type = EasyWhereCondition.Condition.RANGE_CLOSED)
    private List<LocalDateTime> fireTime;
}

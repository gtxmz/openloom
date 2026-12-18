package com.openloom.core.domain.dataflow;

import com.openloom.dataflow.spi.DfOwnerTypeEnum;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import com.openloom.dataflow.spi.DfTriggerTypeEnum;
import com.easy.query.core.annotation.EasyWhereCondition;
import com.openloom.core.kernel.common.SortPageInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;

import static com.easy.query.core.annotation.EasyWhereCondition.Condition.EQUAL;
import static com.easy.query.core.annotation.EasyWhereCondition.Condition.LIKE;

/**
 * 运行记录查询条件（时间范围由服务端按 startTime/endTime 手工拼条件）。
 *
 * @since 0.0.1
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class SysDataFlowRunQuery extends SortPageInfo {
    /**
     * 宿主类型（API=动态接口；TASK=定时任务）
     */
    @EasyWhereCondition(type = EQUAL)
    private DfOwnerTypeEnum ownerType;
    /**
     * 宿主记录ID
     */
    @EasyWhereCondition(type = EQUAL)
    private Long ownerId;
    /**
     * 运行状态
     */
    @EasyWhereCondition(type = EQUAL)
    private DfRunStatusEnum status;
    /**
     * 触发类型
     */
    @EasyWhereCondition(type = EQUAL)
    private DfTriggerTypeEnum triggerType;
    /**
     * 运行身份用户名称（模糊）
     */
    @EasyWhereCondition(type = LIKE)
    private String operatorName;
    /**
     * 开始时间范围-起（含）
     */
    private java.time.LocalDateTime startTime;
    /**
     * 开始时间范围-止（含）
     */
    private java.time.LocalDateTime endTime;
}

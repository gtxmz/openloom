package com.openloom.core.domain.flow;

import lombok.Data;
import org.noear.solon.validation.annotation.Max;
import org.noear.solon.validation.annotation.Min;
import org.noear.solon.validation.annotation.NotNull;

import java.time.LocalDate;
import java.util.List;

/**
 * 我的待办/已办任务分页查询（固定查当前登录人）
 */
@Data
public class FlowTaskPageQuery {
    @NotNull(message = "页码不能为空")
    @Min(value = 1, message = "页码不能小于1")
    private Integer pageNum;
    @NotNull(message = "每页行数不能为空")
    @Min(value = 1, message = "每页行数不能小于1")
    @Max(value = 200, message = "每页行数不能大于200")
    private Integer pageSize;
    /**
     * 任务状态：PENDING待办（默认）/DONE已办
     */
    private String state;
    /**
     * 关键字（模糊匹配流程标题/节点名称）
     */
    private String keyword;
    /**
     * 实例状态（见 FlowConst.STATE_*，空不限；与任务状态 state 区分，详情页状态筛选用）
     */
    private String instanceState;
    /**
     * 所属业务（空不限，详情页「业务/工作流」筛选用）
     */
    private Long businessId;
    /**
     * 工作流ID（空不限，详情页「工作流名称」筛选用）
     */
    private Long workflowId;
    /**
     * 超时待办：true=仅查已到期未处理的待办（与 FlowTimeoutService 超时扫描口径同源，流程中心「超时流程」用）
     */
    private Boolean overdue;
    /**
     * 当前节点名称（模糊匹配实例表冗余的存活节点展示名，空不限，详情页「当前节点」筛选用）
     */
    private String currentNodeNames;
    /**
     * 创建日期范围（流程发起时间，yyyy-MM-dd 两元素数组，空不限，详情页「创建日期」筛选用）
     */
    private List<LocalDate> startDateRange;
    /**
     * 接收日期范围（任务到达时间，yyyy-MM-dd 两元素数组，空不限，详情页「接收日期」筛选用）
     */
    private List<LocalDate> receiveDateRange;
    /**
     * 操作时间范围（任务办结时间，yyyy-MM-dd 两元素数组，空不限，详情页「操作时间」筛选用，仅已办有意义）
     */
    private List<LocalDate> operateDateRange;
}

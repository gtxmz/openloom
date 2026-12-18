package com.openloom.core.domain.flow;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

import java.time.LocalDate;
import java.util.List;

/**
 * 管理端待办分页查询（超管按人员查看全租户待办）
 */
@Data
public class FlowAdminTaskPageQuery {
    @NotNull(message = "页码不能为空")
    private Integer pageNum;
    @NotNull(message = "每页行数不能为空")
    private Integer pageSize;
    /**
     * 办理人用户ID（空不限，查全租户待办）
     */
    private Long assigneeId;
    /**
     * 关键字（模糊匹配流程标题/节点名称）
     */
    private String keyword;
    /**
     * 任务类型（见 FlowConst.KIND_*，空不限）
     */
    private String taskKind;
    /**
     * 所属业务（空不限）
     */
    private Long businessId;
    /**
     * 所属业务集合（空不限；流程干预页跨模块多选用，模块节点ID已由前端剔除）
     */
    private List<Long> businessIds;
    /**
     * 工作流ID（空不限）
     */
    private Long workflowId;
    /**
     * 实例状态集合（见 FlowConst.STATE_*，空不限；前端多选提交数组）
     */
    private List<String> instanceStates;
    /**
     * 接收日期范围（任务到达时间，yyyy-MM-dd 两元素数组，空不限）
     */
    private List<LocalDate> receiveDateRange;
    /**
     * 创建日期范围（流程发起时间，yyyy-MM-dd 两元素数组，空不限）
     */
    private List<LocalDate> startDateRange;
}

package com.openloom.core.domain.flow;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

import java.time.LocalDate;
import java.util.List;

/**
 * 我的抄送记录分页查询（固定查当前登录人未查看的抄送，流程中心「抄送事宜」与详情页共用）
 */
@Data
public class FlowCcPageQuery {
    @NotNull(message = "页码不能为空")
    private Integer pageNum;
    @NotNull(message = "每页行数不能为空")
    private Integer pageSize;
    /**
     * 关键字（模糊匹配流程标题）
     */
    private String keyword;
    /**
     * 所属业务（空不限，详情页「业务/工作流」筛选用）
     */
    private Long businessId;
    /**
     * 工作流ID（空不限，详情页「工作流名称」筛选用）
     */
    private Long workflowId;
    /**
     * 实例状态（见 FlowConst.STATE_*，空不限，详情页状态筛选用）
     */
    private String state;
    /**
     * 当前节点名称（模糊匹配实例表冗余的存活节点展示名，空不限，详情页「当前节点」筛选用）
     */
    private String currentNodeNames;
    /**
     * 创建日期范围（流程发起时间，yyyy-MM-dd 两元素数组，空不限，详情页「创建日期」筛选用）
     */
    private List<LocalDate> startDateRange;
    /**
     * 接收日期范围（抄送到达时间，yyyy-MM-dd 两元素数组，空不限，详情页「接收日期」筛选用）
     */
    private List<LocalDate> receiveDateRange;
}

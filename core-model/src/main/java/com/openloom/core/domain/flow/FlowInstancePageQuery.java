package com.openloom.core.domain.flow;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

import java.time.LocalDate;
import java.util.List;

/**
 * 流程实例分页查询（默认查当前登录人发起的）
 */
@Data
public class FlowInstancePageQuery {
    @NotNull(message = "页码不能为空")
    private Integer pageNum;
    @NotNull(message = "每页行数不能为空")
    private Integer pageSize;
    /**
     * 实例状态集合（见 FlowConst.STATE_*，空不限；前端多选提交数组）
     */
    private List<String> state;
    /**
     * 关键字（模糊匹配流程标题）
     */
    private String keyword;
    /**
     * 是否被管理员干预过（强制跳转/强制结束），仅管理端实例列表使用，为空不限
     */
    private Boolean intervened;
    /**
     * 所属业务（空不限；管理端实例列表与详情页筛选用）
     */
    private Long businessId;
    /**
     * 所属业务集合（空不限；流程干预页跨模块多选用，模块节点ID已由前端剔除）
     */
    private List<Long> businessIds;
    /**
     * 工作流ID（空不限，详情页「工作流名称」筛选用）
     */
    private Long workflowId;
    /**
     * 业务模型是否缺失（仅管理端实例列表使用，空不限）：
     * true只查模型已删除/不存在的实例，false只查模型正常的实例
     */
    private Boolean modelMissing;
    /**
     * 当前节点名称（模糊匹配实例表冗余的存活节点展示名，空不限；管理端实例列表与详情页「当前节点」筛选用）
     */
    private String currentNodeNames;
    /**
     * 发起日期范围（yyyy-MM-dd 两元素数组，空不限；管理端实例列表与详情页「创建日期」筛选用）
     */
    private List<LocalDate> startDateRange;
    /**
     * 接收日期范围（yyyy-MM-dd 两元素数组，空不限，详情页「接收日期」筛选用）：
     * 我的请求的接收即流程发起，落地与创建日期同列
     */
    private List<LocalDate> receiveDateRange;
}

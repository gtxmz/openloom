package com.openloom.core.service.flow;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.flow.FlowAdminTaskPageQuery;
import com.openloom.core.domain.flow.FlowCcListDTO;
import com.openloom.core.domain.flow.FlowCcPageQuery;
import com.openloom.core.domain.flow.FlowDataChangeDTO;
import com.openloom.core.domain.flow.FlowDataChangePageQuery;
import com.openloom.core.domain.flow.FlowFormDataDTO;
import com.openloom.core.domain.flow.FlowInstanceAnchor;
import com.openloom.core.domain.flow.FlowInstanceListDTO;
import com.openloom.core.domain.flow.FlowInstancePageQuery;
import com.openloom.core.domain.flow.FlowInstanceSummaryDTO;
import com.openloom.core.domain.flow.FlowProgressDTO;
import com.openloom.core.domain.flow.FlowRecordDTO;
import com.openloom.core.domain.flow.FlowRecordPageQuery;
import com.openloom.core.domain.flow.FlowTaskListDTO;
import com.openloom.core.domain.flow.FlowTaskPageQuery;
import com.openloom.core.domain.flow.FlowWorkflowOptionDTO;

import java.util.List;
import java.util.Map;

/**
 * 工作流查询服务：待办/实例分页、流程表单、进度、意见
 */
public interface IFlowQueryService {

    /**
     * 我的待办/已办任务分页（联查实例标题/状态/发起人）
     *
     * @param query 分页参数（state默认PENDING）
     * @return 分页结果
     */
    EasyPageResult<FlowTaskListDTO> taskPage(FlowTaskPageQuery query);

    /**
     * 我的抄送列表分页（固定查当前登录人未查看的抄送，联查实例标题/状态/发起人）
     *
     * @param query 分页参数（keyword/businessId/workflowId/state 均可空）
     * @return 分页结果
     */
    EasyPageResult<FlowCcListDTO> ccPage(FlowCcPageQuery query);

    /**
     * 标记待办任务为已查看（校验任务归属当前登录人；幂等，已查看时直接返回）
     *
     * @param taskId 待办任务ID
     */
    void markTaskRead(Long taskId);

    /**
     * 标记抄送记录为已查看（校验记录归属当前登录人；幂等，已查看时直接返回）
     *
     * @param ccId 抄送记录ID
     */
    void markCcRead(Long ccId);

    /**
     * 查该业务下的工作流下拉选项（id 升序；详情页「工作流名称」筛选数据源）
     *
     * @param businessId 业务ID（必传）
     * @return 工作流选项列表
     */
    List<FlowWorkflowOptionDTO> workflowOptions(Long businessId);

    /**
     * 我发起的流程实例分页（联查工作流名称/发起人姓名）
     *
     * @param query 分页参数（固定查当前登录人发起）
     * @return 分页结果（不含定义）
     */
    EasyPageResult<FlowInstanceListDTO> instancePage(FlowInstancePageQuery query);

    /**
     * 流程干预实例分页（管理端查全部实例，不限定发起人；联查工作流名称/发起人姓名）
     *
     * @param query 分页参数（state/keyword/pageNum/pageSize）
     * @return 分页结果（不含定义）
     */
    EasyPageResult<FlowInstanceListDTO> adminInstancePage(FlowInstancePageQuery query);

    /**
     * 管理端按人查待办分页（超管查全租户 PENDING 待办；联查工作流名称/发起人/办理人姓名）
     *
     * @param query 分页参数（assigneeId 为空查全部办理人）
     * @return 分页结果
     */
    EasyPageResult<FlowTaskListDTO> adminTaskPage(FlowAdminTaskPageQuery query);

    /**
     * 任务处理表单（校验任务属于当前登录人：表单+权限+进度+意见一次返回）
     *
     * @param taskId 待办任务ID
     * @param device 设备：pc（默认）/mobile，决定取节点的 pcView 或 mobileView
     * @return 流程表单页数据（mode=task）
     */
    FlowFormDataDTO taskForm(Long taskId, String device);

    /**
     * 流程表单页数据（实例直开）：页面身份由服务端按「当前登录人是否还有该实例的待办任务」判定。
     * <p>命中待办时返回任务处理口径（mode=task，含节点权限/字段权限/节点视图）；
     * 未命中时返回只读详情口径（mode=detail，表单全禁用；视图按查看人解析：参与人取任务节点/开始节点视图，
     * 未参与人取业务组件配置的详情视图，均不可得时回落开始节点视图，再无则 schema 为 null）。
     * 可见性校验（参与人/该业务get码/超管）在Controller完成</p>
     *
     * @param instanceId        实例ID
     * @param device            设备：pc（默认）/mobile
     * @param detailViewCode    业务组件配置的详情视图编码（未参与人展示用，可空；命中待办时忽略）
     * @param detailViewVersion 详情视图版本号（为空按最新版本）
     * @param taskId            指定办理的待办任务ID（可为空：当前登录人在本实例有多条待办时用于切换；不属于本人则忽略）
     * @return 流程表单页数据（mode=task 或 mode=detail，由服务端判定）
     */
    FlowFormDataDTO instanceDetail(Long instanceId, String device, String detailViewCode, Integer detailViewVersion,
                                   Long taskId);

    /**
     * 受限待办会话的实例级绑定校验：绑定任务所属实例必须与请求实例一致（非受限会话直接放行）
     *
     * @param instanceId 请求的流程实例ID
     */
    void checkTodoInstanceBound(Long instanceId);

    /**
     * 受限待办会话的数据级绑定校验：绑定任务所属实例的模型与数据必须与请求一致（非受限会话直接放行）
     *
     * @param modelId 数据模型ID
     * @param dataId  业务数据ID
     */
    void checkTodoDataBound(Long modelId, Long dataId);

    /**
     * 判断当前登录人是否为指定流程实例的参与人（发起人/历史办理人/被抄送人）
     *
     * @param instanceId 实例ID
     * @return true=是参与人；实例不存在时为false
     */
    boolean isInstanceParticipant(Long instanceId);

    /**
     * 判断当前登录人是否为指定业务数据关联最新流程实例的参与人（发起人/历史办理人/被抄送人）
     *
     * @param modelId 数据模型ID（必传）
     * @param dataId  业务数据ID（必传）
     * @return true=是参与人；无关联实例时为false
     */
    boolean isDataParticipant(Long modelId, Long dataId);

    /**
     * 查询流程实例所属业务ID（动态权限码校验用）
     *
     * @param instanceId 实例ID
     * @return 业务ID，实例不存在时报"流程实例不存在"
     */
    Long getInstanceBusinessId(Long instanceId);

    /**
     * 按流程实例ID反查业务数据锚点（数据模型ID + 数据ID），实例不存在时报"流程实例不存在"
     *
     * @param instanceId 实例ID
     * @return 数据锚点
     */
    FlowInstanceAnchor getInstanceAnchor(Long instanceId);

    /**
     * 按业务数据查最新流程实例摘要 + 当前登录人待办任务ID
     *
     * @param modelId 数据模型ID（必传）
     * @param dataId  业务数据ID（必传）
     * @return 实例摘要；无关联实例时返回null
     */
    FlowInstanceSummaryDTO instanceByData(Long modelId, Long dataId);

    /**
     * 业务数据是否存在活跃流程实例（进行中/已退回待重提交）。
     * 编辑互斥判定用：存在任一活跃实例即不允许再发起修改流程或直改，避免同一数据并发走两套审批
     *
     * @param modelId 数据模型ID（必传）
     * @param dataId  业务数据ID（必传）
     * @return true=存在活跃实例
     */
    boolean hasAliveInstanceByData(Long modelId, Long dataId);

    /**
     * 查业务数据的「正式标题」：最近一次审批通过（APPROVED）实例的标题。
     * 编辑流程暂存期间（修改审批中），流程标题不落业务表、正式出口（列表/详情/编辑页）
     * 回退显示该标题；审批通过后新实例成为最新 APPROVED，自动切换为新标题
     *
     * @param modelId 数据模型ID（必传）
     * @param dataId  业务数据ID（必传）
     * @return 最近一次审批通过实例的标题；无审批通过历史时返回null
     */
    String latestApprovedTitle(Long modelId, Long dataId);

    /**
     * 按业务数据查全部流程实例列表（id 倒序，不分页；详情页「历次流程」切换条数据源）：
     * 建档与各次编辑流程共用数据行的全部实例都返回，仅含展示必需字段（id/标题/工作流ID/状态/发起时间）。
     * 不查流程关联记录：只查数据自身的实例，批量拆分等衍生链路不受影响
     *
     * @param modelId 数据模型ID（必传）
     * @param dataId  业务数据ID（必传）
     * @return 实例列表（id 倒序）；无实例返回空列表
     */
    List<FlowInstanceListDTO> instanceListByData(Long modelId, Long dataId);

    /**
     * 按业务数据分页查变更记录（详情页「数据变更」页签数据源）：
     * 按数据行创建年份路由年表，id 倒序分页，差异展开为字段级/子表级条目，变更人姓名已回填
     *
     * @param query 分页参数（modelId/dataId/pageNum/pageSize）
     * @return 分页结果；数据行物理不存在或无记录时返回空页
     */
    EasyPageResult<FlowDataChangeDTO> dataChanges(FlowDataChangePageQuery query);

    /**
     * 流程进度（生效定义 + 各节点状态，对齐前端 FlowInstanceStatus）
     *
     * @param instanceId 实例ID（必传）
     * @return 进度数据（未到达节点不包含在 nodeStatuses 中）
     */
    FlowProgressDTO progress(Long instanceId);

    /**
     * 流程操作/意见记录分页（id 倒序=最新在前，含中文动作标签、操作人姓名/岗位/部门与接收人；
     * 接收人/流程去向的"下一条记录"推导对页边界做轻量跨页导航扫描，翻页不丢语义）
     *
     * @param query 分页参数（instanceId/pageNum/pageSize 必传）
     * @return 分页结果（pageNum=1 为最新一页记录）；无记录返回空页
     */
    EasyPageResult<FlowRecordDTO> recordPage(FlowRecordPageQuery query);

    /**
     * 当前流程定义原文（实例引用版本的定义JSON，实时读取，用于问题分析）
     *
     * @param instanceId 实例ID（必传）
     * @return 当前流程定义JSON原文
     */
    String instanceDefinition(Long instanceId);
}

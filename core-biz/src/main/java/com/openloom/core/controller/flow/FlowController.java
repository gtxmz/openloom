package com.openloom.core.controller.flow;

import com.openloom.common.annotation.Log;
import com.openloom.common.exception.PermissionException;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.constant.Perms;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.flow.FlowAdminTaskPageQuery;
import com.openloom.core.domain.flow.FlowAdminTransferDTO;
import com.openloom.core.domain.flow.FlowCcPageQuery;
import com.openloom.core.domain.flow.FlowInstancePageQuery;
import com.openloom.core.domain.flow.FlowInterveneDTO;
import com.openloom.core.domain.flow.FlowOperateDTO;
import com.openloom.core.domain.flow.FlowProbeDTO;
import com.openloom.core.domain.flow.FlowRecordPageQuery;
import com.openloom.core.domain.flow.FlowTaskPageQuery;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.flow.IFlowEngineService;
import com.openloom.core.service.flow.IFlowQueryService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.service.impl.flow.FlowNodeRegistry;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

/**
 * 轻量工作流运行时接口：待办/实例查询、流程表单、进度、意见与任务操作
 * 不设独立权限码：任务/实例接口按"与登录人相关"的归属校验（参与人判定/任务归属）
 */
@Controller
@Mapping("/flow")
@Post
@Valid
@XSlf4j
public class FlowController {
    @Inject
    private IFlowEngineService flowEngineService;
    @Inject
    private IFlowQueryService flowQueryService;
    @Inject
    private IBizDataService bizDataService;
    @Inject
    private FlowNodeRegistry flowNodeRegistry;

    /**
     * 工作流节点类型元数据（内置 + 业务扩展，供节点库动态渲染）
     */
    @Mapping("/nodeTypes")
    public ApiResult nodeTypes() {
        return ApiResult.ok(flowNodeRegistry.metas());
    }

    /**
     * 我的待办/已办任务分页（联查实例标题/状态/发起人，按登录人自过滤）
     */
    @Mapping("/taskPage")
    public ApiResult taskPage(@Validated FlowTaskPageQuery query) {
        return ApiResult.ok(flowQueryService.taskPage(query));
    }

    /**
     * 我的抄送列表分页（仅未查看的抄送，联查实例标题/状态/发起人，按登录人自过滤）
     */
    @Mapping("/ccPage")
    public ApiResult ccPage(@Validated FlowCcPageQuery query) {
        return ApiResult.ok(flowQueryService.ccPage(query));
    }

    /**
     * 标记待办任务已查看（流程中心NEW标记，点击标题时调用；任务归属由服务端校验）
     */
    @Mapping("/markTaskRead")
    public ApiResult markTaskRead(@NotNull(message = "任务ID不能为空") Long taskId) {
        flowQueryService.markTaskRead(taskId);
        return ApiResult.ok();
    }

    /**
     * 标记抄送记录已查看（流程中心抄送行，点击标题时调用；记录归属由服务端校验）
     */
    @Mapping("/markCcRead")
    public ApiResult markCcRead(@NotNull(message = "抄送记录ID不能为空") Long ccId) {
        flowQueryService.markCcRead(ccId);
        return ApiResult.ok();
    }

    /**
     * 工作流下拉选项（详情页「工作流名称」筛选，按业务联动；该业务下全部工作流）
     */
    @Mapping("/workflowOptions")
    public ApiResult workflowOptions(@NotNull(message = "业务ID不能为空") Long businessId) {
        return ApiResult.ok(flowQueryService.workflowOptions(businessId));
    }

    /**
     * 我发起的流程实例分页（联查工作流名称/发起人姓名，按登录人自过滤）
     */
    @Mapping("/instancePage")
    public ApiResult instancePage(@Validated FlowInstancePageQuery query) {
        return ApiResult.ok(flowQueryService.instancePage(query));
    }

    /**
     * 流程干预实例分页（管理端查全部实例，不限定发起人）
     */
    @Mapping("/adminInstancePage")
    @SuperAdmin
    public ApiResult adminInstancePage(@Validated FlowInstancePageQuery query) {
        return ApiResult.ok(flowQueryService.adminInstancePage(query));
    }

    /**
     * 管理端按人查待办分页（超管查全租户 PENDING 待办；联查工作流名称/发起人/办理人姓名）
     */
    @Mapping("/adminTaskPage")
    @SuperAdmin
    public ApiResult adminTaskPage(@Validated FlowAdminTaskPageQuery query) {
        return ApiResult.ok(flowQueryService.adminTaskPage(query));
    }

    /**
     * 管理员批量转办（超管干预）：跨实例把指定待办统一转交给目标人，返回成功数与失败明细
     */
    @Mapping("/adminTransfer")
    @SuperAdmin
    @Log(module = "流程干预", businessType = BusinessType.UPDATE)
    public ApiResult adminTransfer(@Validated FlowAdminTransferDTO dto) {
        return ApiResult.ok(flowEngineService.adminTransfer(dto));
    }

    /**
     * 强制跳转（超管干预）：取消全部待办，令牌收敛至目标人工节点并重建任务
     */
    @Mapping("/forceJump")
    @SuperAdmin
    @Log(module = "流程干预", businessType = BusinessType.UPDATE)
    public ApiResult forceJump(@Validated FlowInterveneDTO dto) {
        flowEngineService.forceJump(dto);
        return ApiResult.ok();
    }

    /**
     * 强制结束（超管干预）：实例置强制结束终态，全部待办取消并通知发起人
     */
    @Mapping("/forceEnd")
    @SuperAdmin
    @Log(module = "流程干预", businessType = BusinessType.UPDATE)
    public ApiResult forceEnd(@Validated FlowInterveneDTO dto) {
        flowEngineService.forceEnd(dto);
        return ApiResult.ok();
    }

    /**
     * 当前流程定义原文（超管查看）：返回实例引用版本的定义JSON（实时读取），用于问题分析
     */
    @Mapping("/instanceDefinition")
    @SuperAdmin
    public ApiResult instanceDefinition(@NotNull(message = "实例ID不能为空") Long instanceId) {
        return ApiResult.ok(null, flowQueryService.instanceDefinition(instanceId));
    }

    /**
     * 任务处理表单（校验任务属于当前登录人：表单+权限+进度+意见一次返回）
     */
    @Mapping("/taskForm")
    public ApiResult taskForm(@NotNull(message = "任务ID不能为空") Long taskId, String device) {
        return ApiResult.ok(flowQueryService.taskForm(taskId, device));
    }

    /**
     * 流程表单页数据（实例直开）：身份由服务端按当前登录人在该实例是否还有待办任务判定。
     * 有待办返回办理口径（mode=task），无待办返回只读详情（mode=detail）。
     * 视图按查看人解析：参与人取最近任务节点/开始节点视图，未参与人取业务组件配置的详情视图；
     * 流程参与人或该业务get码可看
     */
    @Mapping("/instanceDetail")
    public ApiResult instanceDetail(@NotNull(message = "实例ID不能为空") Long instanceId, String device,
                                    String detailViewCode, Integer detailViewVersion, Long taskId) {
        checkInstanceViewable(instanceId);
        return ApiResult.ok(flowQueryService.instanceDetail(instanceId, device, detailViewCode, detailViewVersion, taskId));
    }

    /**
     * 按业务数据查最新流程实例摘要 + 当前登录人待办任务ID（该业务get码或流程参与人可看；无实例返回null）
     */
    @Mapping("/instanceByData")
    public ApiResult instanceByData(@NotNull(message = "数据模型ID不能为空") Long modelId,
                                    @NotNull(message = "业务数据ID不能为空") Long dataId) {
        checkDataInstanceViewable(modelId, dataId);
        return ApiResult.ok(flowQueryService.instanceByData(modelId, dataId));
    }

    /**
     * 按业务数据查全部流程实例列表（id倒序，不分页；详情页「历次流程」切换条数据源；该业务get码或流程参与人可看）
     */
    @Mapping("/instanceListByData")
    public ApiResult instanceListByData(@NotNull(message = "数据模型ID不能为空") Long modelId,
                                        @NotNull(message = "业务数据ID不能为空") Long dataId) {
        checkDataInstanceViewable(modelId, dataId);
        return ApiResult.ok(flowQueryService.instanceListByData(modelId, dataId));
    }

    /**
     * 流程进度（生效定义 + 各节点状态，对齐前端 FlowInstanceStatus；流程参与人或该业务get码可看）
     */
    @Mapping("/progress")
    public ApiResult progress(@NotNull(message = "实例ID不能为空") Long instanceId) {
        checkInstanceViewable(instanceId);
        return ApiResult.ok(flowQueryService.progress(instanceId));
    }

    /**
     * 流程操作/意见记录分页（id倒序=最新在前，含中文动作标签与操作人姓名；流程参与人或该业务get码可看）
     */
    @Mapping("/records")
    public ApiResult records(@Validated FlowRecordPageQuery query) {
        checkInstanceViewable(query.getInstanceId());
        return ApiResult.ok(flowQueryService.recordPage(query));
    }

    /**
     * 同意（仅存节点 formFields 白名单字段，按完成条件评估节点是否结束；任务归属由服务端校验）
     *
     * @return true=操作后实例中仍有我的办理中任务（前端保持页面），false=已无我的任务（前端可关闭页签）
     */
    @Mapping("/approve")
    @Log(module = "流程任务", businessType = BusinessType.UPDATE)
    public ApiResult approve(@Validated FlowOperateDTO dto) {
        return ApiResult.ok(flowEngineService.approve(dto));
    }

    /**
     * 退回（按节点驳回策略回退，意见必填；任务归属由服务端校验）
     *
     * @return true=操作后实例中仍有我的办理中任务（前端保持页面），false=已无我的任务（前端可关闭页签）
     */
    @Mapping("/reject")
    @Log(module = "流程任务", businessType = BusinessType.UPDATE)
    public ApiResult reject(@Validated FlowOperateDTO dto) {
        return ApiResult.ok(flowEngineService.reject(dto));
    }

    /**
     * 转办（原任务取消，目标人新任务占原名额；任务归属由服务端校验）
     */
    @Mapping("/transfer")
    @Log(module = "流程任务", businessType = BusinessType.UPDATE)
    public ApiResult transfer(@Validated FlowOperateDTO dto) {
        flowEngineService.transfer(dto);
        return ApiResult.ok();
    }

    /**
     * 加签（仅会签且权限允许，新增加签任务；任务归属由服务端校验）
     */
    @Mapping("/addSign")
    @Log(module = "流程任务", businessType = BusinessType.UPDATE)
    public ApiResult addSign(@Validated FlowOperateDTO dto) {
        flowEngineService.addSign(dto);
        return ApiResult.ok();
    }

    /**
     * 抄送（物化抄送记录并通知，不动流程；任务归属由服务端校验）
     */
    @Mapping("/cc")
    @Log(module = "流程任务", businessType = BusinessType.UPDATE)
    public ApiResult cc(@Validated FlowOperateDTO dto) {
        flowEngineService.cc(dto);
        return ApiResult.ok();
    }

    /**
     * 暂存（仅保存表单数据不动流程；任务归属由服务端校验）
     *
     * @return 写入后的版本号（前端据此校准本地基线，暂存不重新加载页面）
     */
    @Mapping("/save")
    public ApiResult save(@Validated FlowOperateDTO dto) {
        return ApiResult.ok(flowEngineService.save(dto));
    }

    /**
     * 作废（实例终止，全部待办取消，意见必填；任务归属由服务端校验）
     */
    @Mapping("/void")
    @Log(module = "流程任务", businessType = BusinessType.UPDATE)
    public ApiResult voidInstance(@Validated FlowOperateDTO dto) {
        flowEngineService.voidInstance(dto);
        return ApiResult.ok();
    }

    /**
     * 重新提交（退回至发起人后重提交，令牌从开始节点重新前进；发起草稿首次提交亦走本接口；任务归属由服务端校验）
     */
    @Mapping("/submit")
    @Log(module = "流程任务", businessType = BusinessType.UPDATE)
    public ApiResult submit(@Validated FlowOperateDTO dto) {
        flowEngineService.submit(dto);
        return ApiResult.ok();
    }

    /**
     * 删除流程（发起人自助）：DRAFT/REJECTED 是否可删由开始节点 deletePolicy 实时配置决定；
     * 未生效数据、新增已入库的业务数据、流程痕迹与预留附件同事务清理，不发站内信/流程事件；任务归属由服务端校验
     */
    @Mapping("/cancelDraft")
    @Log(module = "流程任务", businessType = BusinessType.DELETE)
    public ApiResult cancelDraft(@NotNull(message = "任务ID不能为空") Long taskId,
                                 @NotNull(message = "实例ID不能为空") Long instanceId) {
        flowEngineService.cancelDraft(taskId, instanceId);
        return ApiResult.ok();
    }

    /**
     * 取消待提交流程（hold 发起模式）：流程停在开始节点、尚未推进时由发起人取消；
     * 只清理流程痕迹，不清理业务数据、不发站内信/流程事件；任务归属与未推进状态由服务端校验
     */
    @Mapping("/cancelPendingStart")
    @Log(module = "流程任务", businessType = BusinessType.DELETE)
    public ApiResult cancelPendingStart(@NotNull(message = "任务ID不能为空") Long taskId,
                                        @NotNull(message = "实例ID不能为空") Long instanceId) {
        flowEngineService.cancelPendingStart(taskId, instanceId);
        return ApiResult.ok();
    }

    /**
     * 探测本次提交推进将到达的「由上一节点指定人员」节点（提交前弹窗选择处理人）。
     * 只读探测：taskId 模式与提交同款归属校验；探测异常降级为空列表，不打断提交
     */
    @Mapping("/probePrevAssignees")
    public ApiResult probePrevAssignees(@Validated FlowProbeDTO dto) {
        return ApiResult.ok(flowEngineService.probePrevAssignees(dto));
    }

    /**
     * 触发等待事件（恢复该实例中等待同名事件的令牌继续推进）。
     * 触发权限（超管/发起人/当前等待节点在办人）与事件白名单由引擎侧统一校验，见 triggerEvent
     */
    @Mapping("/triggerEvent")
    @Log(module = "流程事件", businessType = BusinessType.UPDATE)
    public ApiResult triggerEvent(@NotBlank(message = "事件名称不能为空") String eventName,
                                  @NotNull(message = "实例ID不能为空") Long instanceId) {
        return ApiResult.ok(flowEngineService.triggerEvent(eventName, instanceId));
    }

    /**
     * 校验当前登录人可查看指定实例：流程参与人 或 该业务get码（超管权限清单含"*"自动通过）
     *
     * @param instanceId 实例ID，不存在时直接报"流程实例不存在"
     */
    private void checkInstanceViewable(Long instanceId) {
        //受限待办会话只能访问其绑定任务所属实例，防止外部票据越权查看同实例其它信息
        flowQueryService.checkTodoInstanceBound(instanceId);
        var perm = Perms.bizDataPerm(flowQueryService.getInstanceBusinessId(instanceId), Perms.BIZ_PERM_TYPE_GET);
        if (flowQueryService.isInstanceParticipant(instanceId) || AuthSupport.hasPerm(perm)) {
            return;
        }
        throw new PermissionException(perm);
    }

    /**
     * 校验当前登录人可查看指定数据的流程信息：该业务get码 或 流程参与人
     *
     * @param modelId 数据模型ID
     * @param dataId  业务数据ID
     */
    private void checkDataInstanceViewable(Long modelId, Long dataId) {
        //受限待办会话只能访问其绑定任务所属实例的数据
        flowQueryService.checkTodoDataBound(modelId, dataId);
        var perm = Perms.bizDataPerm(bizDataService.getBusinessIdByModel(modelId), Perms.BIZ_PERM_TYPE_GET);
        if (AuthSupport.hasPerm(perm) || flowQueryService.isDataParticipant(modelId, dataId)) {
            return;
        }
        throw new PermissionException(perm);
    }
}

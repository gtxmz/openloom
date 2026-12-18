package com.openloom.core.service.impl.flow;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.LockKey;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.exception.ConcurrentModifyException;
import com.openloom.common.exception.PermissionException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.domain.bizData.BizChildDataCreateDTO;
import com.openloom.core.domain.bizData.BizChildDataSyncDTO;
import com.openloom.core.domain.bizData.BizDataSaveResult;
import com.openloom.core.domain.bizData.SysBizFlowRelEntity;
import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;
import com.openloom.core.domain.bizDesign.ContentKind;
import com.openloom.core.domain.bizDesign.SysBizWorkflowEntity;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.domain.file.FileContext;
import com.openloom.core.domain.file.FileContextType;
import com.openloom.core.domain.file.SysFileContextEntity;
import com.openloom.core.domain.flow.*;
import com.openloom.core.domain.flow.definition.FlowConditionVars;
import com.openloom.core.domain.flow.definition.FlowDefinition;
import com.openloom.core.domain.flow.definition.FlowEdge;
import com.openloom.core.domain.flow.definition.FlowNode;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.domain.flow.proxy.SysFlowInstanceEntityProxy;
import com.openloom.core.domain.dept.SysDeptEntity;
import com.openloom.core.domain.post.SysPostEntity;
import com.openloom.core.domain.role.SysRoleEntity;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.event.FlowInstanceEvent;
import com.openloom.core.event.FlowTaskEvent;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.bizDesign.IBizDesignService;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.service.impl.bizData.ModelRequiredValidator;
import com.openloom.core.service.perm.IFieldPermService;
import com.openloom.core.service.file.IFileCleanupService;
import com.openloom.core.service.flow.IFlowDraftService;
import com.openloom.core.service.flow.IFlowEngineService;
import com.openloom.core.service.notice.INoticeService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.ConditionExprValidator;
import com.openloom.core.service.impl.bizDesign.ContentSanitizer;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.data.tran.TranListener;
import org.noear.solon.data.tran.TranUtils;
import org.noear.solon.expression.snel.SnEL;
import org.noear.solon.validation.annotation.Valid;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import com.openloom.core.service.impl.bizDesign.BizScriptExecutor;
import com.openloom.core.service.impl.perm.FieldPermService;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.kernel.base.CompEntity;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import lombok.extern.slf4j.Slf4j;
import static com.openloom.core.service.impl.flow.FlowStaticSupport.*;
import static com.openloom.core.service.impl.flow.FlowTypes.*;

/**
 * {@code FlowEngineService} 拆分协作类：Manual 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class FlowManualTaskService extends BaseService<SysFlowInstanceEntity, SysFlowInstanceEntityProxy> {

    @Inject
    private FlowContextSupport contextService;
    @Inject
    private FlowFormContextService formContextService;
    @Inject
    private FlowLevelApprovalService levelApprovalService;
    @Inject
    private FlowNotifyService notifyService;
    @Inject
    private FlowTokenService tokenService;
    @Inject
    private IBizDataService bizDataService;
    @Inject
    private INoticeService noticeService;
    @Inject
    private FlowScriptAssistant scriptAssistant;
    @Inject
    private BizScriptExecutor scriptExecutor;

    boolean approve(FlowOperateDTO dto) {

        var op = contextService.loadOpCtx(dto.getTaskId(), dto.getInstanceId(), true, dto.getNextAssignees());
        assertNotStartNode(op);
        formContextService.saveFormData(op.flow(), op.node(), dto.getData(), dto.getVersion(), true, dto.getRemovedFileIds());
        doApprove(op, FlowConst.ACTION_APPROVE, FlowStaticSupport.sanitizeComment(dto.getComment()), AuthSupport.getLoginIdNotNull());
        return hasMyRunningTask(op.flow().instance().getId(), AuthSupport.getLoginIdNotNull());
    
    }

    void autoPass(Long taskId) {

        var op = contextService.loadOpCtx(taskId, null, false);
        assertNotStartNode(op);
        doApprove(op, FlowConst.ACTION_AUTO_PASS, "超时自动通过", null);
    
    }

    /**
         * 同意内部实现：办结任务 + 记录 + 按完成条件评估节点是否结束（人工/系统共用）
         *
         * @param op         操作上下文
         * @param action     动作（approve同意 / auto_pass超时自动通过）
         * @param comment    处理意见（可为null）
         * @param operatorId 操作人（系统自动为null）
         */
    void doApprove(OpCtx op, String action, String comment, Long operatorId) {

        contextService.finishTask(op.task(), action, comment);
        contextService.publishTaskEvent(BusinessType.UPDATE, action, op.flow(), op.task().getId(),
                op.task().getNodeName(), op.task().getAssigneeId(), operatorId);
        contextService.addRecord(op.flow().instance().getId(), op.node().getId(), op.node().getName(), operatorId, action, comment, null);
        levelApprovalService.evaluateCompletion(op);
    
    }

    boolean reject(FlowOperateDTO dto) {

        var comment = FlowStaticSupport.sanitizeComment(dto.getComment());
        AssertUtils.isTrue(ContentSanitizer.hasText(comment), "退回意见不能为空");
        var op = contextService.loadOpCtx(dto.getTaskId(), dto.getInstanceId(), true);
        checkPermission(op, "reject");
        assertNotStartNode(op);
        doReject(op, FlowConst.ACTION_REJECT, comment, AuthSupport.getLoginIdNotNull(), dto.getTargetNodeId());
        return hasMyRunningTask(op.flow().instance().getId(), AuthSupport.getLoginIdNotNull());
    
    }

    List<FlowRejectTargetDTO> listRejectTargets(Long taskId) {

        return resolveRejectTargets(contextService.loadOpCtx(taskId, null, false));
    
    }

    /**
         * 判断实例当前是否存在分配给指定用户的办理中任务（同事务内查询，含并行分支/加签链产生的多任务场景）
         *
         * @param instanceId 流程实例ID
         * @param userId     用户ID
         * @return true=仍有我的办理中任务，false=已无我的任务
         */
    boolean hasMyRunningTask(Long instanceId, Long userId) {

        return db.queryable(SysFlowTaskEntity.class)
                .where(t -> t.instanceId().eq(instanceId))
                .where(t -> t.state().eq(FlowConst.TASK_PENDING))
                .where(t -> t.assigneeId().eq(userId))
                .limit(1)
                .firstOrNull() != null;
    
    }

    void autoReject(Long taskId) {

        var op = contextService.loadOpCtx(taskId, null, false);
        assertNotStartNode(op);
        doReject(op, FlowConst.ACTION_AUTO_REJECT, "超时自动退回", null, null);
    
    }

    /**
         * 退回内部实现（人工/超时共用）：按节点驳回策略定位目标节点，令牌移回并重建任务；
         * 目标为开始节点时实例置 REJECTED 并生成发起人重提交任务（跨分支找不到前驱时回落发起人）；
         * 子实例整体退回至发起人时联动父实例回退到子流程节点上游人工节点
         *
         * @param op                 操作上下文
         * @param action             动作（reject退回 / auto_reject超时自动退回）
         * @param comment            退回意见（不为空）
         * @param operatorId         操作人（系统自动为null）
         * @param requestedTargetId  前端提交的退回目标节点ID（可空；超时自动退回恒为null）
         */
    void doReject(OpCtx op, String action, String comment, Long operatorId, String requestedTargetId) {

        contextService.finishTask(op.task(), action, comment);
        contextService.publishTaskEvent(BusinessType.UPDATE, action, op.flow(), op.task().getId(),
                op.task().getNodeName(), op.task().getAssigneeId(), operatorId);
        contextService.addRecord(op.flow().instance().getId(), op.node().getId(), op.node().getName(), operatorId, action, comment, null);
        contextService.updateNodeInstanceState(op.nodeInstance().getId(), FlowConst.NODE_REJECTED);
        contextService.cancelNodePendingTasks(op.nodeInstance().getId(), op.task().getId());
        var targetNodeId = resolveRejectTarget(op, requestedTargetId);
        var token = db.queryable(SysFlowTokenEntity.class).whereById(op.nodeInstance().getTokenId()).firstOrNull();
        AssertUtils.notNull(token, "节点令牌不存在");
        //驳回人（系统自动退回时取任务办理人）作为上一动作人参与目标节点的审批人解析
        var actor = operatorId != null ? operatorId : op.task().getAssigneeId();
        enterRejectTarget(op.flow(), token, targetNodeId, op.node().getName(), actor);
        //子实例整体退回至发起人：联动父实例回退到子流程节点上游人工节点
        var startNode = op.flow().def().getStartNode();
        if (op.flow().instance().getParentInstanceId() != null
                && startNode != null && startNode.getId().equals(targetNodeId)) {
            tokenService.handleChildRejected(op.flow(), comment, actor);
        }
        notifyService.refreshCurrentNodes(op.flow());
    
    }

    /**
         * 令牌退回目标节点并分流：目标为开始节点时实例置已退回并生成重提交任务，否则进入人工节点
         *
         * @param ctx            运行上下文
         * @param token          被退回节点的令牌（移回目标节点）
         * @param targetNodeId   退回目标节点ID
         * @param rejectNodeName 被退回节点名称（重提交任务展示用）
         * @param operatorId     上一动作人（驳回人，可为null）
         */
    void enterRejectTarget(FlowCtx ctx, SysFlowTokenEntity token, String targetNodeId,
                                   String rejectNodeName, Long operatorId) {

        var startNode = ctx.def().getStartNode();
        var toStart = startNode != null && startNode.getId().equals(targetNodeId);
        //退回不经连线，不记录激活边，令牌直接移回目标节点
        db.updatable(SysFlowTokenEntity.class)
                .setColumns(t -> t.nodeId().set(targetNodeId))
                .whereById(token.getId()).executeRows();
        token.setNodeId(targetNodeId);
        if (toStart) {
            //退回至发起人：实例置已退回，生成发起人重提交任务（提交后从开始节点重新前进）
            notifyService.updateInstanceState(ctx, FlowConst.STATE_REJECTED);
            contextService.publishInstanceEvent(BusinessType.UPDATE, FlowConst.STATE_REJECTED, ctx, operatorId);
            contextService.createInitiatorResubmitTask(ctx, token, rejectNodeName, "被退回");
            return;
        }
        var targetNode = ctx.def().getNode(targetNodeId);
        AssertUtils.isTrue(targetNode != null && contextService.registry().get(targetNode.getType()).manualNode(),
                "退回目标节点必须为人工节点或开始节点");
        contextService.registry().get(targetNode.getType()).advance(new FlowNodeContext(tokenService, contextService, notifyService, ctx, token, token.getId(),
                targetNode, operatorId));
    
    }

    /**
         * 确定本次退回的目标节点：候选唯一直接取用；多个时由入参指定，且须命中候选集合
         *
         * @param op                操作上下文（当前人工节点）
         * @param requestedTargetId 前端提交的目标节点ID（可空）
         * @return 目标节点ID
         */
    String resolveRejectTarget(OpCtx op, String requestedTargetId) {

        return FlowStaticSupport.pickRejectTarget(resolveRejectTargets(op), requestedTargetId);
    
    }

    /**
         * 计算当前节点的退回候选目标（实例上下文入口）：prev 策略按执行记录倒序找最近的不同人工/开始节点
         * （并行分支可能找不到前驱，回落发起人），未配置 prev 时不产生执行记录查询
         *
         * @param op 操作上下文（当前人工节点）
         * @return 候选目标列表（无可选目标时为空列表）
         */
    List<FlowRejectTargetDTO> resolveRejectTargets(OpCtx op) {

        var rawStrategies = op.manualProps() == null ? null : op.manualProps().getRejectStrategies();
        var prevNodeId = FlowStaticSupport.normalizeRejectStrategies(rawStrategies).contains("prev")
                ? findPrevManualNodeId(op.flow(), op.nodeInstance().getId(), op.node().getId()) : null;
        return FlowStaticSupport.computeRejectTargets(op.flow().def(), op.node().getId(), rawStrategies, prevNodeId);
    
    }

    /**
         * 按节点执行记录倒序查找指定记录之前最近的、不同节点的人工/开始节点
         *
         * @param ctx           运行上下文
         * @param fromRecordId  起始节点执行记录ID（查其之前的记录，不含自身）
         * @param excludeNodeId 需排除的节点ID（可为null=不排除）
         * @return 最近的前驱人工/开始节点ID；找不到返回null
         */
    String findPrevManualNodeId(FlowCtx ctx, Long fromRecordId, String excludeNodeId) {

        var history = db.queryable(SysFlowNodeInstanceEntity.class)
                .where(ni -> ni.instanceId().eq(ctx.instance().getId()))
                .where(ni -> ni.id().lt(fromRecordId))
                .orderBy(ni -> ni.id().desc())
                .toList();
        return FlowStaticSupport.firstReachablePrev(ctx.def(), excludeNodeId, history);
    
    }

    void transfer(FlowOperateDTO dto) {

        var op = contextService.loadOpCtx(dto.getTaskId(), dto.getInstanceId(), true);
        checkPermission(op, "transfer");
        assertNotStartNode(op);
        AssertUtils.isTrue(ListUtils.isNotEmpty(dto.getAssigneeIds()) && dto.getAssigneeIds().size() == 1,
                "转办目标必须为单人");
        var targetId = dto.getAssigneeIds().getFirst();
        AssertUtils.isTrue(!targetId.equals(op.task().getAssigneeId()), "不能转办给自己");
        assertAssigneesInCurrentComp(dto.getAssigneeIds());
        transferCore(op, targetId, FlowStaticSupport.sanitizeComment(dto.getComment()), AuthSupport.getLoginIdNotNull(), false);
        notifyService.refreshCurrentNodes(op.flow());
    
    }

    /**
         * 转办核心落库：原任务取消（动作=转办）、目标人新任务（继承超时配置）、留痕、到达通知与任务事件。
         * 调用方负责权限/归属/目标校验，并在批量场景自行收敛 refreshCurrentNodes
         *
         * @param op         源任务操作上下文（任务必为 PENDING）
         * @param targetId   目标办理人ID（已校验非原办理人）
         * @param comment    转办意见（已净化，可空）
         * @param operatorId 操作人ID（普通转办=当前登录人；管理员转办=超管）
         * @param admin      是否管理员干预（仅决定干预标记；原办理人一律留痕）
         */
    void transferCore(OpCtx op, Long targetId, String comment, Long operatorId, boolean admin) {

        //原任务取消（动作=转办），目标人新任务占原名额（继承超时配置）
        var now = LocalDateTime.now();
        db.updatable(SysFlowTaskEntity.class)
                .setColumns(t -> {
                    t.state().set(FlowConst.TASK_CANCELLED);
                    t.action().set(FlowConst.ACTION_TRANSFER);
                    t.comment().set(comment);
                    t.finishTime().set(now);
                })
                .whereById(op.task().getId()).executeRows();
        //原办理人的待办消息随之撤回（目标人新任务的到达通知由下方另行发送）
        noticeService.revokeFlowMessagesByTasks(List.of(op.task().getId()));
        //原任务已取消，发布 transfer 事件供外部平台撤回原办理人的待办（新任务由 arrived 事件推送）
        contextService.publishFlowEvent(new FlowTaskEvent(BusinessType.UPDATE, FlowConst.ACTION_TRANSFER,
                op.task().getInstanceId(), op.task().getId(), op.task().getNodeName(),
                op.task().getAssigneeId(), operatorId, op.flow().instance().getCompId()));
        var newTask = new SysFlowTaskEntity();
        newTask.setInstanceId(op.task().getInstanceId());
        newTask.setNodeInstanceId(op.task().getNodeInstanceId());
        newTask.setNodeId(op.task().getNodeId());
        newTask.setNodeName(op.task().getNodeName());
        newTask.setAssigneeId(targetId);
        newTask.setState(FlowConst.TASK_PENDING);
        newTask.setTaskKind(FlowConst.KIND_TRANSFER);
        newTask.setSourceTaskId(op.task().getId());
        newTask.setDueTime(op.task().getDueTime());
        newTask.setTimeoutAction(op.task().getTimeoutAction());
        newTask.setTimeoutNotified(false);
        db.insertable(newTask).executeRows();
        var extra = new LinkedHashMap<String, Object>();
        extra.put("targetUserId", targetId);
        //原办理人一律留痕：转办后历史记录据此还原被转走的人，未处理即被转走时也不丢痕迹
        extra.put("sourceAssigneeId", op.task().getAssigneeId());
        if (admin) {
            extra.put("admin", true);
        }
        contextService.addRecord(op.flow().instance().getId(), op.node().getId(), op.node().getName(),
                operatorId, FlowConst.ACTION_TRANSFER, comment, JsonUtils.serialize(extra));
        notifyService.notifyTaskArrived(op.flow(), op.node(), newTask);
        contextService.publishTaskEvent(BusinessType.UPDATE, FlowConst.ACTION_TRANSFER, op.flow(), newTask.getId(),
                newTask.getNodeName(), targetId, operatorId);
    
    }

    /**
         * 构建单条转办失败明细（原办理人姓名按 sys_user 回填，查无留空）
         *
         * @param taskId   任务ID
         * @param task     任务实体（可为null=任务不存在）
         * @param instance 流程实例（可为null=实例不存在/跨租户）
         * @param reason   失败原因
         * @param nameMap  用户ID→姓名映射
         * @return 失败明细
         */
    FlowAdminTransferResultDTO.Fail transferFail(Long taskId, SysFlowTaskEntity task,
                                                         SysFlowInstanceEntity instance, String reason,
                                                         Map<Long, String> nameMap) {

        var fail = new FlowAdminTransferResultDTO.Fail();
        fail.setTaskId(taskId);
        fail.setReason(reason);
        if (task != null) {
            fail.setInstanceId(task.getInstanceId());
            fail.setNodeName(task.getNodeName());
            fail.setAssigneeName(nameMap.get(task.getAssigneeId()));
        }
        if (instance != null) {
            fail.setInstanceTitle(instance.getTitle());
        }
        return fail;
    
    }

    /**
         * 批量解析用户姓名（sys_user，分批500；查无者不含）
         *
         * @param userIds 用户ID列表（可含null）
         * @return 用户ID→姓名映射
         */
    Map<Long, String> userNameMap(List<Long> userIds) {

        var ids = userIds == null ? List.<Long>of() : userIds.stream().filter(Objects::nonNull).distinct().toList();
        var map = new HashMap<Long, String>();
        for (var part : ListUtils.splitList(ids, 500)) {
            db.queryable(SysUserEntity.class)
                    .where(u -> u.id().in(part))
                    .toList()
                    .forEach(u -> map.put(u.getId(), u.getName()));
        }
        return map;
    
    }

    void addSign(FlowOperateDTO dto) {

        var op = contextService.loadOpCtx(dto.getTaskId(), dto.getInstanceId(), true);
        checkPermission(op, "addSign");
        assertNotStartNode(op);
        AssertUtils.isFalse(FlowLevelChain.enabled(op.manualProps()),
                "人工节点[" + op.node().getName() + "]已启用逐级审批，不支持加签");
        AssertUtils.isTrue(op.manualProps() != null && FlowConst.APPROVAL_AND.equals(op.manualProps().getApprovalMode()),
                "仅会签节点支持加签");
        AssertUtils.isTrue(ListUtils.isNotEmpty(dto.getAssigneeIds()), "加签人员不能为空");
        //排除本节点已有未取消任务的人（已取消的任务不占用加签名额，允许重新加签）
        var existAssignees = db.queryable(SysFlowTaskEntity.class)
                .where(t -> t.nodeInstanceId().eq(op.task().getNodeInstanceId()))
                .where(t -> t.state().ne(FlowConst.TASK_CANCELLED))
                .select(t -> t.assigneeId())
                .toList();
        var targets = dto.getAssigneeIds().stream()
                .filter(id -> id != null && !existAssignees.contains(id))
                .distinct().toList();
        AssertUtils.isTrue(ListUtils.isNotEmpty(targets), "加签人员均已在本节点任务中");
        assertAssigneesInCurrentComp(targets);
        for (var targetId : targets) {
            var newTask = new SysFlowTaskEntity();
            newTask.setInstanceId(op.task().getInstanceId());
            newTask.setNodeInstanceId(op.task().getNodeInstanceId());
            newTask.setNodeId(op.task().getNodeId());
            newTask.setNodeName(op.task().getNodeName());
            newTask.setAssigneeId(targetId);
            newTask.setState(FlowConst.TASK_PENDING);
            newTask.setTaskKind(FlowConst.KIND_ADD_SIGN);
            newTask.setSourceTaskId(op.task().getId());
            newTask.setDueTime(op.task().getDueTime());
            newTask.setTimeoutAction(op.task().getTimeoutAction());
            newTask.setTimeoutNotified(false);
            db.insertable(newTask).executeRows();
            notifyService.notifyTaskArrived(op.flow(), op.node(), newTask);
            contextService.publishTaskEvent(BusinessType.UPDATE, FlowConst.ACTION_ADD_SIGN, op.flow(), newTask.getId(),
                    newTask.getNodeName(), targetId, AuthSupport.getLoginIdNotNull());
        }
        contextService.addRecord(op.flow().instance().getId(), op.node().getId(), op.node().getName(),
                AuthSupport.getLoginIdNotNull(), FlowConst.ACTION_ADD_SIGN, FlowStaticSupport.sanitizeComment(dto.getComment()),
                JsonUtils.serialize(Map.of("userIds", targets)));
        notifyService.refreshCurrentNodes(op.flow());
    
    }

    Long save(FlowOperateDTO dto) {

        var op = contextService.loadOpCtx(dto.getTaskId(), dto.getInstanceId(), true, null, true);
        if (!FlowConst.STATE_DRAFT.equals(op.flow().instance().getState())) {
            //发起草稿停在开始节点，开始节点无人工节点 permissions 配置；草稿保存只受任务归属约束，
            //可写字段仍由开始节点字段权限在 saveFormData 内过滤
            checkPermission(op, "save");
        }
        AssertUtils.notNull(dto.getData(), "表单数据不能为空");
        //暂存不校验节点必填：允许分次填写，必填在同意/重提时统一拦截
        var written = formContextService.saveFormData(op.flow(), op.node(), dto.getData(), dto.getVersion(), false, dto.getRemovedFileIds());
        contextService.addRecord(op.flow().instance().getId(), op.node().getId(), op.node().getName(),
                AuthSupport.getLoginIdNotNull(), FlowConst.ACTION_SAVE, FlowStaticSupport.sanitizeComment(dto.getComment()), null);
        contextService.publishTaskEvent(BusinessType.UPDATE, FlowConst.ACTION_SAVE, op.flow(), op.task().getId(),
                op.task().getNodeName(), op.task().getAssigneeId(), AuthSupport.getLoginIdNotNull());
        //暂存不重新加载页面，前端要靠返回值校准本地基线；未写库时版本没动，原样回传基线
        return written != null ? written : dto.getVersion();
    
    }

    void cc(FlowOperateDTO dto) {

        var op = contextService.loadOpCtx(dto.getTaskId(), dto.getInstanceId(), true);
        checkPermission(op, "cc");
        AssertUtils.isTrue(ListUtils.isNotEmpty(dto.getAssigneeIds()), "抄送人员不能为空");
        var targets = dto.getAssigneeIds().stream().filter(java.util.Objects::nonNull).distinct().toList();
        assertAssigneesInCurrentComp(targets);
        notifyService.materializeCc(op.flow().instance().getId(), op.node().getId(), targets);
        contextService.addRecord(op.flow().instance().getId(), op.node().getId(), op.node().getName(),
                AuthSupport.getLoginIdNotNull(), FlowConst.ACTION_CC, FlowStaticSupport.sanitizeComment(dto.getComment()),
                JsonUtils.serialize(Map.of("userIds", targets)));
        scriptAssistant.sendSiteMessage(targets,
                "抄送: " + op.flow().instance().getTitle(),
                "流程[" + op.flow().instance().getTitle() + "]在节点[" + op.node().getName() + "]抄送给您，请知悉",
                contextService.detailRoutePath(op.flow().instance()));
        contextService.publishTaskEvent(BusinessType.UPDATE, FlowConst.ACTION_CC, op.flow(), op.task().getId(),
                op.task().getNodeName(), op.task().getAssigneeId(), AuthSupport.getLoginIdNotNull());
    
    }

    /**
         * 校验转办/加签/抄送的目标用户是否均为当前租户下存在且启用的用户。
         * 这些ID会直接落库为办理人/抄送人，跨租户或已停用账号会形成无人能处理的待办，
         * 故在写库前统一拦截。不复用 IUserService.getByIds：其会并入不属任何租户的平台超管。
         *
         * @param assigneeIds 目标用户ID（可为空，为空时直接返回；调用方已各自校验非空）
         */
    void assertAssigneesInCurrentComp(List<Long> assigneeIds) {

        if (ListUtils.isEmpty(assigneeIds)) {
            return;
        }
        var ids = assigneeIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return;
        }
        //SysUserEntity 继承 CompEntity，查询自动按当前会话租户过滤
        var validIds = db.queryable(SysUserEntity.class)
                .where(u -> u.id().in(ids))
                .where(u -> u.enable().eq(true))
                .select(u -> u.id())
                .toList();
        for (var id : ids) {
            if (!validIds.contains(id)) {
                throw new ArgumentException("用户ID[" + id + "]不存在或不属于当前租户");
            }
        }
    
    }

    void voidInstance(FlowOperateDTO dto) {

        var op = contextService.loadOpCtx(dto.getTaskId(), dto.getInstanceId(), true);
        checkPermission(op, "void");
        var comment = FlowStaticSupport.sanitizeComment(dto.getComment());
        AssertUtils.isTrue(ContentSanitizer.hasText(comment), "作废意见不能为空");
        contextService.finishTask(op.task(), FlowConst.ACTION_VOID, comment);
        contextService.addRecord(op.flow().instance().getId(), op.node().getId(), op.node().getName(),
                AuthSupport.getLoginIdNotNull(), FlowConst.ACTION_VOID, comment, null);
        //作废节点由直连边驱动权限（设计器联动），正常必存在；补节点留痕与走线到达同口径，流程图方可显示作废路径
        var voidNode = op.flow().def().directVoidTarget(op.node().getId());
        if (voidNode != null) {
            contextService.registry().get(voidNode.getType()).advance(new FlowNodeContext(tokenService, contextService, notifyService, op.flow(), null,
                    op.nodeInstance().getTokenId(), voidNode, null));
        } else {
            //历史异常数据（无直连作废节点）兜底：跳过作废节点留痕，不阻断作废
            notifyService.finishInstance(op.flow(), FlowConst.STATE_VOIDED);
        }
    
    }

    void forceJump(FlowInterveneDTO dto) {

        var ctx = contextService.loadFlowCtx(dto.getInstanceId());
        var instance = ctx.instance();
        AssertUtils.isTrue(FlowConst.STATE_RUNNING.equals(instance.getState()), "流程实例未在进行中");
        var targetNode = ctx.def().getNode(dto.getTargetNodeId());
        AssertUtils.notNull(targetNode, "跳转目标节点不存在于流程定义");
        boolean toStart = contextService.registry().get(targetNode.getType()).startNode();
        AssertUtils.isTrue(toStart || contextService.registry().get(targetNode.getType()).manualNode(),
                "跳转目标节点必须为人工节点或开始节点");
        //目标节点与当前停留节点一致时拒绝（与"当前节点"口径同源：存活令牌所在节点）
        var currentTokenNodeIds = db.queryable(SysFlowTokenEntity.class)
                .where(t -> t.instanceId().eq(instance.getId()))
                .where(t -> t.state().ne(FlowConst.TOKEN_CONSUMED))
                .select(t -> t.nodeId())
                .toList();
        AssertUtils.isTrue(!currentTokenNodeIds.contains(dto.getTargetNodeId()), "目标节点与当前节点一致，无需强制跳转");
        //取消全部待办（含其站内消息）、关闭运行中节点记录、消耗全部运行令牌（多令牌实例收敛到目标节点单令牌）
        var now = LocalDateTime.now();
        //先取出停靠中的子流程令牌：其子实例不在本实例待办/令牌范围内，需按 subInstanceId 单独级联作废
        var dockedTokens = db.queryable(SysFlowTokenEntity.class)
                .where(t -> t.instanceId().eq(instance.getId()))
                .where(t -> t.state().eq(FlowConst.TOKEN_SUBPROCESS))
                .toList();
        contextService.cancelTasks(db.queryable(SysFlowTaskEntity.class)
                .where(t -> t.instanceId().eq(instance.getId()))
                .where(t -> t.state().eq(FlowConst.TASK_PENDING))
                .select(t -> t.id())
                .toList());
        db.updatable(SysFlowNodeInstanceEntity.class)
                .setColumns(ni -> {
                    ni.state().set(FlowConst.NODE_SKIPPED);
                    ni.endTime().set(now);
                })
                .where(ni -> ni.instanceId().eq(instance.getId()))
                .where(ni -> ni.state().eq(FlowConst.NODE_RUNNING))
                .executeRows();
        db.updatable(SysFlowTokenEntity.class)
                .setColumns(t -> t.state().set(FlowConst.TOKEN_CONSUMED))
                .where(t -> t.instanceId().eq(instance.getId()))
                .where(t -> t.state().ne(FlowConst.TOKEN_CONSUMED))
                .executeRows();
        //被跳过路径上的同步子实例一并作废（含子任务取消/消息撤回），避免其继续办理并把结果回写到已跳过的节点
        for (var docked : dockedTokens) {
            if (docked.getSubInstanceId() == null) {
                log.warn("[flow]强制跳转：实例[{}]子流程停靠令牌[{}]未记录子实例ID，无法级联作废（请人工核实）",
                        instance.getId(), docked.getId());
                continue;
            }
            tokenService.voidSkippedChild(ctx, docked.getSubInstanceId());
        }
        contextService.addRecord(instance.getId(), null, null, AuthSupport.getLoginIdNotNull(), FlowConst.ACTION_FORCE_JUMP,
                FlowStaticSupport.sanitizeComment(dto.getComment()), JsonUtils.serialize(Map.of(
                        "from", StringUtils.isEmpty(instance.getCurrentNodeNames()) ? "" : instance.getCurrentNodeNames(),
                        "to", targetNode.getName())));
        //不经连线直移到目标节点：重建令牌；人工节点按最新配置解析审批人生成待办，开始节点退回发起人重新提交
        var token = contextService.createToken(instance.getId(), targetNode.getId(), FlowConst.TOKEN_RUNNING, List.of());
        if (toStart) {
            notifyService.updateInstanceState(ctx, FlowConst.STATE_REJECTED);
            contextService.createInitiatorResubmitTask(ctx, token, instance.getCurrentNodeNames(), "被强制跳转回起点");
        } else {
            contextService.registry().get(targetNode.getType()).advance(new FlowNodeContext(tokenService, contextService, notifyService, ctx, token, token.getId(),
                    targetNode, null));
        }
        notifyService.refreshCurrentNodes(ctx);
        contextService.publishInstanceEvent(BusinessType.UPDATE, FlowConst.ACTION_FORCE_JUMP, ctx, AuthSupport.getLoginIdNotNull());
    
    }

    void forceEnd(FlowInterveneDTO dto) {

        var instance = db.queryable(SysFlowInstanceEntity.class).whereById(dto.getInstanceId()).firstOrNull();
        AssertUtils.notNull(instance, "流程实例不存在");
        //未终结口径（含发起草稿）：草稿被管理员终结时同步把未生效数据置 INVALID
        AssertUtils.isTrue(FlowConst.INSTANCE_UNFINISHED_STATES.contains(instance.getState()),
                "流程实例已终结");
        contextService.addRecord(instance.getId(), null, null, AuthSupport.getLoginIdNotNull(),
                FlowConst.ACTION_FORCE_END, FlowStaticSupport.sanitizeComment(dto.getComment()), null);
        //业务模型/版本定义缺失的历史实例仍允许终结：定义解析失败时降级为仅终结实例本体
        notifyService.finishInstance(new FlowCtx(instance, contextService.resolveDefinitionQuietly(instance), null),
                FlowConst.STATE_FORCE_FINISHED);
    
    }

    void submit(FlowOperateDTO dto) {

        var op = contextService.loadOpCtx(dto.getTaskId(), dto.getInstanceId(), true, dto.getNextAssignees(), true);
        AssertUtils.isTrue(contextService.registry().get(op.node().getType()).startNode(), "仅退回至发起人的任务可重新提交");
        var instance = op.flow().instance();
        var draft = FlowConst.STATE_DRAFT.equals(instance.getState());
        var comment = FlowStaticSupport.sanitizeComment(dto.getComment());
        //提交前脚本：data 可补全，经表单保存链路白名单过滤后回存（白名单外的补全键会被丢弃）
        scriptExecutor.runScripts(instance.getBusinessId(), BizDesignFieldConstants.EVENT_BEFORE_SUBMIT,
                instance.getModelId(), instance.getDataId(), instance.getId(),
                op.node().getId(), dto.getData());
        formContextService.saveFormData(op.flow(), op.node(), dto.getData(), dto.getVersion(), true, dto.getRemovedFileIds());
        if (draft) {
            //发起草稿首次提交：未生效数据的兑现（立即建行或置 PENDING）由业务侧按业务开关决定，
            //任一步失败整体回滚——业务行不落、草稿行仍 DRAFT、任务仍待办
            bizDataService.commitDraftData(instance.getId());
            //转正式在途：发起时间按正式提交时刻起算（草稿创建时间不计入流程耗时）
            var now = LocalDateTime.now();
            db.updatable(SysFlowInstanceEntity.class)
                    .setColumns(i -> {
                        i.state().set(FlowConst.STATE_RUNNING);
                        i.startTime().set(now);
                    })
                    .whereById(instance.getId()).executeRows();
            instance.setState(FlowConst.STATE_RUNNING);
            instance.setStartTime(now);
            notifyService.syncFlowRel(op.flow());
            //草稿创建时未写发起记录，首次提交补齐发起留痕
            contextService.addRecord(instance.getId(), op.node().getId(), op.node().getName(),
                    AuthSupport.getLoginIdNotNull(), FlowConst.ACTION_START, null, null);
        } else {
            //实例回到进行中，令牌从开始节点重新前进（条件重新评估）
            notifyService.updateInstanceState(op.flow(), FlowConst.STATE_RUNNING);
        }
        contextService.finishTask(op.task(), FlowConst.ACTION_SUBMIT, comment);
        //草稿首次提交、停在发起人待办的首次提交（hold 发起）与退回后重新提交共用本接口：
        //只有退回/强制跳转回起点生成的重提交待办记「重新提交」，其余记「提交」（任务/事件仍为 submit）
        contextService.addRecord(instance.getId(), op.node().getId(), op.node().getName(),
                AuthSupport.getLoginIdNotNull(),
                FlowStaticSupport.submitAction(draft, op.task().getTaskKind()), comment, null);
        contextService.publishInstanceEvent(BusinessType.UPDATE, FlowConst.ACTION_SUBMIT, op.flow(), AuthSupport.getLoginIdNotNull());
        contextService.publishTaskEvent(BusinessType.UPDATE, FlowConst.ACTION_SUBMIT, op.flow(), op.task().getId(),
                op.task().getNodeName(), op.task().getAssigneeId(), AuthSupport.getLoginIdNotNull());
        contextService.completeNodeInstance(op.nodeInstance().getId());
        var token = db.queryable(SysFlowTokenEntity.class).whereById(op.nodeInstance().getTokenId()).firstOrNull();
        AssertUtils.notNull(token, "节点令牌不存在");
        tokenService.moveAlongFirstEdge(op.flow(), token, op.node(), instance.getInitiatorId());
    
    }

    int triggerEvent(String eventName, Long instanceId) {

        AssertUtils.isTrue(StringUtils.isNotEmpty(eventName), "事件名称不能为空");
        AssertUtils.notNull(instanceId, "实例ID不能为空");
        var ctx = contextService.loadFlowCtx(instanceId);
        AssertUtils.isTrue(FlowConst.STATE_RUNNING.equals(ctx.instance().getState()), "流程实例未在进行中");
        var tokens = db.queryable(SysFlowTokenEntity.class)
                .where(t -> t.instanceId().eq(instanceId))
                .where(t -> t.state().eq(FlowConst.TOKEN_WAITING_EVENT))
                .where(t -> t.waitingEvent().eq(eventName))
                .toList();
        if (tokens.isEmpty()) {
            return 0;
        }
        var operatorId = AuthSupport.getLoginId();
        var userInfo = AuthSupport.getUserInfo();
        var superAdmin = userInfo != null && userInfo.isSuperAdmin();
        //事件白名单：仅放行当前等待节点配置中声明的事件名（令牌 waitingEvent 可能是旧配置残留）
        var declaredNodeIds = new LinkedHashSet<String>();
        for (var token : tokens) {
            if (declaresEvent(ctx, token.getNodeId(), eventName)) {
                declaredNodeIds.add(token.getNodeId());
            }
        }
        if (declaredNodeIds.isEmpty() && !superAdmin) {
            throw new ArgumentException("事件[" + eventName + "]未在当前等待节点的配置中声明");
        }
        //触发权限：超管、发起人、当前等待节点的在办人（仍有待办）；抄送人与历史办理人不再计入
        if (!superAdmin && !Objects.equals(operatorId, ctx.instance().getInitiatorId())
                && !hasWaitingNodePendingTask(instanceId, declaredNodeIds, operatorId)) {
            throw new PermissionException("仅发起人、当前等待节点办理人或超管可触发该流程事件");
        }
        var triggered = 0;
        for (var token : tokens) {
            //非超管只能触发其节点配置中声明的同名事件，未声明的历史令牌一律跳过
            if (!superAdmin && !declaredNodeIds.contains(token.getNodeId())) {
                continue;
            }
            db.updatable(SysFlowTokenEntity.class)
                    .setColumns(t -> t.state().set(FlowConst.TOKEN_RUNNING))
                    .whereById(token.getId()).executeRows();
            token.setState(FlowConst.TOKEN_RUNNING);
            db.updatable(SysFlowNodeInstanceEntity.class)
                    .setColumns(ni -> {
                        ni.state().set(FlowConst.NODE_COMPLETED);
                        ni.endTime().set(LocalDateTime.now());
                    })
                    .where(ni -> ni.tokenId().eq(token.getId()))
                    .where(ni -> ni.state().eq(FlowConst.NODE_RUNNING))
                    .executeRows();
            var node = ctx.def().getNode(token.getNodeId());
            //操作留痕：操作人、事件名、命中的令牌（审计与排查同一接口反复试探）
            contextService.addRecord(instanceId, token.getNodeId(), node == null ? null : node.getName(),
                    operatorId, FlowConst.ACTION_TRIGGER_EVENT, "触发事件[" + eventName + "]",
                    JsonUtils.serialize(Map.of("event", eventName, "tokenId", token.getId())));
            tokenService.moveAlongFirstEdge(ctx, token, node, null);
            triggered++;
        }
        return triggered;
    
    }

    /**
         * 判定等待事件节点当前配置是否声明了指定事件（节点缺失/类型不符/未配置事件名均视为未声明）
         *
         * @param ctx       运行上下文
         * @param nodeId    等待事件节点ID
         * @param eventName 待触发的事件名
         * @return true=该节点声明了该事件
         */
    private boolean declaresEvent(FlowCtx ctx, String nodeId, String eventName) {

        var node = ctx.def().getNode(nodeId);
        if (node == null || !FlowConst.TYPE_WAIT_EVENT.equals(node.getType())) {
            return false;
        }
        var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.WaitEvent.class);
        return props != null && eventName.equals(props.getEventName());
    
    }

    /**
         * 判定指定用户是否为当前等待节点的在办人：该节点存在其未办结的待办任务
         *
         * @param instanceId 实例ID
         * @param nodeIds    当前等待事件节点ID集合
         * @param userId     当前登录人（可为null）
         * @return true=是该节点在办人
         */
    private boolean hasWaitingNodePendingTask(Long instanceId, Set<String> nodeIds, Long userId) {

        if (userId == null || nodeIds.isEmpty()) {
            return false;
        }
        return db.queryable(SysFlowTaskEntity.class)
                .where(t -> t.instanceId().eq(instanceId))
                .where(t -> t.state().eq(FlowConst.TASK_PENDING))
                .where(t -> t.assigneeId().eq(userId))
                .where(t -> t.nodeId().in(nodeIds))
                .any();
    
    }

    /**
         * 校验节点 permissions 是否允许指定操作（历史字段 allowReject 等同 permissions 含 reject）
         *
         * @param op   操作上下文（人工节点）
         * @param perm 操作标识（reject/transfer/cc/save/addSign/void）
         */
    void checkPermission(OpCtx op, String perm) {

        var props = op.manualProps();
        AssertUtils.notNull(props, "当前节点不支持该操作");
        boolean allowed = ListUtils.isNotEmpty(props.getPermissions()) && props.getPermissions().contains(perm);
        if (!allowed && "reject".equals(perm)) {
            allowed = Boolean.TRUE.equals(props.getAllowReject());
        }
        AssertUtils.isTrue(allowed, "当前节点不允许[" + perm + "]操作");
    
    }

    /**
         * 发起节点的待办只能通过「重新提交」办理：approve/reject 等操作一旦放行，
         * 任务办结但令牌不推进，实例会卡死在退回态且再无任何待办，只能管理员强跳
         */
    void assertNotStartNode(OpCtx op) {

        AssertUtils.isTrue(!contextService.registry().get(op.node().getType()).startNode(),
                "发起节点的任务请通过「重新提交」办理");
    
    }
}

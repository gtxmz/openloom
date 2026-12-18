package com.openloom.core.service.impl.flow;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.LockKey;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.exception.ConcurrentModifyException;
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
import org.noear.solon.annotation.Inject;
import static com.openloom.core.service.impl.flow.FlowTypes.*;

/**
 * 轻量工作流引擎实现：令牌（Token）驱动推进。
 * 实例持若干令牌（位于某节点），节点完成后令牌沿边移动；并行节点消耗1令牌按出边克隆N个；
 * 聚合节点停靠后按策略放行；退回=令牌移回目标节点；全部令牌消耗则实例结束。
 */
@Component
@Valid
@XSlf4j
public class FlowEngineService extends BaseService<SysFlowInstanceEntity, SysFlowInstanceEntityProxy> implements IFlowEngineService, TableSyncProvider {

    @Inject
    private IFlowEngineService self;

    @Inject
    private FlowContextSupport contextService;

    @Inject
    private FlowManualTaskService manualTaskService;

    @Inject
    private FlowTokenService tokenService;

    @Inject
    private FlowNotifyService notifyService;

    @Inject
    private FlowAssigneeProbeService assigneeProbeService;

    @Inject
    private FlowStartService startService;

    /**
     * 引擎依赖的流程表清单（启动期由 TableSchemaSyncInitializer 统一判存建表/补列）
     */
    public static final Class<?>[] SYNC_TABLES = {
            SysFlowInstanceEntity.class, SysFlowTokenEntity.class, SysFlowNodeInstanceEntity.class,
            SysFlowTaskEntity.class, SysFlowRecordEntity.class, SysFlowCcEntity.class};

    @Override
    public Class<?>[] syncTables() {

        return SYNC_TABLES;
    
    }

    @Override
    @Transaction
    public Long startFlow(Long workflowId, Long businessId, Long modelId, Long dataId, String title, Long preInstanceId,
                          Map<String, List<Long>> nextAssignees) {
        return startService.startFlow(workflowId, businessId, modelId, dataId, title, preInstanceId, nextAssignees);
    }

    @Override
    @Transaction
    public FlowStartResult startFlow(Long workflowId, Long businessId, Long modelId, Long dataId, String title,
                                     Long preInstanceId, Map<String, List<Long>> nextAssignees, FlowStartMode mode) {
        return startService.startFlow(workflowId, businessId, modelId, dataId, title, preInstanceId, nextAssignees, mode);
    }

    @Override
    @Transaction
    public Long createDraftInstance(Long workflowId, Long businessId, Long modelId, Long dataId, String title) {
        return startService.createDraftInstance(workflowId, businessId, modelId, dataId, title);
    }

    @Override
    @Lock(value = LockKey.FLOW_OPERATE + "${instanceId}", name = "流程操作")
    @Transaction
    public void cancelDraft(Long taskId, Long instanceId) {
        startService.cancelDraft(taskId, instanceId);
    }

    @Override
    @Lock(value = LockKey.FLOW_OPERATE + "${instanceId}", name = "流程操作")
    @Transaction
    public void cancelPendingStart(Long taskId, Long instanceId) {
        startService.cancelPendingStart(taskId, instanceId);
    }

    @Override
    @Lock(value = LockKey.FLOW_OPERATE + "${dto.instanceId}", name = "流程操作")
    @Transaction
    public boolean approve(FlowOperateDTO dto) {
        return manualTaskService.approve(dto);
    }

    @Override
    public void autoPass(Long taskId) {
        self.autoPassLocked(taskId, resolveTaskInstanceId(taskId));
    }

    @Override
    @Lock(value = LockKey.FLOW_OPERATE + "${instanceId}", name = "流程操作")
    @Transaction
    public void autoPassLocked(Long taskId, Long instanceId) {
        manualTaskService.autoPass(taskId);
    }

    @Override
    @Lock(value = LockKey.FLOW_OPERATE + "${dto.instanceId}", name = "流程操作")
    @Transaction
    public boolean reject(FlowOperateDTO dto) {
        return manualTaskService.reject(dto);
    }

    @Override
    public List<FlowRejectTargetDTO> listRejectTargets(Long taskId) {
        return manualTaskService.listRejectTargets(taskId);
    }

    @Override
    public void autoReject(Long taskId) {
        self.autoRejectLocked(taskId, resolveTaskInstanceId(taskId));
    }

    @Override
    @Lock(value = LockKey.FLOW_OPERATE + "${instanceId}", name = "流程操作")
    @Transaction
    public void autoRejectLocked(Long taskId, Long instanceId) {
        manualTaskService.autoReject(taskId);
    }

    /**
     * 查询任务所属实例ID（自动办结前取实例级锁key；任务不存在直接报错）
     */
    private Long resolveTaskInstanceId(Long taskId) {
        var task = db.queryable(SysFlowTaskEntity.class).whereById(taskId).firstOrNull();
        AssertUtils.notNull(task, "任务不存在或已删除");
        return task.getInstanceId();
    }

    @Override
    @Lock(value = LockKey.FLOW_OPERATE + "${dto.instanceId}", name = "流程操作")
    @Transaction
    public void transfer(FlowOperateDTO dto) {
        manualTaskService.transfer(dto);
    }

    @Override
    public FlowAdminTransferResultDTO adminTransfer(FlowAdminTransferDTO dto) {

        var taskIds = dto.getTaskIds().stream().filter(Objects::nonNull).distinct().toList();
        AssertUtils.isTrue(ListUtils.isNotEmpty(taskIds), "待转办任务不能为空");
        var targetUserId = dto.getTargetUserId();
        AssertUtils.notNull(targetUserId, "目标办理人不能为空");
        //目标人须为本租户启用用户（入参错误直接整批拒绝，不做部分转办）
        manualTaskService.assertAssigneesInCurrentComp(List.of(targetUserId));
        var rawComment = FlowStaticSupport.sanitizeComment(dto.getComment());
        var comment = StringUtils.isEmpty(rawComment) ? "管理员转办" : rawComment;
        //任务→实例映射：实例查询自带租户过滤，同时完成跨租户任务的二次校验
        var tasks = db.queryable(SysFlowTaskEntity.class).where(t -> t.id().in(taskIds)).toList();
        var taskById = tasks.stream().collect(Collectors.toMap(SysFlowTaskEntity::getId, t -> t, (a, _) -> a));
        var instanceIds = tasks.stream().map(SysFlowTaskEntity::getInstanceId).distinct().toList();
        var instanceById = instanceIds.isEmpty() ? Map.<Long, SysFlowInstanceEntity>of()
                : db.queryable(SysFlowInstanceEntity.class).where(i -> i.id().in(instanceIds)).toList().stream()
                .collect(Collectors.toMap(SysFlowInstanceEntity::getId, i -> i, (a, _) -> a));
        var nameMap = manualTaskService.userNameMap(tasks.stream().map(SysFlowTaskEntity::getAssigneeId).toList());
        var result = new FlowAdminTransferResultDTO();
        //预检不通过的任务直接记失败（不存在/跨租户/已处理），不进入实例分组
        var groupedTaskIds = new LinkedHashMap<Long, List<Long>>();
        for (var taskId : taskIds) {
            var task = taskById.get(taskId);
            var instance = task == null ? null : instanceById.get(task.getInstanceId());
            if (task == null || instance == null) {
                result.getFails().add(manualTaskService.transferFail(taskId, task, null, "任务不存在或不属于当前租户", nameMap));
                continue;
            }
            if (!FlowConst.TASK_PENDING.equals(task.getState())) {
                result.getFails().add(manualTaskService.transferFail(taskId, task, instance, "任务已处理，请刷新后重试", nameMap));
                continue;
            }
            groupedTaskIds.computeIfAbsent(task.getInstanceId(), _ -> new ArrayList<>()).add(taskId);
        }
        //逐实例独立事务：单实例失败只回滚该实例，其余实例照常转办
        groupedTaskIds.forEach((instanceId, ids) -> {
            try {
                result.getFails().addAll(self.adminTransferInstance(instanceId, ids, targetUserId, comment));
            } catch (BusinessException e) {
                var instance = instanceById.get(instanceId);
                ids.forEach(id -> result.getFails().add(manualTaskService.transferFail(id, taskById.get(id), instance, e.getMessage(), nameMap)));
            }
        });
        result.setFailCount(result.getFails().size());
        result.setSuccessCount(taskIds.size() - result.getFailCount());
        return result;
    
    }

    @Override
    @Lock(value = LockKey.FLOW_OPERATE + "${instanceId}", name = "流程干预")
    @Transaction
    public List<FlowAdminTransferResultDTO.Fail> adminTransferInstance(Long instanceId, List<Long> taskIds,
                                                                      Long targetUserId, String comment) {

        var skipped = new ArrayList<FlowAdminTransferResultDTO.Fail>();
        var operatorId = AuthSupport.getLoginIdNotNull();
        var nameMap = manualTaskService.userNameMap(db.queryable(SysFlowTaskEntity.class)
                .where(t -> t.id().in(taskIds))
                .select(t -> t.assigneeId())
                .toList());
        FlowCtx lastCtx = null;
        for (var taskId : taskIds) {
            var op = contextService.loadOpCtx(taskId, instanceId, false);
            //仅进行中的实例可转办（REJECTED=退回发起人待重提交，DRAFT=发起草稿）
            AssertUtils.isTrue(FlowConst.STATE_RUNNING.equals(op.flow().instance().getState()), "流程实例未在进行中");
            manualTaskService.assertNotStartNode(op);
            if (targetUserId.equals(op.task().getAssigneeId())) {
                //目标人已是该待办办理人：逐条跳过，不打断同实例其它待办
                skipped.add(manualTaskService.transferFail(op.task().getId(), op.task(), op.flow().instance(),
                        "目标办理人已是该待办办理人", nameMap));
                continue;
            }
            manualTaskService.transferCore(op, targetUserId, comment, operatorId, true);
            lastCtx = op.flow();
        }
        if (lastCtx != null) {
            notifyService.refreshCurrentNodes(lastCtx);
        }
        return skipped;
    
    }

    @Override
    @Lock(value = LockKey.FLOW_OPERATE + "${dto.instanceId}", name = "流程操作")
    @Transaction
    public void addSign(FlowOperateDTO dto) {
        manualTaskService.addSign(dto);
    }

    @Override
    @Lock(value = LockKey.FLOW_OPERATE + "${dto.instanceId}", name = "流程操作")
    @Transaction
    public Long save(FlowOperateDTO dto) {
        return manualTaskService.save(dto);
    }

    @Override
    @Lock(value = LockKey.FLOW_OPERATE + "${dto.instanceId}", name = "流程操作")
    @Transaction
    public void cc(FlowOperateDTO dto) {
        manualTaskService.cc(dto);
    }

    @Override
    @Lock(value = LockKey.FLOW_OPERATE + "${dto.instanceId}", name = "流程操作")
    @Transaction
    public void voidInstance(FlowOperateDTO dto) {
        manualTaskService.voidInstance(dto);
    }

    @Override
    @Lock(value = LockKey.FLOW_OPERATE + "${dto.instanceId}", name = "流程干预")
    @Transaction
    public void forceJump(FlowInterveneDTO dto) {
        manualTaskService.forceJump(dto);
    }

    @Override
    @Lock(value = LockKey.FLOW_OPERATE + "${dto.instanceId}", name = "流程干预")
    @Transaction
    public void forceEnd(FlowInterveneDTO dto) {
        manualTaskService.forceEnd(dto);
    }

    @Override
    @Lock(value = LockKey.FLOW_OPERATE + "${dto.instanceId}", name = "流程操作")
    @Transaction
    public void submit(FlowOperateDTO dto) {
        manualTaskService.submit(dto);
    }

    @Override
    @Lock(value = LockKey.FLOW_OPERATE + "${instanceId}", name = "流程操作")
    @Transaction
    public int triggerEvent(String eventName, Long instanceId) {
        return manualTaskService.triggerEvent(eventName, instanceId);
    }

    @Override
    @Transaction
    public int resumePausedForPlugin(String pluginId) {
        return tokenService.resumePausedForPlugin(pluginId);
    }

    @Override
    public List<FlowPrevAssigneeDTO> probePrevAssignees(FlowProbeDTO dto) {
        return assigneeProbeService.probePrevAssignees(dto);
    }

    /**
         * 获取实例引用的版本定义原文（实时读取）：实例只保留 workflowVersion 引用，
         * 定义内容以版本行为唯一真源（版本行结构从创建起恒不变，修改发布只允许配置级变更）
         *
         * @param instance 流程实例
         * @return 定义原文JSON（不为空，版本引用或版本行缺失时报错）
         */
    @Override
    public String effectiveDefinitionJson(SysFlowInstanceEntity instance) {
        return contextService.effectiveDefinitionJson(instance);
    }
}

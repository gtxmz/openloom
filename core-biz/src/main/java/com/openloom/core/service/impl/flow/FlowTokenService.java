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
import com.openloom.core.domain.notice.NoticeScopeType;
import com.openloom.core.domain.notice.NoticeType;
import com.openloom.core.domain.notice.SysNoticeDTO;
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
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import com.openloom.common.domain.common.LockType;
import com.openloom.core.listener.LockedVoidListener;
import com.openloom.core.service.cache.ILockService;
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
 * {@code FlowEngineService} 拆分协作类：Token 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class FlowTokenService extends BaseService<SysFlowInstanceEntity, SysFlowInstanceEntityProxy> {

    /**
     * 子→父联动抢父实例门面锁的等待时长（秒）：与用户操作抢锁失败时抛异常回滚本次操作，由用户重试
     */
    private static final long PARENT_LOCK_WAIT_SECONDS = 10;

    @Inject
    private ILockService lockService;
    @Inject
    private FlowContextSupport contextService;
    @Inject
    private FlowManualTaskService manualTaskService;
    @Inject
    private FlowNotifyService notifyService;
    @Inject
    private FlowStartService startService;
    @Inject
    private FlowAssigneeResolver assigneeResolver;
    @Inject
    private IBizDataService bizDataService;
    @Inject
    private FlowOrgRefResolver orgRefResolver;
    @Inject
    private INoticeService noticeService;

    void advance(FlowCtx ctx, SysFlowTokenEntity token, Long prevActor) {

        var depth = FlowStaticSupport.ADVANCE_DEPTH.get() + 1;
        FlowStaticSupport.assertAdvanceDepth(depth);
        if (depth == 100 || depth == 200) {
            log.warn("[flow]实例[{}]单次推进已达{}跳，当前节点[{}]，请检查条件分支是否成环",
                    ctx.instance().getId(), depth, token.getNodeId());
        }
        FlowStaticSupport.ADVANCE_DEPTH.set(depth);
        try {
            advanceInternal(ctx, token, prevActor);
        } finally {
            FlowStaticSupport.ADVANCE_DEPTH.set(depth - 1);
        }
    
    }

    /**
         * 推进实现（深度计数由 {@link #advance} 包裹）
         *
         * @param ctx       运行上下文
         * @param token     令牌
         * @param prevActor 上一动作人
         */
    void advanceInternal(FlowCtx ctx, SysFlowTokenEntity token, Long prevActor) {
        if (!FlowConst.STATE_RUNNING.equals(ctx.instance().getState())) {
            //实例已结束（如并行分支先行到达结束节点），剩余分支令牌停止推进
            return;
        }
        var node = ctx.def().getNode(token.getNodeId());
        AssertUtils.notNull(node, "流程定义中不存在节点[" + token.getNodeId() + "]");
        var registry = contextService.registry();
        String owner = registry.ownerOf(node.getType());
        com.openloom.core.kernel.plugin.PluginDrainRegistry.enter(owner);
        try {
            registry.get(node.getType()).advance(new FlowNodeContext(this, contextService, notifyService, ctx, token, token.getId(), node, prevActor));
        } catch (com.openloom.core.kernel.plugin.PluginNodeUnavailableException e) {
            pauseForPlugin(ctx, e);
        } finally {
            com.openloom.core.kernel.plugin.PluginDrainRegistry.exit(owner);
        }
    
    }

    /**
     * 插件节点不可用降级：实例暂停等待插件，令牌原地停靠；插件恢复后由对账触发续推
     *
     * @param ctx 运行上下文
     * @param e   插件节点不可用异常
     */
    private void pauseForPlugin(FlowCtx ctx, com.openloom.core.kernel.plugin.PluginNodeUnavailableException e) {
        var instance = ctx.instance();
        if (FlowConst.STATE_PAUSED_WAIT_PLUGIN.equals(instance.getState())) {
            return;
        }
        instance.setState(FlowConst.STATE_PAUSED_WAIT_PLUGIN);
        db.updatable(SysFlowInstanceEntity.class)
                .setColumns(i -> i.state().set(FlowConst.STATE_PAUSED_WAIT_PLUGIN))
                .whereById(instance.getId())
                .executeRows();
        log.warn("[flow]实例[{}]暂停等待插件节点[{}]：{}", instance.getId(), e.nodeType(), e.getMessage());
    }

    /**
     * 插件恢复后续推：扫描暂停等待该插件的实例，把停在插件节点的令牌重新推进
     * <p>实例先置回 RUNNING 再推进；单个实例失败不影响其余实例。</p>
     *
     * @param pluginId 插件ID
     * @return 成功恢复的实例数
     */
    int resumePausedForPlugin(String pluginId) {
        if (StringUtils.isEmpty(pluginId)) {
            return 0;
        }
        var paused = db.queryable(SysFlowInstanceEntity.class)
                .where(i -> i.state().eq(FlowConst.STATE_PAUSED_WAIT_PLUGIN))
                .toList();
        int resumed = 0;
        for (var instance : paused) {
            try {
                var ctx = contextService.loadFlowCtx(instance.getId());
                var tokens = db.queryable(SysFlowTokenEntity.class)
                        .where(t -> t.instanceId().eq(instance.getId()))
                        .where(t -> t.state().eq(FlowConst.TOKEN_RUNNING))
                        .toList();
                var matched = new ArrayList<SysFlowTokenEntity>();
                for (var token : tokens) {
                    var node = ctx.def().getNode(token.getNodeId());
                    if (node != null && pluginId.equals(contextService.registry().ownerOf(node.getType()))) {
                        matched.add(token);
                    }
                }
                if (matched.isEmpty()) {
                    continue;
                }
                db.updatable(SysFlowInstanceEntity.class)
                        .setColumns(i -> i.state().set(FlowConst.STATE_RUNNING))
                        .whereById(instance.getId())
                        .executeRows();
                ctx.instance().setState(FlowConst.STATE_RUNNING);
                for (var token : matched) {
                    advance(ctx, token, null);
                }
                resumed++;
                log.info("[flow]实例[{}]插件[{}]恢复后续推", instance.getId(), pluginId);
            } catch (Throwable e) {
                log.warn("[flow]实例[{}]插件恢复续推失败: {}", instance.getId(), e.toString());
            }
        }
        return resumed;
    }

    /**
         * 沿节点第一条出边移动令牌并继续推进（出边顺序即优先级，正常由设计器保证单出边）
         *
         * @param ctx       运行上下文
         * @param token     令牌
         * @param node      当前节点（取名为移动日志用）
         * @param prevActor 上一动作人（透传给目标节点）
         */
    void moveAlongFirstEdge(FlowCtx ctx, SysFlowTokenEntity token, FlowNode node, Long prevActor) {

        var edges = ctx.def().outEdges(node.getId());
        AssertUtils.isTrue(ListUtils.isNotEmpty(edges), "节点[" + node.getName() + "]没有可用的出边，请检查流程设计");
        moveTo(ctx, token, edges.getFirst(), prevActor);
    
    }

    /**
         * 令牌沿指定边移动到目标节点（记录激活边供聚合节点过滤）并继续推进
         *
         * @param ctx       运行上下文
         * @param token     令牌
         * @param edge      目标边（非驳回线）
         * @param prevActor 上一动作人（透传给目标节点）
         */
    void moveTo(FlowCtx ctx, SysFlowTokenEntity token, FlowEdge edge, Long prevActor) {

        var activated = contextService.parseActivatedEdges(token.getActivatedEdges());
        if (!activated.contains(edge.getId())) {
            activated.add(edge.getId());
        }
        var activatedJson = JsonUtils.serialize(activated);
        db.updatable(SysFlowTokenEntity.class)
                .setColumns(t -> {
                    t.nodeId().set(edge.getTargetNodeId());
                    t.activatedEdges().set(activatedJson);
                })
                .whereById(token.getId()).executeRows();
        token.setNodeId(edge.getTargetNodeId());
        token.setActivatedEdges(activatedJson);
        advance(ctx, token, prevActor);
    
    }

    /**
         * 创建一轮人工节点待办：节点执行记录 + 每人一条待办任务（含超时配置）+ 到达通知。
         * 逐级审批每转交一级复用本方法新建一轮，令牌始终停靠在本节点
         *
         * @param ctx       运行上下文
         * @param node      人工节点
         * @param assignees 本轮审批人（非空）
         * @param props     人工节点属性（超时配置来源）
         * @param tokenId   进入令牌ID
         * @return 本轮节点执行记录
         */
    SysFlowNodeInstanceEntity createManualRound(FlowCtx ctx, FlowNode node, List<Long> assignees,
                                                        FlowNodeProps.Manual props, Long tokenId) {

        var nodeInstance = contextService.addNodeInstance(ctx.instance().getId(), node, FlowConst.NODE_RUNNING, tokenId);
        for (var assigneeId : assignees) {
            var task = new SysFlowTaskEntity();
            task.setInstanceId(ctx.instance().getId());
            task.setNodeInstanceId(nodeInstance.getId());
            task.setNodeId(node.getId());
            task.setNodeName(node.getName());
            task.setAssigneeId(assigneeId);
            task.setState(FlowConst.TASK_PENDING);
            task.setTaskKind(FlowConst.KIND_NORMAL);
            var timeout = props.getTimeout();
            if (timeout != null && timeout.getHours() != null && StringUtils.isNotEmpty(timeout.getAction())) {
                task.setDueTime(LocalDateTime.now().plusMinutes((long) (timeout.getHours() * 60)));
                task.setTimeoutAction(timeout.getAction());
                task.setTimeoutNotified(false);
            }
            db.insertable(task).executeRows();
            notifyService.notifyTaskArrived(ctx, node, task);
        }
        return nodeInstance;
    
    }

    /**
         * 组装条件节点流程变量：actor=上一动作人（为空回落发起人）；同一人时档案只查一次库，
         * 用户不存在按等级0/无上级/无角色降级
         *
         * @param instance  流程实例
         * @param prevActor 上一动作人（可为null）
         * @return 变量映射（operator/initiator/instance 三个命名空间）
         */
    Map<String, Object> buildConditionVars(SysFlowInstanceEntity instance, Long prevActor) {

        var actorId = prevActor != null ? prevActor : instance.getInitiatorId();
        var actorProfile = assigneeResolver.conditionProfile(actorId);
        var initiatorProfile = Objects.equals(actorId, instance.getInitiatorId())
                ? actorProfile : assigneeResolver.conditionProfile(instance.getInitiatorId());
        return FlowConditionVars.of(instance, actorProfile, initiatorProfile);
    
    }

    /**
         * 解析子实例发起人：parentInitiator=父发起人（缺省）；prevOperator=父当前节点执行人
         * （系统/脚本推进无操作人时回落父发起人）；fixed=固定人员
         *
         * @param ctx       运行上下文
         * @param props     子流程节点属性
         * @param node      子流程节点
         * @param prevActor 上一动作人（可为null）
         * @return 子实例发起人用户ID
         */
    Long subprocessInitiatorId(FlowCtx ctx, FlowNodeProps.Subprocess props, FlowNode node, Long prevActor) {

        var type = StringUtils.isNotEmpty(props.getInitiatorType())
                ? props.getInitiatorType() : FlowConst.SUBPROCESS_INITIATOR_PARENT;
        if (FlowConst.SUBPROCESS_INITIATOR_FIXED.equals(type)) {
            var fixedId = userIdByAccount(props.getInitiatorAccount());
            AssertUtils.notNull(fixedId, "子流程节点[" + node.getName() + "]未配置固定发起人或固定发起人不存在");
            return fixedId;
        }
        if (FlowConst.SUBPROCESS_INITIATOR_PREV_OPERATOR.equals(type) && prevActor != null) {
            return prevActor;
        }
        return ctx.instance().getInitiatorId();
    
    }

    /**
         * 按账号解析用户ID（忽略大小写；账号为空或用户不存在返回null）
         *
         * @param account 用户账号（可为null）
         * @return 用户ID；解析不到时返回null
         */
    Long userIdByAccount(String account) {

        if (StringUtils.isEmpty(account)) {
            return null;
        }
        var ids = orgRefResolver.userIds(List.of(account.trim()));
        return ids.isEmpty() ? null : ids.getFirst();
    
    }

    /**
         * 查找可复用的子实例：父再次到达子流程节点时，最近一次子实例仍处运行中/已退回（等重提交）则复用；
         * 已被其它停靠令牌绑定的不复用（并行分支同节点令牌各持子实例）
         *
         * @param ctx   运行上下文
         * @param node  子流程节点
         * @param token 当前父令牌
         * @return 可复用子实例；无则返回null（新建）
         */
    SysFlowInstanceEntity findReusableChild(FlowCtx ctx, FlowNode node, SysFlowTokenEntity token) {

        //子流程回调可能发生在无会话租户的异步/系统线程，子实例归属与父实例一致，须跳过租户过滤
        var child = db.queryable(SysFlowInstanceEntity.class)
                .configure(c -> c.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                .where(i -> i.parentInstanceId().eq(ctx.instance().getId()))
                .where(i -> i.parentNodeId().eq(node.getId()))
                .orderBy(i -> i.id().desc())
                .firstOrNull();
        if (child == null || !(FlowConst.STATE_RUNNING.equals(child.getState())
                || FlowConst.STATE_REJECTED.equals(child.getState()))) {
            return null;
        }
        //空壳判定：既无待办任务也无存活令牌，说明上次触发失败留下半成品（启动中断）；复用会永久停靠，作废后新建
        if (!hasUnfinishedWork(child.getId())) {
            voidChildInstance(child);
            return null;
        }
        var bound = db.queryable(SysFlowTokenEntity.class)
                .where(t -> t.subInstanceId().eq(child.getId()))
                .where(t -> t.state().eq(FlowConst.TOKEN_SUBPROCESS))
                .where(t -> t.id().ne(token.getId()))
                .firstOrNull();
        return bound != null ? null : child;
    
    }

    /**
     * 判定子实例是否仍有未完成推进信号：存在待办任务或存活令牌（非 CONSUMED）
     *
     * @param childId 子实例ID
     * @return true=有未完成工作，可复用
     */
    boolean hasUnfinishedWork(Long childId) {

        var pending = db.queryable(SysFlowTaskEntity.class)
                .configure(c -> c.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                .where(t -> t.instanceId().eq(childId))
                .where(t -> t.state().eq(FlowConst.TASK_PENDING))
                .firstOrNull();
        if (pending != null) {
            return true;
        }
        var alive = db.queryable(SysFlowTokenEntity.class)
                .configure(c -> c.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                .where(t -> t.instanceId().eq(childId))
                .where(t -> t.state().ne(FlowConst.TOKEN_CONSUMED))
                .firstOrNull();
        return alive != null;
    
    }

    /**
     * 作废触发失败留下的空壳子实例（无待办/无存活令牌），联动失效其未生效数据，避免被后续复用导致父流程永久停靠
     *
     * @param child 空壳子实例
     */
    void voidChildInstance(SysFlowInstanceEntity child) {

        try {
            notifyService.finishInstance(new FlowCtx(child, contextService.resolveDefinitionQuietly(child), null),
                    FlowConst.STATE_VOIDED);
            log.warn("[flow]子流程实例[{}]无待办任务且无存活令牌，判定为触发失败空壳，已作废", child.getId());
        } catch (Exception e) {
            //作废失败不阻断新建：新实例ID更大，后续查询不再命中该空壳
            log.error("[flow]作废空壳子流程实例[{}]失败：{}", child.getId(), e.getMessage(), e);
        }
    
    }

    /**
         * 父令牌停靠子流程节点（等待子实例完成），同步内存状态
         *
         * @param token 父令牌
         */
    void dockSubprocessToken(SysFlowTokenEntity token) {

        db.updatable(SysFlowTokenEntity.class)
                .setColumns(t -> t.state().set(FlowConst.TOKEN_SUBPROCESS))
                .whereById(token.getId()).executeRows();
        token.setState(FlowConst.TOKEN_SUBPROCESS);
    
    }

    /**
         * 组装并提交子数据创建（子数据独立：系统代建，不跑业务脚本/字段权限）
         *
         * @param ctx         运行上下文（父发起人/租户/模型数据定位）
         * @param subWorkflow 子工作流
         * @param subModelId  子业务主表模型ID
         * @param props       子流程节点属性（取输入映射）
         * @param subTitle    子流程标题（流程关联记录当前节点名初值）
         * @param initiatorId 子实例发起人（同口径写子数据创建人审计列）
         * @return 保存结果（数据ID/单据号/流程关联记录ID）
         */
    BizDataSaveResult createChildData(FlowCtx ctx, SysBizWorkflowEntity subWorkflow, Long subModelId,
                                              FlowNodeProps.Subprocess props, String subTitle, Long initiatorId) {

        var dto = new BizChildDataCreateDTO();
        dto.setChildModelId(subModelId);
        dto.setChildWorkflowId(subWorkflow.getId());
        dto.setTitle(subTitle);
        dto.setInitiatorId(initiatorId);
        dto.setCompId(ctx.instance().getCompId());
        var mapping = props.getInputMapping();
        dto.setInputMapping(mapping == null ? new LinkedHashMap<>() : mapping);
        dto.setSourceModelId(ctx.instance().getModelId());
        dto.setSourceDataId(ctx.instance().getDataId());
        return bizDataService.createChildData(dto);
    
    }

    /**
         * 触发新子流程：系统代建子数据（按输入映射落库）→ 父令牌停靠（sync）→ 子实例启动 → 关联记录绑实例
         *
         * @param ctx         运行上下文
         * @param token       父令牌
         * @param node        子流程节点
         * @param props       节点属性
         * @param subWorkflow 子工作流
         * @param subTitle    子流程标题
         * @param initiatorId 子实例发起人
         * @param sync        是否同步（停靠等待）
         * @return 新建子实例ID
         */
    Long createChildForNode(FlowCtx ctx, SysFlowTokenEntity token, FlowNode node,
                                    FlowNodeProps.Subprocess props, SysBizWorkflowEntity subWorkflow,
                                    String subTitle, Long initiatorId, boolean sync) {

        var subModelId = bizDataService.mainModelIdOf(subWorkflow.getBusinessId());
        AssertUtils.notNull(subModelId, "子流程节点[" + node.getName() + "]对应业务缺少主表模型，无法创建子数据");
        var created = createChildData(ctx, subWorkflow, subModelId, props, subTitle, initiatorId);
        if (sync) {
            dockSubprocessToken(token);
        }
        var subInstanceId = startService.startFlowInternal(subWorkflow.getId(), subWorkflow.getBusinessId(),
                subModelId, created.getId(), subTitle, ctx.instance().getId(), node.getId(), initiatorId, null, null,
                FlowStartMode.DIRECT).instanceId();
        bizDataService.bindFlowRelInstance(created.getFlowRelId(), subInstanceId);
        return subInstanceId;
    
    }

    /**
         * 组装并提交子数据输入重同步（父→子：按输入映射覆盖，子表行以父行数为准对齐）
         *
         * @param ctx   运行上下文
         * @param child 复用子实例（目标）
         * @param props 子流程节点属性（取输入映射）
         */
    void resyncChildData(FlowCtx ctx, SysFlowInstanceEntity child, FlowNodeProps.Subprocess props) {

        var dto = new BizChildDataSyncDTO();
        dto.setTargetModelId(child.getModelId());
        dto.setTargetDataId(child.getDataId());
        dto.setSourceModelId(ctx.instance().getModelId());
        dto.setSourceDataId(ctx.instance().getDataId());
        dto.setMapping(props.getInputMapping());
        dto.setOperatorId(ctx.instance().getInitiatorId());
        bizDataService.resyncChildData(dto);
    
    }

    /**
         * 复用既有子实例：重同步输入映射（含子表行对齐）→ 父令牌停靠（sync）→ REJECTED 时系统代重提交
         *
         * @param ctx   运行上下文
         * @param token 父令牌
         * @param props 节点属性
         * @param child 复用子实例
         * @param sync  是否同步（停靠等待）
         * @return 复用子实例ID
         */
    Long reuseChildForNode(FlowCtx ctx, SysFlowTokenEntity token, FlowNodeProps.Subprocess props,
                                   SysFlowInstanceEntity child, boolean sync) {

        resyncChildData(ctx, child, props);
        if (sync) {
            dockSubprocessToken(token);
        }
        if (FlowConst.STATE_REJECTED.equals(child.getState())) {
            resumeChildInstance(child);
        }
        return child.getId();
    
    }

    /**
         * 关闭子实例重提交态：取消全部待办 + 关闭开始节点运行记录（系统代重提交前置）
         *
         * @param childId     子实例ID
         * @param startNodeId 开始节点ID
         */
    void closeChildResubmitState(Long childId, String startNodeId) {

        contextService.cancelTasks(db.queryable(SysFlowTaskEntity.class)
                .where(t -> t.instanceId().eq(childId))
                .where(t -> t.state().eq(FlowConst.TASK_PENDING))
                .select(t -> t.id())
                .toList());
        db.updatable(SysFlowNodeInstanceEntity.class)
                .setColumns(ni -> {
                    ni.state().set(FlowConst.NODE_COMPLETED);
                    ni.endTime().set(LocalDateTime.now());
                })
                .where(ni -> ni.instanceId().eq(childId))
                .where(ni -> ni.nodeId().eq(startNodeId))
                .where(ni -> ni.state().eq(FlowConst.NODE_RUNNING))
                .executeRows();
    
    }

    /**
         * 系统代重新提交被退回的子实例：关闭重提交态后从开始节点推进（取消子发起人的重提交待办）
         *
         * @param child 子实例（REJECTED 态）
         */
    void resumeChildInstance(SysFlowInstanceEntity child) {

        FlowDefinition def = JsonUtils.deserialize(contextService.instanceVersionJson(child), FlowDefinition.class);
        AssertUtils.notNull(def, "子流程定义解析失败");
        var ctx = new FlowCtx(child, def, null);
        var startNode = def.getStartNode();
        AssertUtils.notNull(startNode, "流程定义缺少开始节点");
        var token = db.queryable(SysFlowTokenEntity.class)
                .where(t -> t.instanceId().eq(child.getId()))
                .where(t -> t.nodeId().eq(startNode.getId()))
                .where(t -> t.state().ne(FlowConst.TOKEN_CONSUMED))
                .firstOrNull();
        AssertUtils.notNull(token, "子流程开始节点令牌不存在");
        closeChildResubmitState(child.getId(), startNode.getId());
        notifyService.updateInstanceState(ctx, FlowConst.STATE_RUNNING);
        contextService.addRecord(child.getId(), startNode.getId(), startNode.getName(), child.getInitiatorId(),
                FlowConst.ACTION_SUBMIT, "子流程输入重同步，系统自动重新提交", null);
        contextService.publishInstanceEvent(BusinessType.UPDATE, FlowConst.ACTION_SUBMIT, ctx, child.getInitiatorId());
        moveAlongFirstEdge(ctx, token, startNode, child.getInitiatorId());
    
    }

    /**
         * 父令牌退出子流程停靠态（恢复运行态），按停靠态条件更新，同步内存状态
         *
         * @param token 父令牌
         * @return true=本次确实由停靠态恢复；false=令牌已不在停靠态（已被并发终结或推进）
         */
    boolean undockSubprocessToken(SysFlowTokenEntity token) {

        var rows = db.updatable(SysFlowTokenEntity.class)
                .setColumns(t -> t.state().set(FlowConst.TOKEN_RUNNING))
                .whereById(token.getId())
                .where(t -> t.state().eq(FlowConst.TOKEN_SUBPROCESS))
                .executeRows();
        if (rows == 0) {
            return false;
        }
        token.setState(FlowConst.TOKEN_RUNNING);
        return true;
    
    }

    /**
         * 关闭子流程节点运行记录（置 REJECTED，仅运行中的记录可关闭，不覆盖已终态记录）
         *
         * @param nodeInstance 子流程节点执行记录
         */
    void rejectSubprocessNode(SysFlowNodeInstanceEntity nodeInstance) {

        db.updatable(SysFlowNodeInstanceEntity.class)
                .setColumns(ni -> {
                    ni.state().set(FlowConst.NODE_REJECTED);
                    ni.endTime().set(LocalDateTime.now());
                })
                .whereById(nodeInstance.getId())
                .where(ni -> ni.state().eq(FlowConst.NODE_RUNNING))
                .executeRows();
    
    }

    /**
         * 令牌回退至上游最近人工节点（找不到回落发起人）：子流程失败/子实例退回联动共用
         *
         * @param ctx          运行上下文
         * @param token        令牌
         * @param node         当前节点（回退来源）
         * @param fromRecordId 当前节点记录ID（定位其之前的历史记录）
         * @param actor        操作人（可为null）
         */
    void rollbackToPrevManual(FlowCtx ctx, SysFlowTokenEntity token, FlowNode node,
                                      Long fromRecordId, Long actor) {

        var startNode = ctx.def().getStartNode();
        AssertUtils.notNull(startNode, "流程定义缺少开始节点");
        var prevNodeId = manualTaskService.findPrevManualNodeId(ctx, fromRecordId, node.getId());
        manualTaskService.enterRejectTarget(ctx, token, prevNodeId != null ? prevNodeId : startNode.getId(), node.getName(), actor);
    
    }

    /**
         * 子流程触发失败统一回退：关闭子流程节点记录 → 恢复令牌运行态 → 回退至上游人工节点并留失败记录；
         * 回退链路自身异常向上抛出（整笔推进回滚），避免父令牌停在停靠态却无对应子实例而永久卡死
         *
         * @param ctx          运行上下文
         * @param token        父令牌
         * @param node         子流程节点
         * @param nodeInstance 子流程节点执行记录
         * @param prevActor    上一动作人（可为null，回落父发起人）
         * @param cause        触发失败原因
         */
    void rollbackFromSubprocess(FlowCtx ctx, SysFlowTokenEntity token, FlowNode node,
                                        SysFlowNodeInstanceEntity nodeInstance, Long prevActor, Exception cause) {

        log.error("子流程节点[{}]触发失败，回退上游：{}", node.getName(), cause.getMessage(), cause);
        try {
            rejectSubprocessNode(nodeInstance);
            undockSubprocessToken(token);
            var actor = prevActor != null ? prevActor : ctx.instance().getInitiatorId();
            contextService.addRecord(ctx.instance().getId(), node.getId(), node.getName(), actor,
                    FlowConst.ACTION_SUBPROCESS_FAIL, FlowStaticSupport.failureComment(cause), null);
            rollbackToPrevManual(ctx, token, node, nodeInstance.getId(), actor);
        } catch (Exception e) {
            //回退失败必须抛出：事务回滚后父令牌仍处在触发前状态，用户可重试；吞掉异常会留下永久停靠的父令牌
            log.error("子流程触发失败回退链路异常，回滚本次推进：{}", e.getMessage(), e);
            throw e instanceof RuntimeException re ? re : new RuntimeException(e);
        }
        notifyService.refreshCurrentNodes(ctx);
    
    }

    /**
         * 查找父实例等待指定子实例的停靠令牌：优先按令牌 subInstanceId 精确匹配（并行分支同节点多令牌场景），
         * 回落 (父实例, 父节点, SUBPROCESS) 查询
         *
         * @param child 子实例
         * @return 停靠令牌；无则返回null
         */
    SysFlowTokenEntity findChildWaitToken(SysFlowInstanceEntity child) {

        var bySub = db.queryable(SysFlowTokenEntity.class)
                .where(t -> t.subInstanceId().eq(child.getId()))
                .where(t -> t.state().eq(FlowConst.TOKEN_SUBPROCESS))
                .firstOrNull();
        if (bySub != null) {
            return bySub;
        }
        return db.queryable(SysFlowTokenEntity.class)
                .where(t -> t.instanceId().eq(child.getParentInstanceId()))
                .where(t -> t.nodeId().eq(child.getParentNodeId()))
                .where(t -> t.state().eq(FlowConst.TOKEN_SUBPROCESS))
                .firstOrNull();
    
    }

    /**
         * 关闭父侧子流程节点运行记录（按令牌定位，置 REJECTED）
         *
         * @param parentTokenId 父令牌ID
         * @param nodeId        子流程节点ID
         * @return 被关闭的节点记录ID；无运行记录返回null
         */
    Long closeWaitSubprocessNode(Long parentTokenId, String nodeId) {

        var nodeInstance = db.queryable(SysFlowNodeInstanceEntity.class)
                .where(ni -> ni.tokenId().eq(parentTokenId))
                .where(ni -> ni.nodeId().eq(nodeId))
                .where(ni -> ni.state().eq(FlowConst.NODE_RUNNING))
                .orderBy(ni -> ni.id().desc())
                .firstOrNull();
        if (nodeInstance == null) {
            return null;
        }
        rejectSubprocessNode(nodeInstance);
        return nodeInstance.getId();
    
    }

    /**
         * 加载可联动的父实例上下文（子实例整体退回联动用）：父实例运行中且子流程节点非异步
         *
         * @param child 子实例
         * @return 联动上下文；不可联动返回null
         */
    SyncParentCtx loadSyncParent(SysFlowInstanceEntity child) {

        if (child.getParentInstanceId() == null || child.getParentNodeId() == null) {
            return null;
        }
        //子实例退回可能由系统线程触发，父实例可能属其它租户（租户/公司隔离的子流程），须跳过租户过滤
        var parent = db.queryable(SysFlowInstanceEntity.class)
                .configure(c -> c.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                .whereById(child.getParentInstanceId()).firstOrNull();
        if (parent == null || !FlowConst.STATE_RUNNING.equals(parent.getState())) {
            return null;//父实例非运行中（终态/已退回），不联动
        }
        FlowDefinition parentDef = JsonUtils.deserialize(contextService.instanceVersionJson(parent), FlowDefinition.class);
        if (parentDef == null || FlowStaticSupport.syncSubprocessPropsOf(parentDef, child.getParentNodeId()) == null) {
            return null;//定义缺失或异步子流程（与父互不感知）
        }
        return new SyncParentCtx(parent, parentDef, parentDef.getNode(child.getParentNodeId()));
    
    }

    /**
         * 子→父联动统一入口：持父实例门面锁（与 FlowEngineService 的 @Lock 同 key 同锁服务）后再改动父令牌，
         * 避免子实例锁内直接推进父令牌与父实例用户操作互不互斥
         *
         * @param parentInstanceId 父实例ID
         * @param action           联动动作
         */
    private void inParentLock(Long parentInstanceId, LockedVoidListener action) {

        lockService.tryLock(LockKey.FLOW_OPERATE + parentInstanceId, "流程操作", LockType.NORMAL,
                PARENT_LOCK_WAIT_SECONDS, TimeUnit.SECONDS, action);
    
    }

    /**
         * 子实例整体退回联动：关闭父侧子流程节点记录、恢复令牌，回退到上游最近人工节点
         * （找不到回落发起人），带子驳回意见；父实例非运行中或异步子流程不联动
         *
         * @param childCtx   子实例上下文（已置 REJECTED）
         * @param comment    子退回意见（可为null）
         * @param operatorId 操作人（子实例发起人）
         */
    void handleChildRejected(FlowCtx childCtx, String comment, Long operatorId) {

        var parentInstanceId = childCtx.instance().getParentInstanceId();
        if (parentInstanceId == null) {
            return;
        }
        inParentLock(parentInstanceId, () -> doHandleChildRejected(childCtx, comment, operatorId));
    
    }

    /**
         * 子实例整体退回联动的锁内实现（父实例锁已持有）
         *
         * @param childCtx   子实例上下文（已置 REJECTED）
         * @param comment    子退回意见（可为null）
         * @param operatorId 操作人（子实例发起人）
         */
    private void doHandleChildRejected(FlowCtx childCtx, String comment, Long operatorId) {

        var child = childCtx.instance();
        var syncParent = loadSyncParent(child);
        if (syncParent == null) {
            return;
        }
        var parentToken = findChildWaitToken(child);
        if (parentToken == null) {
            log.warn("子流程[{}]退回但父流程令牌未处于等待，跳过联动", child.getId());
            return;
        }
        var pctx = new FlowCtx(syncParent.instance(), syncParent.def(), null);
        //令牌已不在停靠态（父实例已被并发终结/已推进）时放弃联动，避免把终态令牌改回运行态
        if (!undockSubprocessToken(parentToken)) {
            log.warn("[flow]子流程[{}]退回联动放弃：父实例[{}]令牌[{}]已不在子流程停靠态",
                    child.getId(), syncParent.instance().getId(), parentToken.getId());
            return;
        }
        var recordId = closeWaitSubprocessNode(parentToken.getId(), syncParent.subNode().getId());
        var text = "子流程[" + child.getTitle() + "]被驳回："
                + (StringUtils.isEmpty(comment) ? "无意见" : comment);
        contextService.addRecord(child.getParentInstanceId(), syncParent.subNode().getId(), syncParent.subNode().getName(),
                operatorId, FlowConst.ACTION_SUBPROCESS_REJECT, text, null);
        if (recordId != null) {
            rollbackToPrevManual(pctx, parentToken, syncParent.subNode(), recordId, operatorId);
        } else {
            //父侧节点记录缺失时无法按令牌精确定位上游：直接回落发起人，禁止按全实例历史回溯（并行分支会误定位到其它分支）
            var startNode = syncParent.def().getStartNode();
            AssertUtils.notNull(startNode, "流程定义缺少开始节点");
            manualTaskService.enterRejectTarget(pctx, parentToken, startNode.getId(), syncParent.subNode().getName(), operatorId);
        }
        notifyService.refreshCurrentNodes(pctx);
    
    }

    /**
         * 子流程输出回写父数据（完成时点）：按输出映射把子数据值写回父数据映射列；
         * 失败仅告警不阻断流程推进（版本冲突重试由数据服务承担）
         *
         * @param child 子实例
         * @param pctx  父实例上下文
         * @param props 子流程节点属性（取输出映射）
         */
    void writeBackChildOutput(SysFlowInstanceEntity child, FlowCtx pctx, FlowNodeProps.Subprocess props) {

        var mapping = props.getOutputMapping();
        if (mapping == null || mapping.isEmpty()) {
            return;//未配置输出映射，无回写
        }
        //父实例在上游读取后可能已被并发终结（如手动作废），回写前复核一次，避免向已审结数据写入子流程输出
        var parentNow = db.queryable(SysFlowInstanceEntity.class)
                .configure(c -> c.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                .whereById(pctx.instance().getId()).firstOrNull();
        if (parentNow == null || !FlowConst.STATE_RUNNING.equals(parentNow.getState())) {
            log.info("子流程[{}]输出回写跳过：父实例[{}]已非运行中", child.getId(), pctx.instance().getId());
            return;
        }
        try {
            var dto = new BizChildDataSyncDTO();
            dto.setTargetModelId(pctx.instance().getModelId());
            dto.setTargetDataId(pctx.instance().getDataId());
            dto.setSourceModelId(child.getModelId());
            dto.setSourceDataId(child.getDataId());
            dto.setMapping(mapping);
            dto.setOperatorId(child.getInitiatorId());
            bizDataService.writeBackData(dto);
        } catch (Exception e) {
            log.warn("子流程[{}]输出回写父流程失败：{}", child.getId(), e.getMessage(), e);
            alertDataSyncFailure(child, pctx, "输出回写父数据失败", e);
        }
    
    }

    /**
     * 数据联动失败时向父实例所属租户的管理员发紧急站内通知，避免异常被静默吞掉后无人感知
     *
     * @param child   子实例
     * @param pctx    父实例上下文
     * @param action  失败动作描述
     * @param e       失败原因（可为null）
     */
    private void alertDataSyncFailure(SysFlowInstanceEntity child, FlowCtx pctx, String action, Throwable e) {
        try {
            var compId = pctx.instance().getCompId();
            if (compId == null) {
                return;
            }
            var adminIds = db.queryable(SysUserEntity.class)
                    .where(u -> u.compId().eq(compId))
                    .where(u -> u.compAdmin().eq(true))
                    .select(u -> u.id()).toList();
            if (adminIds.isEmpty()) {
                log.warn("子流程[{}]{}，未找到租户[{}]管理员，跳过站内告警", child.getId(), action, compId);
                return;
            }
            var dto = new SysNoticeDTO();
            dto.setType(NoticeType.MESSAGE);
            dto.setTitle("子流程数据联动异常");
            dto.setContent("子流程[" + child.getTitle() + "]" + action + "，父实例[" + pctx.instance().getTitle()
                    + "]的数据可能不完整，请核实。原因：" + (e == null ? "未知" : e.getMessage()));
            dto.setScopeType(NoticeScopeType.USER);
            dto.setUserIds(adminIds);
            dto.setUrgent(true);
            dto.setUrgentExp(LocalDateTime.now().plusMinutes(30));
            noticeService.sendNotice(dto);
        } catch (Throwable ex) {
            log.error("子流程[{}]{}告警发送失败", child.getId(), action, ex);
        }
    }

    /**
         * 完成父侧子流程等待：关闭子流程节点记录（COMPLETED）、恢复令牌运行态并沿出边推进
         *
         * @param pctx        父实例上下文
         * @param parentToken 父令牌
         * @param subNode     父侧子流程节点
         */
    void completeSubprocessWait(FlowCtx pctx, SysFlowTokenEntity parentToken, FlowNode subNode) {

        //先按停靠态条件恢复令牌：父实例可能已被并发终结（令牌已 CONSUMED），影响行数为0即放弃推进，不覆盖终态
        if (!undockSubprocessToken(parentToken)) {
            log.warn("[flow]子流程完成回调放弃推进：父实例[{}]令牌[{}]已不在子流程停靠态（可能已被并发终结）",
                    pctx.instance().getId(), parentToken.getId());
            return;
        }
        db.updatable(SysFlowNodeInstanceEntity.class)
                .setColumns(ni -> {
                    ni.state().set(FlowConst.NODE_COMPLETED);
                    ni.endTime().set(LocalDateTime.now());
                })
                .where(ni -> ni.tokenId().eq(parentToken.getId()))
                .where(ni -> ni.state().eq(FlowConst.NODE_RUNNING))
                .executeRows();
        moveAlongFirstEdge(pctx, parentToken, subNode, null);
    
    }

    /**
         * 级联作废未终结的同步子实例（父实例终结时，递归处理孙级）；async 子实例不感知
         *
         * @param ctx 运行上下文（父实例，已置终态）
         */
    void cascadeVoidChildren(FlowCtx ctx) {

        //父实例终结可能发生在系统/异步线程（无会话租户），子实例按父实例ID直取，须跳过租户过滤
        var children = db.queryable(SysFlowInstanceEntity.class)
                .configure(c -> c.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                .where(i -> i.parentInstanceId().eq(ctx.instance().getId()))
                .where(i -> i.state().in(FlowConst.INSTANCE_ALIVE_STATES))
                .toList();
        for (var child : children) {
            voidSyncedChild(ctx, child);
        }
    
    }

    /**
         * 级联作废单个同步子实例（父实例终结与强制跳转跳过父侧节点共用）：含子任务取消、消息撤回与孙级递归；
         * async 子实例与父互不感知，定义缺失时无法作废
         *
         * @param parentCtx 父实例运行上下文
         * @param child     子实例（未终结）
         * @return true=已发起作废；false=非同步子实例或定义缺失（未做任何改动）
         */
    boolean voidSyncedChild(FlowCtx parentCtx, SysFlowInstanceEntity child) {

        if (parentCtx.def() == null || FlowStaticSupport.syncSubprocessPropsOf(parentCtx.def(), child.getParentNodeId()) == null) {
            return false;//异步子实例（或配置缺失）与父互不感知，不动
        }
        FlowDefinition childDef;
        try {
            childDef = JsonUtils.deserialize(contextService.instanceVersionJson(child), FlowDefinition.class);
        } catch (Exception e) {
            //定义读取失败无法驱动子实例状态机：保持原状并告警，交由人工处理，不阻断父侧动作
            log.warn("[flow]子流程实例[{}]定义缺失，跳过级联作废：{}", child.getId(), e.getMessage(), e);
            return false;
        }
        if (childDef == null) {
            log.warn("[flow]子流程实例[{}]定义解析为空，跳过级联作废", child.getId());
            return false;
        }
        notifyService.finishInstance(new FlowCtx(child, childDef, null), FlowConst.STATE_VOIDED);
        return true;
    
    }

    /**
         * 强制跳转跳过父侧子流程节点时，按其停靠令牌的 subInstanceId 级联作废对应的同步子实例：
         * 否则子实例仍在办理并会在结束时把数据回写到已被跳过的节点上
         *
         * @param parentCtx       父实例运行上下文
         * @param childInstanceId 停靠令牌记录的子实例ID
         */
    void voidSkippedChild(FlowCtx parentCtx, Long childInstanceId) {

        var child = db.queryable(SysFlowInstanceEntity.class)
                .configure(c -> c.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                .whereById(childInstanceId).firstOrNull();
        if (child == null) {
            log.warn("[flow]强制跳转级联作废：未找到子实例[{}]，跳过（请人工核实）", childInstanceId);
            return;
        }
        if (!FlowConst.INSTANCE_ALIVE_STATES.contains(child.getState())) {
            log.info("[flow]强制跳转级联作废：子实例[{}]已终结({})，无需作废", childInstanceId, child.getState());
            return;
        }
        if (!voidSyncedChild(parentCtx, child)) {
            log.warn("[flow]强制跳转级联作废：子实例[{}]非同步子流程或定义缺失，未作废（请人工核实）", childInstanceId);
        }
    
    }

    /**
         * 子流程实例结束回调（finishInstance 在实例存在父实例时调用）：通过则按输出映射回写父数据；
         * sync 恢复父令牌继续推进（非通过终止父流程），async 父早已推进仅回写输出
         *
         * @param childCtx   子实例上下文（已结束）
         * @param childState 子实例终态（见 FlowConst.STATE_*）
         */
    void handleChildFinished(FlowCtx childCtx, String childState) {

        var parentInstanceId = childCtx.instance().getParentInstanceId();
        if (parentInstanceId == null) {
            return;
        }
        //子实例锁内不得直接推进父令牌：升级到父实例门面锁后再联动
        inParentLock(parentInstanceId, () -> doHandleChildFinished(childCtx, childState));
    
    }

    /**
         * 子流程实例结束回调的锁内实现（父实例锁已持有；父实例已终态或定义缺失时跳过联动）
         *
         * @param childCtx   子实例上下文（已结束）
         * @param childState 子实例终态（见 FlowConst.STATE_*）
         */
    private void doHandleChildFinished(FlowCtx childCtx, String childState) {

        var child = childCtx.instance();
        //子实例结束回调可能发生在异步/系统线程且父实例可属其它租户（租户/公司隔离的子流程），须跳过租户过滤
        var parentInstance = db.queryable(SysFlowInstanceEntity.class)
                .configure(c -> c.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                .whereById(child.getParentInstanceId()).firstOrNull();
        if (parentInstance == null || !FlowConst.STATE_RUNNING.equals(parentInstance.getState())) {
            return;
        }
        FlowDefinition parentDef;
        try {
            parentDef = JsonUtils.deserialize(contextService.instanceVersionJson(parentInstance), FlowDefinition.class);
        } catch (Exception e) {
            //父实例定义缺失时无法解析子流程节点配置，跳过联动（子实例自身已正常终结）
            log.warn("子流程[{}]结束但父实例[{}]定义缺失，跳过父流程联动", child.getId(), parentInstance.getId(), e);
            return;
        }
        if (parentDef == null) {
            return;
        }
        var pctx = new FlowCtx(parentInstance, parentDef, null);
        var subNode = parentDef.getNode(child.getParentNodeId());
        if (subNode == null) {
            return;
        }
        var props = FlowNodeProps.convert(subNode.getProperties(), FlowNodeProps.Subprocess.class);
        var sync = props != null && !FlowConst.SUBPROCESS_MODE_ASYNC.equals(props.getMode());
        //父侧节点已被强制跳转跳过、或等待令牌已放弃（被杀/被消耗）时，子实例不得再影响父数据与父流程：
        //跳过输出回写、跳过父流程终止，并把刚结束的子实例置为作废
        if (sync && isParentWaitAbandoned(child)) {
            voidAbandonedChild(child, childState);
            return;
        }
        if (!FlowConst.STATE_APPROVED.equals(childState)) {
            if (sync) {
                notifyService.failInstance(pctx, subNode, "子流程[" + child.getTitle() + "]非正常结束(" + childState + ")，父流程终止");
            }
            return;//async 子实例异常结束与父互不感知
        }
        if (props != null) {
            writeBackChildOutput(child, pctx, props);
        }
        if (!sync) {
            return;//async：父早已推进，无需恢复令牌
        }
        var parentToken = findChildWaitToken(child);
        if (parentToken == null) {
            //父实例已不再等待（如已被作废），跳过恢复；子实例令牌上的subInstanceId无需再写
            log.warn("子流程[{}]结束但父流程令牌未处于子流程等待，跳过恢复", child.getId());
            return;
        }
        completeSubprocessWait(pctx, parentToken, subNode);
    
    }

    /**
         * 判定父侧是否已放弃等待该子实例：强制跳转会消耗全部令牌并把运行中节点记录置 SKIPPED，
         * 两者任一命中即说明父流程已跳过该子流程节点，子流程结果不应再回写父数据或联动父流程
         *
         * @param child 子实例
         * @return true=父侧已放弃等待
         */
    private boolean isParentWaitAbandoned(SysFlowInstanceEntity child) {

        var token = db.queryable(SysFlowTokenEntity.class)
                .where(t -> t.subInstanceId().eq(child.getId()))
                .orderBy(t -> t.id().desc())
                .firstOrNull();
        if (token != null && FlowConst.TOKEN_CONSUMED.equals(token.getState())) {
            return true;
        }
        var latestNode = db.queryable(SysFlowNodeInstanceEntity.class)
                .where(ni -> ni.instanceId().eq(child.getParentInstanceId()))
                .where(ni -> ni.nodeId().eq(child.getParentNodeId()))
                .orderBy(ni -> ni.id().desc())
                .firstOrNull();
        return latestNode != null && FlowConst.NODE_SKIPPED.equals(latestNode.getState());
    
    }

    /**
         * 父侧已放弃等待时处置刚结束的子实例：记录告警；通过态的子实例改置 VOIDED（父数据已按跳过口径不接收其输出）
         *
         * @param child      子实例（已结束）
         * @param childState 子实例终态
         */
    private void voidAbandonedChild(SysFlowInstanceEntity child, String childState) {

        log.warn("[flow]子流程[{}]结束({})但父实例[{}]已跳过其等待节点/等待令牌已放弃，跳过输出回写与父流程联动",
                child.getId(), childState, child.getParentInstanceId());
        if (!FlowConst.STATE_APPROVED.equals(childState)) {
            return;
        }
        var rows = db.updatable(SysFlowInstanceEntity.class)
                .setColumns(i -> i.state().set(FlowConst.STATE_VOIDED))
                .where(i -> i.id().eq(child.getId()))
                .where(i -> i.state().eq(FlowConst.STATE_APPROVED))
                .executeRows();
        if (rows > 0) {
            child.setState(FlowConst.STATE_VOIDED);
            //流程关联记录同口径改为已作废，避免子流程列表仍显示通过
            notifyService.syncFlowRel(new FlowCtx(child, null, null));
        }
    
    }
}

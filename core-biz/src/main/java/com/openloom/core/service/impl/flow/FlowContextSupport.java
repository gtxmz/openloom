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
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import lombok.extern.slf4j.Slf4j;
import static com.openloom.core.service.impl.flow.FlowStaticSupport.*;
import static com.openloom.core.service.impl.flow.FlowTypes.*;

/**
 * {@code FlowEngineService} 拆分协作类：Context 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class FlowContextSupport extends BaseService<SysFlowInstanceEntity, SysFlowInstanceEntityProxy> {

    @Inject
    FlowAssigneeResolver assigneeResolver;
    @Inject
    IBizDataService bizDataService;
    @Inject
    IBizDesignService bizDesignService;
    @Inject
    IEventBusService eventBusService;
    @Inject
    IFieldPermService fieldPermService;
    @Inject
    FlowNodeRegistry flowNodeRegistry;
    @Inject
    INoticeService noticeService;
    @Inject
    FlowOrgRefResolver orgRefResolver;
    @Inject
    FlowScriptAssistant scriptAssistant;
    @Inject
    BizScriptExecutor scriptExecutor;

    /**
         * 取节点注册表：容器装配时使用 Spring/Solon 容器收集的注册表（含业务扩展节点）；
         * 无容器场景（单测/反射构造）首次使用时按内置实现构建兜底注册表
         *
         * @return 节点注册表
         */
    FlowNodeRegistry registry() {

        var current = flowNodeRegistry;
        if (current == null) {
            current = FlowNodeRegistry.builtinOnly();
            flowNodeRegistry = current;
        }
        return current;
    
    }

    /**
         * 取数入口：父类 {@code db} 为 protected，跨包的外部上下文类不能直接访问，经本方法转出
         *
         * @return 实体查询入口
         */
    EasyEntityQuery db() {

        return db;
    
    }

    void publishInstanceEvent(BusinessType type, String action, FlowCtx ctx, Long operatorId) {

        var instance = ctx.instance();
        publishFlowEvent(new FlowInstanceEvent(type, action, instance.getId(), instance.getTitle(),
                instance.getModelId(), instance.getDataId(), instance.getState(), operatorId, AuthSupport.getCompId()));
    
    }

    /**
         * 发布任务级流程事件（字段在调用点取值冻结，事务提交后异步发布，供订阅方监听流程变动）
         *
         * @param type       业务类型（ADD=任务到达 / UPDATE=任务变动）
         * @param action     动作（见 FlowConst.ACTION_*）
         * @param ctx        运行上下文
         * @param taskId     任务ID（节点级动作为null，如节点抄送）
         * @param nodeName   节点名称
         * @param assigneeId 任务办理人ID（多办理人动作为null）
         * @param operatorId 操作人ID（系统动作为null）
         */
    void publishTaskEvent(BusinessType type, String action, FlowCtx ctx, Long taskId,
                                  String nodeName, Long assigneeId, Long operatorId) {

        publishFlowEvent(new FlowTaskEvent(type, action, ctx.instance().getId(), taskId, nodeName,
                assigneeId, operatorId, AuthSupport.getCompId()));
    
    }

    /**
         * 发布流程事件：事务中则注册提交后监听（TranUtils.listen 原线程回调），不在事务中立即发布；
         * 事件对象在调用点构造冻结——提交前实体字段仍可能被后续推进改写，故只延迟发布动作不延迟取值
         *
         * @param event 事件对象（FlowInstanceEvent / FlowTaskEvent）
         */
    void publishFlowEvent(Object event) {

        if (TranUtils.inTrans()) {
            TranUtils.listen(new TranListener() {
                @Override
                public void afterCommit() {
                    eventBusService.publishAsync(event);
                }
            });
        } else {
            eventBusService.publishAsync(event);
        }
    
    }

    /**
         * 宽松解析实例引用的版本定义（强制结束专用）：版本号缺失、版本行不存在或解析失败一律返回null，
         * 由调用方按降级模式终结实例，避免历史脏数据阻断管理员干预
         *
         * @param instance 流程实例
         * @return 流程定义；无法解析时返回null
         */
    FlowDefinition resolveDefinitionQuietly(SysFlowInstanceEntity instance) {

        if (instance.getWorkflowId() == null || instance.getWorkflowVersion() == null) {
            log.warn("流程实例[{}]缺少工作流或版本号，强制结束降级执行", instance.getId());
            return null;
        }
        try {
            var definitionJson = versionDefinitionJson(instance.getWorkflowId(), instance.getWorkflowVersion());
            if (StringUtils.isEmpty(definitionJson)) {
                log.warn("流程实例[{}]版本定义不存在，强制结束降级执行. workflowId={}, version={}",
                        instance.getId(), instance.getWorkflowId(), instance.getWorkflowVersion());
                return null;
            }
            FlowDefinition def = JsonUtils.deserialize(definitionJson, FlowDefinition.class);
            if (def == null) {
                log.warn("流程实例[{}]版本定义解析为空，强制结束降级执行. workflowId={}, version={}",
                        instance.getId(), instance.getWorkflowId(), instance.getWorkflowVersion());
            }
            return def;
        } catch (Exception e) {
            log.warn("流程实例[{}]版本定义解析失败，强制结束降级执行. workflowId={}, version={}",
                    instance.getId(), instance.getWorkflowId(), instance.getWorkflowVersion(), e);
            return null;
        }
    
    }

    FlowCtx loadFlowCtx(Long instanceId) {

        return loadFlowCtx(instanceId, null);
    
    }

    /**
         * 加载实例运行上下文（带本次提交的预指定处理人）
         *
         * @param instanceId      实例ID
         * @param presetAssignees 下一人工节点预指定处理人（nodeId→用户ID列表，可为null）
         * @return 运行上下文
         */
    FlowCtx loadFlowCtx(Long instanceId, Map<String, List<Long>> presetAssignees) {

        var instance = db.queryable(SysFlowInstanceEntity.class).whereById(instanceId).firstOrNull();
        AssertUtils.notNull(instance, "流程实例不存在");
        FlowDefinition def = JsonUtils.deserialize(effectiveDefinitionJson(instance), FlowDefinition.class);
        AssertUtils.notNull(def, "流程定义解析失败");
        return new FlowCtx(instance, def, presetAssignees);
    
    }

    /**
         * 获取实例引用的版本定义原文（实时读取）：实例只保留 workflowVersion 引用，
         * 定义内容以版本行为唯一真源（版本行结构从创建起恒不变，修改发布只允许配置级变更）
         *
         * @param instance 流程实例
         * @return 定义原文JSON（不为空，版本引用或版本行缺失时报错）
         */
    String effectiveDefinitionJson(SysFlowInstanceEntity instance) {

        return instanceVersionJson(instance);
    
    }

    /**
         * 查询指定版本行的流程定义原文（委托设计服务缓存读，版本行写入时随 BIZ_WORKFLOW_TAG 失效）
         *
         * @param workflowId 工作流ID
         * @param version    版本号
         * @return 定义原文JSON，版本行不存在返回null
         */
    String versionDefinitionJson(Long workflowId, Integer version) {

        return bizDesignService.getVersionDefinition(workflowId, version);
    
    }

    /**
         * 获取实例引用版本的定义原文（实例无定义快照，读取全实时）
         *
         * @param instance 流程实例（必须已记录 workflowVersion）
         * @return 定义原文JSON（不为空）
         */
    String instanceVersionJson(SysFlowInstanceEntity instance) {

        AssertUtils.notNull(instance.getWorkflowVersion(),
                "流程实例未记录流程版本号，无法读取定义. instanceId=" + instance.getId());
        var definitionJson = versionDefinitionJson(instance.getWorkflowId(), instance.getWorkflowVersion());
        AssertUtils.isTrue(StringUtils.isNotEmpty(definitionJson),
                "流程版本定义不存在，无法读取定义. instanceId=" + instance.getId()
                        + ", workflowId=" + instance.getWorkflowId() + ", version=" + instance.getWorkflowVersion());
        return definitionJson;
    
    }

    /**
         * 加载基于任务的操作上下文（校验任务待办、实例进行中；归属校验可选）
         *
         * @param taskId           任务ID（必存在）
         * @param expectInstanceId 期望所属实例ID（非空时校验一致，@Lock实例级锁需要前端传入）
         * @param checkOwner       是否校验当前登录人为办理人（系统自动操作传false）
         * @return 操作上下文
         */
    OpCtx loadOpCtx(Long taskId, Long expectInstanceId, boolean checkOwner) {

        return loadOpCtx(taskId, expectInstanceId, checkOwner, null, false);
    
    }

    /**
         * 加载基于任务的操作上下文（带本次提交的预指定处理人，供「由上一节点指定人员」节点消费）
         *
         * @param taskId           任务ID（必存在）
         * @param expectInstanceId 期望所属实例ID（非空时校验一致，@Lock实例级锁需要前端传入）
         * @param checkOwner       是否校验当前登录人为办理人（系统自动操作传false）
         * @param presetAssignees  下一人工节点预指定处理人（nodeId→用户ID列表，可为null）
         * @return 操作上下文
         */
    OpCtx loadOpCtx(Long taskId, Long expectInstanceId, boolean checkOwner,
                            Map<String, List<Long>> presetAssignees) {

        return loadOpCtx(taskId, expectInstanceId, checkOwner, presetAssignees, false);
    
    }

    /**
         * 加载基于任务的操作上下文（完整版）
         *
         * @param taskId           任务ID（必存在）
         * @param expectInstanceId 期望所属实例ID（非空时校验一致，@Lock实例级锁需要前端传入）
         * @param checkOwner       是否校验当前登录人为办理人（系统自动操作传false）
         * @param presetAssignees  下一人工节点预指定处理人（nodeId→用户ID列表，可为null）
         * @param acceptDraft      是否放行发起草稿实例（仅保存/提交两个动作传true，其余动作仍严格拒绝 DRAFT）
         * @return 操作上下文
         */
    OpCtx loadOpCtx(Long taskId, Long expectInstanceId, boolean checkOwner,
                            Map<String, List<Long>> presetAssignees, boolean acceptDraft) {

        var task = db.queryable(SysFlowTaskEntity.class).whereById(taskId).firstOrNull();
        AssertUtils.notNull(task, "任务不存在");
        //受限待办会话只允许操作其绑定的任务
        AuthSupport.checkTodoTaskBound(taskId);
        if (expectInstanceId != null) {
            AssertUtils.isTrue(expectInstanceId.equals(task.getInstanceId()), "任务不属于指定流程实例");
        }
        AssertUtils.isTrue(FlowConst.TASK_PENDING.equals(task.getState()), "任务已处理，请刷新后重试");
        if (checkOwner) {
            AssertUtils.isTrue(AuthSupport.getLoginIdNotNull().equals(task.getAssigneeId()), "您不是该任务的办理人");
        }
        var ctx = loadFlowCtx(task.getInstanceId(), presetAssignees);
        var instanceState = ctx.instance().getState();
        AssertUtils.isTrue(FlowConst.STATE_RUNNING.equals(instanceState)
                        || FlowConst.STATE_REJECTED.equals(instanceState)
                        || (acceptDraft && FlowConst.STATE_DRAFT.equals(instanceState)),
                "流程实例未在进行中");
        var node = ctx.def().getNode(task.getNodeId());
        AssertUtils.notNull(node, "任务对应节点不存在于流程定义");
        var nodeInstance = db.queryable(SysFlowNodeInstanceEntity.class).whereById(task.getNodeInstanceId()).firstOrNull();
        AssertUtils.notNull(nodeInstance, "节点执行记录不存在");
        var manualProps = registry().get(node.getType()).manualProps(node);
        return new OpCtx(ctx, task, nodeInstance, node, manualProps);
    
    }

    /**
         * 办结任务（置已办 + 动作 + 意见 + 办结时间，同步内存对象）
         *
         * @param task    任务实体（必为待办）
         * @param action  办理动作（见 FlowConst.ACTION_*）
         * @param comment 处理意见（可为null）
         */
    void finishTask(SysFlowTaskEntity task, String action, String comment) {

        var now = LocalDateTime.now();
        //CAS守卫：仅置待办任务为已办，前置断言与更新之间的并发窗口内第二次更新影响0行即失败
        var rows = db.updatable(SysFlowTaskEntity.class)
                .setColumns(t -> {
                    t.state().set(FlowConst.TASK_DONE);
                    t.action().set(action);
                    t.comment().set(comment);
                    t.finishTime().set(now);
                })
                .whereById(task.getId())
                .where(t -> t.state().eq(FlowConst.TASK_PENDING))
                .executeRows();
        AssertUtils.isTrue(rows > 0, "任务已处理，请刷新后重试");
        task.setState(FlowConst.TASK_DONE);
        task.setAction(action);
    
    }

    /**
         * 批量取消待办任务（节点完成后的剩余待办，分批500），并同步撤回这些任务的待办消息
         *
         * @param taskIds 任务ID列表（可为空）
         */
    void cancelTasks(List<Long> taskIds) {

        cancelTasks(taskIds, null);
    
    }

    /**
         * 批量取消待办任务（节点完成后的剩余待办，分批500），同步撤回待办消息并逐任务发布取消事件
         *
         * @param taskIds    任务ID列表（可为空）
         * @param operatorId 操作人ID（系统动作为null）
         */
    void cancelTasks(List<Long> taskIds, Long operatorId) {

        if (ListUtils.isEmpty(taskIds)) {
            return;
        }
        var now = LocalDateTime.now();
        var cancelled = new ArrayList<SysFlowTaskEntity>();
        for (var ids : ListUtils.splitList(taskIds, 500)) {
            //先取取消前的待办快照：已办/已取消的任务不再重复发事件
            cancelled.addAll(db.queryable(SysFlowTaskEntity.class)
                    .where(t -> t.id().in(ids))
                    .where(t -> t.state().eq(FlowConst.TASK_PENDING))
                    .toList());
            db.updatable(SysFlowTaskEntity.class)
                    .setColumns(t -> {
                        t.state().set(FlowConst.TASK_CANCELLED);
                        t.finishTime().set(now);
                    })
                    .where(t -> t.id().in(ids))
                    .where(t -> t.state().eq(FlowConst.TASK_PENDING))
                    .executeRows();
        }
        //任务已取消，关联的站内待办/提醒消息同步撤回（或签他人已审批、退回、终止等场景）
        noticeService.revokeFlowMessagesByTasks(taskIds);
        if (cancelled.isEmpty()) {
            return;
        }
        //任务实体不带租户，按实例批量取 compId 供事件上下文使用
        var instanceIds = cancelled.stream().map(SysFlowTaskEntity::getInstanceId).distinct().toList();
        var compIdMap = new HashMap<Long, Long>();
        db.queryable(SysFlowInstanceEntity.class)
                .where(i -> i.id().in(instanceIds))
                .toList()
                .forEach(i -> compIdMap.put(i.getId(), i.getCompId()));
        FlowStaticSupport.buildCancelEvents(cancelled, compIdMap, operatorId).forEach(this::publishFlowEvent);
    
    }

    /**
         * 取消同节点执行记录下除指定任务外的全部待办（退回时调用），并同步撤回对应任务消息
         *
         * @param nodeInstanceId 节点执行记录ID
         * @param exceptTaskId   排除的任务ID（执行退回操作的任务）
         */
    void cancelNodePendingTasks(Long nodeInstanceId, Long exceptTaskId) {

        var taskIds = db.queryable(SysFlowTaskEntity.class)
                .where(t -> t.nodeInstanceId().eq(nodeInstanceId))
                .where(t -> t.state().eq(FlowConst.TASK_PENDING))
                .where(t -> t.id().ne(exceptTaskId))
                .select(t -> t.id())
                .toList();
        cancelTasks(taskIds);
    
    }

    /**
         * 退回/强制跳转至开始节点时创建重提交任务（任务挂开始节点新一轮执行记录，办理人=发起人）并通知。
         * 提交后由 submit 从开始节点重新前进。
         *
         * @param ctx        运行上下文（实例已置 REJECTED）
         * @param token      已移回开始节点的令牌（同步内存对象）
         * @param rejectNode 执行退回的节点名（通知文案用）
         * @param action     退回动作文案（正文拼接：如"被退回"/"被强制跳转回起点"）
         */
    void createInitiatorResubmitTask(FlowCtx ctx, SysFlowTokenEntity token, String rejectNode, String action) {

        var startNode = ctx.def().getStartNode();
        var nodeInstance = addNodeInstance(ctx.instance().getId(), startNode, FlowConst.NODE_RUNNING, token.getId());
        var task = new SysFlowTaskEntity();
        task.setInstanceId(ctx.instance().getId());
        task.setNodeInstanceId(nodeInstance.getId());
        task.setNodeId(startNode.getId());
        task.setNodeName(startNode.getName());
        task.setAssigneeId(ctx.instance().getInitiatorId());
        task.setState(FlowConst.TASK_PENDING);
        //退回/强制跳转回起点属于重新提交场景，OA 待办按任务类型放行开始节点
        task.setTaskKind(FlowConst.KIND_RESUBMIT);
        db.insertable(task).executeRows();
        publishTaskEvent(BusinessType.ADD, FlowConst.ACTION_ARRIVED, ctx, task.getId(),
                task.getNodeName(), task.getAssigneeId(), null);
        scriptAssistant.sendSiteMessage(List.of(ctx.instance().getInitiatorId()),
                "流程退回: " + ctx.instance().getTitle(),
                "流程[" + ctx.instance().getTitle() + "]在节点[" + rejectNode + "]" + action + "，请修改后重新提交",
                "/bizForm?instanceId=" + ctx.instance().getId(),
                task.getId(), ctx.instance().getId());
    
    }

    /**
         * 实例详情深链（结束/抄送通知用）
         *
         * @param instance 流程实例
         * @return 前端表单页路由（无布局 /bizForm，仅带实例ID，审批/查看由服务端判定）
         */
    String detailRoutePath(SysFlowInstanceEntity instance) {

        return "/bizForm?instanceId=" + instance.getId();
    
    }

    /**
         * 新增操作/意见记录（操作人可为null表示系统自动）
         *
         * @param instanceId 实例ID
         * @param nodeId     节点ID（可为null）
         * @param nodeName   节点名称（可为null）
         * @param operatorId 操作人ID（系统自动为null）
         * @param action     动作（见 FlowConst.ACTION_*）
         * @param comment    意见（可为null）
         * @param extra      扩展JSON（可为null）
         */
    void addRecord(Long instanceId, String nodeId, String nodeName, Long operatorId,
                           String action, String comment, String extra) {

        var record = new SysFlowRecordEntity();
        record.setInstanceId(instanceId);
        record.setNodeId(nodeId);
        record.setNodeName(nodeName);
        record.setOperatorId(operatorId);
        record.setAction(action);
        record.setComment(comment);
        record.setExtra(extra);
        db.insertable(record).executeRows();
    
    }

    /**
         * 新增节点执行记录（非进行中状态直接带完成时间）
         *
         * @param instanceId 实例ID
         * @param node       节点（取ID/名/类型）
         * @param state      初始状态（见 FlowConst.NODE_*）
         * @param tokenId    进入令牌ID（可为null，如开始节点）
         * @return 已落库的节点执行记录（含ID）
         */
    SysFlowNodeInstanceEntity addNodeInstance(Long instanceId, FlowNode node, String state, Long tokenId) {

        var nodeInstance = new SysFlowNodeInstanceEntity();
        nodeInstance.setInstanceId(instanceId);
        nodeInstance.setNodeId(node.getId());
        nodeInstance.setNodeName(node.getName());
        nodeInstance.setNodeType(node.getType());
        nodeInstance.setState(state);
        nodeInstance.setTokenId(tokenId);
        var now = LocalDateTime.now();
        nodeInstance.setStartTime(now);
        if (!FlowConst.NODE_RUNNING.equals(state)) {
            nodeInstance.setEndTime(now);
        }
        db.insertable(nodeInstance).executeRows();
        return nodeInstance;
    
    }

    /**
         * 完成节点执行记录（置已完成 + 完成时间）
         *
         * @param nodeInstanceId 节点执行记录ID（可为null，空操作）
         */
    void completeNodeInstance(Long nodeInstanceId) {

        if (nodeInstanceId == null) {
            return;
        }
        db.updatable(SysFlowNodeInstanceEntity.class)
                .setColumns(ni -> {
                    ni.state().set(FlowConst.NODE_COMPLETED);
                    ni.endTime().set(LocalDateTime.now());
                })
                .whereById(nodeInstanceId).executeRows();
    
    }

    /**
         * 更新节点执行记录状态（退回/失败时置 REJECTED，同步完成时间）
         *
         * @param nodeInstanceId 节点执行记录ID（不为null）
         * @param state          目标状态（见 FlowConst.NODE_*）
         */
    void updateNodeInstanceState(Long nodeInstanceId, String state) {

        db.updatable(SysFlowNodeInstanceEntity.class)
                .setColumns(ni -> {
                    ni.state().set(state);
                    ni.endTime().set(LocalDateTime.now());
                })
                .whereById(nodeInstanceId).executeRows();
    
    }

    /**
         * 创建令牌（激活边序列化存JSON）
         *
         * @param instanceId       实例ID
         * @param nodeId           所在节点ID
         * @param state            初始状态（见 FlowConst.TOKEN_*）
         * @param activatedEdgeIds 已激活边ID列表（可为空列表）
         * @return 已落库的令牌（含ID）
         */
    SysFlowTokenEntity createToken(Long instanceId, String nodeId, String state, List<String> activatedEdgeIds) {

        var token = new SysFlowTokenEntity();
        token.setInstanceId(instanceId);
        token.setNodeId(nodeId);
        token.setState(state);
        token.setActivatedEdges(JsonUtils.serialize(activatedEdgeIds == null ? List.of() : activatedEdgeIds));
        db.insertable(token).executeRows();
        return token;
    
    }

    /**
         * 消耗令牌（置已消耗）
         *
         * @param tokenId 令牌ID（不为null）
         */
    void consumeToken(Long tokenId) {

        db.updatable(SysFlowTokenEntity.class)
                .setColumns(t -> t.state().set(FlowConst.TOKEN_CONSUMED))
                .whereById(tokenId).executeRows();
    
    }

    /**
         * 统计实例存活令牌数（未消耗）
         *
         * @param instanceId 实例ID
         * @return 存活令牌数
         */
    long countAliveTokens(Long instanceId) {

        return db.queryable(SysFlowTokenEntity.class)
                .where(t -> t.instanceId().eq(instanceId))
                .where(t -> t.state().ne(FlowConst.TOKEN_CONSUMED))
                .count();
    
    }

    /**
         * 解析令牌激活边JSON为可变列表（空/非法时返回空列表）
         *
         * @param json 激活边JSON（字符串数组）
         * @return 边ID可变列表（供追加）
         */
    List<String> parseActivatedEdges(String json) {

        if (StringUtils.isEmpty(json)) {
            return new ArrayList<>();
        }
        List<?> list = JsonUtils.deserialize(json, List.class);
        return list == null ? new ArrayList<>() : new ArrayList<>(list.stream().map(String::valueOf).toList());
    
    }

    /**
         * 构造代码任务脚本上下文（注入实例定位信息与可写表单数据）：
         * businessId/modelId/dataId/instanceId/nodeId/data（业务行可写，执行后回存）/db（EasyEntityQuery）/log/flowScriptAssistant
         * <p><b>边界：db 是完整句柄，脚本可直写任意表、绕白名单/审计/CAS（授权能力，见审查报告 D2）；
         * 任务节点（代码任务/taskNode 业务脚本）异常会令事务整体回滚，脚本直写一并回滚；
         * 结束回调仍为 catch 后实例异常终止，其脚本直写随事务提交无法自动回滚，失败原因里会显式提示。</b></p>
         *
         * @param ctx    运行上下文
         * @param nodeId 执行节点ID（可为null）
         * @param data   业务行数据（可变副本）
         * @return 脚本上下文
         */
    Map<String, Object> buildScriptContext(FlowCtx ctx, String nodeId, LinkedHashMap<String, Object> data) {

        var scriptCtx = new HashMap<String, Object>();
        scriptCtx.put("businessId", ctx.instance().getBusinessId());
        scriptCtx.put("modelId", ctx.instance().getModelId());
        scriptCtx.put("dataId", ctx.instance().getDataId());
        scriptCtx.put("instanceId", ctx.instance().getId());
        scriptCtx.put("nodeId", nodeId);
        scriptCtx.put("data", data);
        scriptCtx.put("db", db);
        scriptCtx.put("log", log);
        scriptCtx.put("flowScriptAssistant", scriptAssistant);
        return scriptCtx;
    
    }
}

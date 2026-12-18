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
 * {@code FlowEngineService} 拆分协作类：Start 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class FlowStartService extends BaseService<SysFlowInstanceEntity, SysFlowInstanceEntityProxy> {

    @Inject
    private FlowContextSupport contextService;
    @Inject
    private FlowTokenService tokenService;
    @Inject
    private IBizDataService bizDataService;
    @Inject
    private IBizDesignService bizDesignService;
    @Inject
    private IFileCleanupService fileCleanupService;

    Long startFlow(Long workflowId, Long businessId, Long modelId, Long dataId, String title, Long preInstanceId,
                          Map<String, List<Long>> nextAssignees) {

        return startFlow(workflowId, businessId, modelId, dataId, title, preInstanceId, nextAssignees,
                FlowStartMode.DIRECT).instanceId();
    
    }

    FlowStartResult startFlow(Long workflowId, Long businessId, Long modelId, Long dataId, String title,
                                     Long preInstanceId, Map<String, List<Long>> nextAssignees, FlowStartMode mode) {

        var outcome = startFlowInternal(workflowId, businessId, modelId, dataId, title, null, null,
                AuthSupport.getLoginIdNotNull(), preInstanceId, nextAssignees,
                mode == null ? FlowStartMode.DIRECT : mode);
        return new FlowStartResult(outcome.instanceId(), outcome.initiatorTaskId());
    
    }

    /**
         * 发起流程内部实现（子流程节点复用，额外携带父实例信息）
         *
         * @param workflowId       工作流ID（必须已发布）
         * @param businessId       业务ID
         * @param modelId          数据模型ID
         * @param dataId           业务数据ID
         * @param title            流程标题（为空时按工作流名）
         * @param parentInstanceId 父流程实例ID（子流程才有值）
         * @param parentNodeId     父流程中子流程节点ID（子流程才有值）
         * @param initiatorId      发起人用户ID（子流程由节点配置决定，不依赖登录态）
         * @param preInstanceId    预生成的实例ID（null 时由插入拦截器雪花生成）
         * @param nextAssignees    本次提交携带的下一人工节点预指定处理人（nodeId→用户ID列表，可为null）
         * @param mode             发起模式（DIRECT=直接推进到第一个办理节点 / PENDING_INITIATOR=令牌停在开始节点，
         *                         发起人持有一条待办，提交后才推进）
         * @return 发起结果（实例ID + hold 模式下的发起人待办ID，DIRECT 模式为 null）
         */
    StartOutcome startFlowInternal(Long workflowId, Long businessId, Long modelId, Long dataId, String title,
                                           Long parentInstanceId, String parentNodeId, Long initiatorId,
                                           Long preInstanceId, Map<String, List<Long>> nextAssignees,
                                           FlowStartMode mode) {

        var workflow = bizDesignService.getWorkflowById(workflowId);
        AssertUtils.notNull(workflow, "工作流不存在");
        AssertUtils.isTrue(Boolean.TRUE.equals(workflow.getPublished()), "工作流未发布，不能发起流程");
        var versionJson = contextService.versionDefinitionJson(workflowId, workflow.getVersion());
        AssertUtils.isTrue(StringUtils.isNotEmpty(versionJson), "工作流版本定义不存在");
        FlowDefinition def = JsonUtils.deserialize(versionJson, FlowDefinition.class);
        AssertUtils.notNull(def, "流程定义解析失败");
        var startNode = def.getStartNode();
        AssertUtils.notNull(startNode, "流程定义缺少开始节点");
        var now = LocalDateTime.now();
        var instance = new SysFlowInstanceEntity();
        if (preInstanceId != null) {
            //预生成ID：调用方需先按该ID写业务留痕（变更日志归属实例）再发起流程，两处ID必须一致
            instance.setId(preInstanceId);
        }
        instance.setBusinessId(businessId);
        instance.setModelId(modelId);
        instance.setDataId(dataId);
        instance.setWorkflowId(workflowId);
        instance.setWorkflowVersion(workflow.getVersion());
        instance.setTitle(StringUtils.isNotEmpty(title) ? title : workflow.getName());
        instance.setInitiatorId(initiatorId);
        instance.setCompId(resolveStartCompId(parentInstanceId));
        instance.setState(FlowConst.STATE_RUNNING);
        instance.setParentInstanceId(parentInstanceId);
        instance.setParentNodeId(parentNodeId);
        instance.setStartTime(now);
        insert(instance);
        if (FlowStartMode.PENDING_INITIATOR == mode) {
            return holdAtStartNode(instance, def, startNode, nextAssignees);
        }
        //开始节点：记录 + 节点执行记录（直接进入即完成）
        contextService.addRecord(instance.getId(), startNode.getId(), startNode.getName(), instance.getInitiatorId(),
                FlowConst.ACTION_START, null, null);
        contextService.addNodeInstance(instance.getId(), startNode, FlowConst.NODE_COMPLETED, null);
        //初始令牌位于开始节点，沿出边推进（创建第一个待办或自动流转）
        var token = contextService.createToken(instance.getId(), startNode.getId(), FlowConst.TOKEN_RUNNING, List.of());
        var ctx = new FlowCtx(instance, def, nextAssignees);
        contextService.publishInstanceEvent(BusinessType.ADD, FlowConst.ACTION_START, ctx, instance.getInitiatorId());
        tokenService.advance(ctx, token, instance.getInitiatorId());
        return new StartOutcome(instance.getId(), null);
    
    }

    /**
         * hold 发起：实例保持运行态，令牌与节点执行记录停靠在开始节点，发起人持有一条待办，
         * 不推进令牌；提交后才按常规「重新提交」分支推进到第一个办理节点，取消则整体清理
         *
         * @param instance      已插入的流程实例（运行态）
         * @param def           流程定义
         * @param startNode     开始节点
         * @param nextAssignees 下一人工节点预指定处理人（可为null，提交时不会消费，仅透传给后续推进）
         * @return 发起结果（实例ID + 发起人待办ID）
         */
    StartOutcome holdAtStartNode(SysFlowInstanceEntity instance, FlowDefinition def, FlowNode startNode,
                                         Map<String, List<Long>> nextAssignees) {

        var initiatorId = instance.getInitiatorId();
        instance.setCurrentNodeNames(startNode.getName());
        //发起记录按正式发起同口径写入，审批链路可见「谁在何时发起」
        contextService.addRecord(instance.getId(), startNode.getId(), startNode.getName(), initiatorId,
                FlowConst.ACTION_START, null, null);
        var token = contextService.createToken(instance.getId(), startNode.getId(), FlowConst.TOKEN_RUNNING, List.of());
        var nodeInstance = contextService.addNodeInstance(instance.getId(), startNode, FlowConst.NODE_RUNNING, token.getId());
        //发起人待办：不写 dueTime/timeoutAction，超时扫描按 dueTime 过滤，hold 任务不会被自动通过/退回
        var task = new SysFlowTaskEntity();
        task.setInstanceId(instance.getId());
        task.setNodeInstanceId(nodeInstance.getId());
        task.setNodeId(startNode.getId());
        task.setNodeName(startNode.getName());
        task.setAssigneeId(initiatorId);
        task.setState(FlowConst.TASK_PENDING);
        task.setTaskKind(FlowConst.KIND_NORMAL);
        db.insertable(task).executeRows();
        var ctx = new FlowCtx(instance, def, nextAssignees);
        contextService.publishInstanceEvent(BusinessType.ADD, FlowConst.ACTION_START, ctx, initiatorId);
        contextService.publishTaskEvent(BusinessType.ADD, FlowConst.ACTION_ARRIVED, ctx, task.getId(), startNode.getName(),
                initiatorId, null);
        return new StartOutcome(instance.getId(), task.getId());
    
    }

    Long createDraftInstance(Long workflowId, Long businessId, Long modelId, Long dataId, String title) {

        var workflow = bizDesignService.getWorkflowById(workflowId);
        AssertUtils.notNull(workflow, "工作流不存在");
        AssertUtils.isTrue(Boolean.TRUE.equals(workflow.getPublished()), "工作流未发布，不能发起流程");
        var versionJson = contextService.versionDefinitionJson(workflowId, workflow.getVersion());
        AssertUtils.isTrue(StringUtils.isNotEmpty(versionJson), "工作流版本定义不存在");
        FlowDefinition def = JsonUtils.deserialize(versionJson, FlowDefinition.class);
        AssertUtils.notNull(def, "流程定义解析失败");
        var startNode = def.getStartNode();
        AssertUtils.notNull(startNode, "流程定义缺少开始节点");
        var initiatorId = AuthSupport.getLoginIdNotNull();
        var instance = new SysFlowInstanceEntity();
        instance.setBusinessId(businessId);
        instance.setModelId(modelId);
        instance.setDataId(dataId);
        instance.setWorkflowId(workflowId);
        //版本与正式发起同口径：钉住当前发布版本，后续发布新版本不影响本草稿
        instance.setWorkflowVersion(workflow.getVersion());
        instance.setTitle(StringUtils.isNotEmpty(title) ? title : workflow.getName());
        instance.setInitiatorId(initiatorId);
        instance.setCompId(AuthSupport.getCompId());
        instance.setState(FlowConst.STATE_DRAFT);
        instance.setStartTime(LocalDateTime.now());
        instance.setCurrentNodeNames(startNode.getName());
        insert(instance);
        //令牌停靠开始节点：不推进、不写发起记录、不发事件/站内信，等发起人保存后再提交
        var token = contextService.createToken(instance.getId(), startNode.getId(), FlowConst.TOKEN_RUNNING, List.of());
        var nodeInstance = contextService.addNodeInstance(instance.getId(), startNode, FlowConst.NODE_RUNNING, token.getId());
        //发起人待办：不写 dueTime/timeoutAction，超时扫描按 dueTime 过滤，草稿任务不会被自动通过/退回
        var task = new SysFlowTaskEntity();
        task.setInstanceId(instance.getId());
        task.setNodeInstanceId(nodeInstance.getId());
        task.setNodeId(startNode.getId());
        task.setNodeName(startNode.getName());
        task.setAssigneeId(initiatorId);
        task.setState(FlowConst.TASK_PENDING);
        task.setTaskKind(FlowConst.KIND_NORMAL);
        db.insertable(task).executeRows();
        return instance.getId();
    
    }

    void cancelDraft(Long taskId, Long instanceId) {

        var op = contextService.loadOpCtx(taskId, instanceId, true, null, true);
        var instance = op.flow().instance();
        var state = instance.getState();
        AssertUtils.isTrue(FlowConst.STATE_DRAFT.equals(state) || FlowConst.STATE_REJECTED.equals(state),
                "仅草稿或已退回的流程可以删除");
        AssertUtils.isTrue(contextService.registry().get(op.node().getType()).startNode(), "任务不是发起节点的任务");
        //删除渠道判定必须先于未生效数据清理：草稿行/删除行/暂存行删掉后就无法区分新增/删除/编辑
        var channel = bizDataService.resolveCancelChannel(instanceId);
        //开始节点实时配置（实时读版本行，修改发布不升版本也对存量实例立即生效）
        var startProps = FlowNodeProps.convert(op.flow().def().getStartNode().getProperties(), FlowNodeProps.Start.class);
        //删除流程实例本身允许发起人删除（撤回/放弃删除申请）：删除策略针对业务数据的新增/编辑流程，
        //不据此卡死删除申请本身（否则开始节点配置为禁删时，REJECTED 的删除流程将永远无法清理）
        if (IBizDataService.CancelChannel.DELETE != channel) {
            var policy = FlowConst.normalizeDeletePolicy(startProps == null ? null : startProps.getDeletePolicy());
            AssertUtils.isTrue(FlowStaticSupport.canCancelInstance(policy, state), FlowStaticSupport.deleteDeniedMessage(policy));
        }
        assertNoAliveChildInstance(instanceId);
        //业务数据保留口径：开始节点显式关闭「同步删除业务数据」时，已入库的新增数据不随流程删除，
        //附件仍被业务行引用故跳过清理，并发布取消事件供业务侧自行处置；缺省/true 保持原有删行与全量清理
        var keepBizData = FlowStaticSupport.keepsBizDataOnCancel(startProps, channel);
        //附件清理须在事务内完成归属登记校验，删除动作由清理服务在提交后执行；
        //提交后回读业务行复核：编辑渠道旧值仍引用的附件跳过，草稿/业务行删除渠道全量清理
        if (!keepBizData) {
            var fileIds = draftAttachmentIds(instance);
            if (ListUtils.isNotEmpty(fileIds)) {
                fileCleanupService.scheduleCleanup(fileIds,
                        new FileContext(FileContextType.BIZ_DATA, instance.getDataId(), instance.getModelId()), Map.of(),
                        () -> bizDataService.readDataRow(instance.getModelId(), instance.getDataId()));
            }
        }
        //未生效数据清理：发起草稿行走 FlowDraftService 物理删除（唯一索引不含 deleted），
        //编辑暂存行/删除申请行走框架逻辑删除；已入库的新增数据随流程删除，编辑流程保留业务行旧值
        bizDataService.discardInstanceFormData(instanceId);
        if (IBizDataService.CancelChannel.CREATED == channel && !keepBizData) {
            bizDataService.deleteDataRow(instance.getModelId(), instance.getDataId());
        }
        //删除实例运行痕迹（任务/节点/令牌/记录/抄送/关联，不发站内信/流程事件；
        //业务数据保留时先发实例取消事件，由业务侧据此标记自身数据终止态）
        if (keepBizData) {
            contextService.publishInstanceEvent(BusinessType.UPDATE, FlowConst.ACTION_CANCEL, op.flow(), AuthSupport.getLoginId());
        }
        db.deletable(SysFlowTaskEntity.class)
                .where(t -> t.instanceId().eq(instanceId))
                .executeRows();
        db.deletable(SysFlowNodeInstanceEntity.class)
                .where(ni -> ni.instanceId().eq(instanceId))
                .executeRows();
        db.deletable(SysFlowTokenEntity.class)
                .where(t -> t.instanceId().eq(instanceId))
                .executeRows();
        db.deletable(SysFlowRecordEntity.class)
                .where(r -> r.instanceId().eq(instanceId))
                .executeRows();
        db.deletable(SysFlowCcEntity.class)
                .where(c -> c.instanceId().eq(instanceId))
                .executeRows();
        db.deletable(SysBizFlowRelEntity.class)
                .where(r -> r.instanceId().eq(instanceId))
                .executeRows();
        db.deletable(SysFlowInstanceEntity.class).whereById(instanceId).executeRows();
    
    }

    void cancelPendingStart(Long taskId, Long instanceId) {

        AssertUtils.notNull(taskId, "任务ID不能为空");
        AssertUtils.notNull(instanceId, "实例ID不能为空");
        var op = contextService.loadOpCtx(taskId, instanceId, true, null, false);
        AssertUtils.isTrue(FlowStaticSupport.isPendingStart(op.node(), op.nodeInstance()),
                "流程已不在发起节点待提交状态，不能取消");
        //未推进校验：除开始节点外不应存在任何节点执行记录（推进后开始节点记录被办结、后续节点记录同时生成）
        var advanced = db.queryable(SysFlowNodeInstanceEntity.class)
                .where(ni -> ni.instanceId().eq(instanceId))
                .where(ni -> ni.nodeId().ne(op.node().getId()))
                .count();
        AssertUtils.isTrue(advanced == 0, "流程已推进，不能取消");
        //只删除实例运行痕迹，不触碰业务数据、不发站内信与流程事件
        db.deletable(SysFlowTaskEntity.class)
                .where(t -> t.instanceId().eq(instanceId))
                .executeRows();
        db.deletable(SysFlowNodeInstanceEntity.class)
                .where(ni -> ni.instanceId().eq(instanceId))
                .executeRows();
        db.deletable(SysFlowTokenEntity.class)
                .where(t -> t.instanceId().eq(instanceId))
                .executeRows();
        db.deletable(SysFlowRecordEntity.class)
                .where(r -> r.instanceId().eq(instanceId))
                .executeRows();
        db.deletable(SysFlowCcEntity.class)
                .where(c -> c.instanceId().eq(instanceId))
                .executeRows();
        db.deletable(SysBizFlowRelEntity.class)
                .where(r -> r.instanceId().eq(instanceId))
                .executeRows();
        db.deletable(SysFlowInstanceEntity.class).whereById(instanceId).executeRows();
    
    }

    /**
         * 存在未结束子流程实例时禁止删除父实例：子实例的退回/映射/完成都要回写父实例状态
         *
         * @param instanceId 父实例ID
         */
    void assertNoAliveChildInstance(Long instanceId) {

        var alive = db.queryable(SysFlowInstanceEntity.class)
                .configure(c -> c.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                .where(i -> i.parentInstanceId().eq(instanceId))
                .where(i -> i.state().in(List.of(FlowConst.STATE_DRAFT, FlowConst.STATE_RUNNING, FlowConst.STATE_REJECTED)))
                .any();
        AssertUtils.isFalse(alive, "该流程存在未结束的子流程，请先处理子流程后再删除");
    
    }

    /**
         * 查询实例预留业务数据ID下登记的附件ID（BIZ_DATA 上下文，上传时按预留 dataId 登记）。
         * 删除后该上下文不再存在，登记于此且未被其他上下文共享、且未被业务行引用的附件由清理服务删除
         *
         * @param instance 草稿实例（dataId=预留业务数据ID）
         * @return 附件ID列表；预留ID缺失时为空列表
         */
    List<Long> draftAttachmentIds(SysFlowInstanceEntity instance) {

        if (instance.getDataId() == null || instance.getModelId() == null) {
            return List.of();
        }
        return db.queryable(SysFileContextEntity.class)
                .where(fc -> fc.contextType().eq(FileContextType.BIZ_DATA.name()))
                .where(fc -> fc.contextId().eq(instance.getDataId()))
                .select(fc -> fc.fileId())
                .toList();
    
    }

    /**
         * 解析发起实例的租户列取值：主流程取登录会话租户；子流程取父实例租户（支持租户/公司隔离业务写入）
         *
         * @param parentInstanceId 父流程实例ID（主流程为null）
         * @return 租户ID
         */
    Long resolveStartCompId(Long parentInstanceId) {

        if (parentInstanceId == null) {
            return AuthSupport.getCompId();
        }
        //此时新实例尚未落库、可能尚无会话租户（租户/公司隔离的子流程发起），父实例归属须跳过租户过滤按ID直取
        var parent = db.queryable(SysFlowInstanceEntity.class)
                .configure(c -> c.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                .whereById(parentInstanceId).firstOrNull();
        AssertUtils.notNull(parent, "父流程实例不存在");
        return parent.getCompId();
    
    }
}

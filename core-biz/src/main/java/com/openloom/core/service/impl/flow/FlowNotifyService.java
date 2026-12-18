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
 * {@code FlowEngineService} 拆分协作类：Notify 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class FlowNotifyService extends BaseService<SysFlowInstanceEntity, SysFlowInstanceEntityProxy> {

    @Inject
    private FlowContextSupport contextService;
    @Inject
    private FlowTokenService tokenService;
    @Inject
    private IBizDataService bizDataService;
    @Inject
    private IBizDesignService bizDesignService;
    @Inject
    private IFlowDraftService flowDraftService;
    @Inject
    private FlowScriptAssistant scriptAssistant;

    void finishInstance(FlowCtx ctx, String state) {

        var instance = ctx.instance();
        if (!FlowConst.INSTANCE_UNFINISHED_STATES.contains(instance.getState())) {
            return;//已终态（并行分支重复到达结束/作废后回调等场景）
        }
        //编辑流程渠道的修改在此刻兑现：APPROVED 把暂存载荷写回业务行（同一事务，失败整体回滚、审批人可重试）；
        //其余终态（作废/强制结束/异常终止）修改不再生效，暂存置 INVALID 留档；无暂存行时为 no-op（普通流程零行为变化）
        if (FlowConst.STATE_APPROVED.equals(state)) {
            //删除流程优先：命中删除渠道时兜底校验在途实例并删除业务行（含附件清理），不再走普通表单写回
            if (!bizDataService.applyDeleteFlow(instance.getId())) {
                //审批通过：未生效数据（编辑暂存/发起草稿/延后入库）由业务侧统一写回业务行
                bizDataService.applyInstanceFormData(instance.getId());
            }
        } else {
            bizDataService.invalidateInstanceFormData(instance.getId());
            //发起草稿/延后入库的未生效数据随非通过终态一并失效（无活跃行时幂等无动作），保证不建业务行
            flowDraftService.invalidate(instance.getId());
        }
        var now = LocalDateTime.now();
        //终态保留最后到达节点名：流程结束后业务列表/干预列表仍可展示，「当前节点」不再清空
        var currentNodeNames = resolveLastArrivedNodeName(instance.getId(), instance.getCurrentNodeNames());
        contextService.cancelTasks(db.queryable(SysFlowTaskEntity.class)
                .where(t -> t.instanceId().eq(instance.getId()))
                .where(t -> t.state().eq(FlowConst.TASK_PENDING))
                .select(t -> t.id())
                .toList());
        db.updatable(SysFlowTokenEntity.class)
                .setColumns(t -> t.state().set(FlowConst.TOKEN_CONSUMED))
                .where(t -> t.instanceId().eq(instance.getId()))
                .where(t -> t.state().ne(FlowConst.TOKEN_CONSUMED))
                .executeRows();
        db.updatable(SysFlowNodeInstanceEntity.class)
                .setColumns(ni -> {
                    ni.state().set(FlowConst.NODE_COMPLETED);
                    ni.endTime().set(now);
                })
                .where(ni -> ni.instanceId().eq(instance.getId()))
                .where(ni -> ni.state().eq(FlowConst.NODE_RUNNING))
                .executeRows();
        //仅更新变更列，避免整行重写
        db.updatable(SysFlowInstanceEntity.class)
                .setColumns(i -> {
                    i.state().set(state);
                    i.endTime().set(now);
                    i.currentNodeNames().set(currentNodeNames);
                })
                .whereById(instance.getId()).executeRows();
        instance.setState(state);
        instance.setEndTime(now);
        instance.setCurrentNodeNames(currentNodeNames);
        syncFlowRel(ctx);
        var stateLabel = switch (state) {
            case FlowConst.STATE_APPROVED -> "已通过";
            case FlowConst.STATE_VOIDED -> "已作废";
            case FlowConst.STATE_FORCE_FINISHED -> "已被管理员强制结束";
            default -> "异常终止";
        };
        //结束提醒为工作流级开关，默认关闭
        if (finishNotifyEnabled(instance)) {
            scriptAssistant.sendSiteMessage(List.of(instance.getInitiatorId()),
                    "流程结束: " + instance.getTitle(),
                    "流程[" + instance.getTitle() + "]" + stateLabel,
                    contextService.detailRoutePath(instance));
        }
        contextService.publishInstanceEvent(BusinessType.UPDATE, state, ctx, null);
        tokenService.cascadeVoidChildren(ctx);
        if (instance.getParentInstanceId() != null) {
            tokenService.handleChildFinished(ctx, state);
        }
    
    }

    /**
         * 解析实例最后到达的节点名称（节点执行记录按ID倒序首条快照）。
         * <p>正常通过=结束节点、人工作废=作废节点、强制结束/异常终止=终止时最后一条节点记录；
         * 并行分支同时结束时取最后插入者。实例无节点记录时回退原当前节点名。
         *
         * @param instanceId 流程实例ID
         * @param fallback   无节点记录时的回退值（实例原当前节点名，可为null）
         * @return 最后到达节点名（不为null，超长按实例列长度截断）
         */
    String resolveLastArrivedNodeName(Long instanceId, String fallback) {

        var lastNode = db.queryable(SysFlowNodeInstanceEntity.class)
                .where(ni -> ni.instanceId().eq(instanceId))
                .orderBy(ni -> ni.id().desc())
                .firstOrNull();
        var name = lastNode == null ? fallback : lastNode.getNodeName();
        if (name == null) {
            return "";
        }
        return name.length() > 500 ? name.substring(0, 500) : name;
    
    }

    /**
         * 结束消息开关（工作流级，默认关闭）：读取实例所属工作流的配置，工作流或配置缺失时按不发送处理
         *
         * @param instance 流程实例
         * @return 是否发送结束提醒
         */
    boolean finishNotifyEnabled(SysFlowInstanceEntity instance) {

        if (instance.getWorkflowId() == null) {
            return false;
        }
        var workflow = bizDesignService.getWorkflowById(instance.getWorkflowId());
        return workflow != null && Boolean.TRUE.equals(workflow.getFinishNotifyEnabled());
    
    }

    /**
         * 实例异常终止：记录失败原因（操作流水可查）后置 FAILED
         *
         * @param ctx     运行上下文
         * @param node    失败发生节点（可为null）
         * @param message 失败原因
         */
    void failInstance(FlowCtx ctx, FlowNode node, String message) {

        log.error("流程实例[{}]异常终止: {}", ctx.instance().getId(), message);
        contextService.addRecord(ctx.instance().getId(), node == null ? null : node.getId(),
                node == null ? null : node.getName(), null, FlowConst.ACTION_FAIL, message, null);
        finishInstance(ctx, FlowConst.STATE_FAILED);
    
    }

    /**
         * 更新实例状态（进行中↔已退回切换用，同步内存对象与关联表）
         *
         * @param ctx   运行上下文
         * @param state 目标状态（见 FlowConst.STATE_*）
         */
    void updateInstanceState(FlowCtx ctx, String state) {

        db.updatable(SysFlowInstanceEntity.class)
                .setColumns(i -> i.state().set(state))
                .whereById(ctx.instance().getId()).executeRows();
        ctx.instance().setState(state);
        syncFlowRel(ctx);
    
    }

    /**
         * 刷新在途实例的当前节点名称清单（存活令牌所在节点名逗号拼接，截断500），并同步业务关联表。
         * 在令牌停靠（人工/等待事件/子流程）或退回重建任务后调用；终态节点名由 finishInstance 另行写入。
         *
         * @param ctx 运行上下文
         */
    void refreshCurrentNodes(FlowCtx ctx) {

        var tokens = db.queryable(SysFlowTokenEntity.class)
                .where(t -> t.instanceId().eq(ctx.instance().getId()))
                .where(t -> t.state().ne(FlowConst.TOKEN_CONSUMED))
                .toList();
        var names = tokens.stream().map(t -> {
            var node = ctx.def().getNode(t.getNodeId());
            return node == null ? t.getNodeId() : node.getName();
        }).distinct().toList();
        var joined = String.join(",", names);
        if (joined.length() > 500) {
            joined = joined.substring(0, 500);
        }
        var finalJoined = joined;
        db.updatable(SysFlowInstanceEntity.class)
                .setColumns(i -> i.currentNodeNames().set(finalJoined))
                .whereById(ctx.instance().getId()).executeRows();
        ctx.instance().setCurrentNodeNames(finalJoined);
        syncFlowRel(ctx);
    
    }

    /**
         * 同步业务关联表（状态/当前节点，关联表当前节点列255长度另行截断）
         *
         * @param ctx 运行上下文（实例状态与节点名已为最新）
         */
    void syncFlowRel(FlowCtx ctx) {

        var nodeNames = ctx.instance().getCurrentNodeNames();
        var relNodeName = nodeNames != null && nodeNames.length() > 255 ? nodeNames.substring(0, 255) : nodeNames;
        db.updatable(SysBizFlowRelEntity.class)
                .setColumns(rel -> {
                    rel.state().set(ctx.instance().getState());
                    rel.currentNodeName().set(relNodeName);
                })
                .where(rel -> rel.instanceId().eq(ctx.instance().getId()))
                .executeRows();
    
    }

    /**
         * 物化抄送记录（一人一条，未读）
         *
         * @param instanceId 实例ID
         * @param nodeId     来源节点ID
         * @param userIds    被抄送人用户ID列表（不为空）
         */
    void materializeCc(Long instanceId, String nodeId, List<Long> userIds) {

        for (var userId : userIds) {
            var cc = new SysFlowCcEntity();
            cc.setInstanceId(instanceId);
            cc.setNodeId(nodeId);
            cc.setUserId(userId);
            cc.setIsRead(false);
            db.insertable(cc).executeRows();
        }
    
    }

    /**
         * 任务到达通知（一人一条站内信，深链直达处理页）
         *
         * @param ctx  运行上下文
         * @param node 任务所属节点（仅取名为日志用）
         * @param task 新创建的待办任务（已落库有ID）
         */
    void notifyTaskArrived(FlowCtx ctx, FlowNode node, SysFlowTaskEntity task) {

        contextService.publishTaskEvent(BusinessType.ADD, FlowConst.ACTION_ARRIVED, ctx, task.getId(),
                task.getNodeName(), task.getAssigneeId(), null);
        scriptAssistant.sendSiteMessage(List.of(task.getAssigneeId()),
                "待办: " + ctx.instance().getTitle(),
                "流程[" + ctx.instance().getTitle() + "]已到达节点[" + task.getNodeName() + "]，请及时处理",
                "/bizForm?instanceId=" + ctx.instance().getId(),
                task.getId(), ctx.instance().getId());
    
    }
}

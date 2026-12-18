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
 * {@code FlowEngineService} 拆分协作类：Level 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class FlowLevelApprovalService extends BaseService<SysFlowInstanceEntity, SysFlowInstanceEntityProxy> {

    @Inject
    private FlowContextSupport contextService;
    @Inject
    private FlowNotifyService notifyService;
    @Inject
    private FlowTokenService tokenService;
    @Inject
    private FlowAssigneeResolver assigneeResolver;

    /**
         * 同意后评估节点是否结束：逐级审批节点按链判定决定续轮或结束（单签语义，不参与完成条件判定）；
         * 普通节点按完成条件判定（count=已通过数≥配置值；percent=已通过比例≥配置百分比；
         * 缺省：会签需全部通过、或签1人即通过），满足则节点完成、其余待办取消、令牌继续推进（含加签后重算）。
         *
         * @param op 操作上下文（任务刚办结）
         */
    void evaluateCompletion(OpCtx op) {

        var nodeTasks = db.queryable(SysFlowTaskEntity.class)
                .where(t -> t.nodeInstanceId().eq(op.task().getNodeInstanceId()))
                .toList();
        if (FlowLevelChain.enabled(op.manualProps())) {
            if (!tryContinueLevelChain(op)) {
                finishManualNode(op, nodeTasks);
            }
            return;
        }
        //名额基数 = 待办 + 已办（取消的转办原任务不计）
        long total = nodeTasks.stream()
                .filter(t -> FlowConst.TASK_PENDING.equals(t.getState()) || FlowConst.TASK_DONE.equals(t.getState()))
                .count();
        long approved = nodeTasks.stream().filter(t -> FlowConst.TASK_DONE.equals(t.getState())).count();
        if (!FlowStaticSupport.judgeCompletion(op.manualProps(), total, approved)) {
            return;
        }
        finishManualNode(op, nodeTasks);
    
    }

    /**
         * 结束人工节点：节点执行记录置完成、取消残余待办、令牌沿首条出边推进。
         * 最后办结人作为下一节点的上一动作人（上级审批人解析基准）
         *
         * @param op        操作上下文
         * @param nodeTasks 本轮节点任务（判定基数，含已取消项）
         */
    void finishManualNode(OpCtx op, List<SysFlowTaskEntity> nodeTasks) {

        contextService.completeNodeInstance(op.nodeInstance().getId());
        var pendingIds = nodeTasks.stream()
                .filter(t -> FlowConst.TASK_PENDING.equals(t.getState()))
                .map(SysFlowTaskEntity::getId)
                .toList();
        contextService.cancelTasks(pendingIds, op.task().getAssigneeId());
        var token = db.queryable(SysFlowTokenEntity.class).whereById(op.nodeInstance().getTokenId()).firstOrNull();
        AssertUtils.notNull(token, "节点令牌不存在");
        tokenService.moveAlongFirstEdge(op.flow(), token, op.node(), op.task().getAssigneeId());
    
    }

    /**
         * 逐级审批链推进判定：未达目标等级且存在可用上级时转交下一级并返回 true（节点不结束）；
         * 达标/到顶/命中环/超轮次返回 false（由调用方结束节点），到顶等非达标场景留「逐级结束」记录并告警
         *
         * @param op 操作上下文（当前任务已办结）
         * @return true=已生成下一轮待办、节点继续；false=本节点应结束
         */
    boolean tryContinueLevelChain(OpCtx op) {

        var props = op.manualProps();
        var actorId = op.task().getAssigneeId();
        var level = assigneeResolver.approvalLevelOf(actorId);
        var nextApproverId = assigneeResolver.usableParentUserId(actorId);
        var chain = loadLevelChainState(op, actorId);
        var decision = FlowLevelChain.decide(props, level, nextApproverId, chain.approved(), chain.rounds());
        if (decision == FlowLevelChain.Decision.CONTINUE) {
            escalateLevelChain(op, nextApproverId, level, props, chain.rounds());
            return true;
        }
        if (decision != FlowLevelChain.Decision.STOP_THRESHOLD) {
            log.warn("[flow]实例[{}]节点[{}]逐级审批链结束：{}（审批人[{}]等级[{}]，目标等级[{}]，已转交{}轮）",
                    op.flow().instance().getId(), op.node().getName(), decision, actorId, level,
                    FlowLevelChain.threshold(props), chain.rounds());
            recordLevelChainEnd(op, decision, actorId, level, props, chain.rounds());
        }
        return false;
    
    }

    /**
         * 转交上一级：完成本轮节点记录、取消残余待办、新建下一轮待办（令牌不移动、不推出边），留「转交上级」记录
         *
         * @param op             操作上下文
         * @param nextApproverId 下一轮审批人（非空）
         * @param level          本轮审批人等级
         * @param props          人工节点属性（取目标等级入扩展信息）
         * @param rounds         本轮次序号（含当前轮）
         */
    void escalateLevelChain(OpCtx op, Long nextApproverId, int level,
                                    FlowNodeProps.Manual props, int rounds) {

        contextService.completeNodeInstance(op.nodeInstance().getId());
        var pendingIds = db.queryable(SysFlowTaskEntity.class)
                .where(t -> t.nodeInstanceId().eq(op.task().getNodeInstanceId()))
                .where(t -> t.state().eq(FlowConst.TASK_PENDING))
                .select(t -> t.id())
                .toList();
        contextService.cancelTasks(pendingIds, op.task().getAssigneeId());
        var token = db.queryable(SysFlowTokenEntity.class).whereById(op.nodeInstance().getTokenId()).firstOrNull();
        AssertUtils.notNull(token, "节点令牌不存在");
        tokenService.createManualRound(op.flow(), op.node(), List.of(nextApproverId), props, token.getId());
        var extra = new LinkedHashMap<String, Object>();
        extra.put("from", op.task().getAssigneeId());
        extra.put("to", nextApproverId);
        extra.put("level", level);
        extra.put("threshold", FlowLevelChain.threshold(props));
        extra.put("round", rounds + 1);
        contextService.addRecord(op.flow().instance().getId(), op.node().getId(), op.node().getName(),
                op.task().getAssigneeId(), FlowConst.ACTION_LEVEL_ASCEND,
                "等级未达目标，转交上级审批", JsonUtils.serialize(extra));
        notifyService.refreshCurrentNodes(op.flow());
    
    }

    /**
         * 记录逐级审批链的结束原因（到顶/命中环/超轮次），供进度与轨迹展示
         *
         * @param op        操作上下文
         * @param decision  结束判定
         * @param actorId   最后审批人ID
         * @param level     最后审批人等级
         * @param props     人工节点属性（取目标等级）
         * @param rounds    已转交轮次
         */
    void recordLevelChainEnd(OpCtx op, FlowLevelChain.Decision decision, Long actorId, int level,
                                     FlowNodeProps.Manual props, int rounds) {

        var extra = new LinkedHashMap<String, Object>();
        extra.put("reason", decision.name());
        extra.put("operatorId", actorId);
        extra.put("level", level);
        extra.put("threshold", FlowLevelChain.threshold(props));
        extra.put("rounds", rounds);
        var comment = switch (decision) {
            case STOP_TOP -> "已无可用上级，逐级审批结束";
            case STOP_CYCLE -> "上级关系成环，逐级审批结束";
            case STOP_MAX_ROUNDS -> "转交轮次达到上限，逐级审批结束";
            default -> "逐级审批结束";
        };
        contextService.addRecord(op.flow().instance().getId(), op.node().getId(), op.node().getName(),
                actorId, FlowConst.ACTION_LEVEL_CHAIN_END, comment, JsonUtils.serialize(extra));
    
    }

    /**
         * 读取当前令牌上本节点的连续执行记录段（链状态不落库，由「同一令牌最近一条其它节点记录之后的本节点记录」推导）：
         * 驳回/强制跳转会插入其它节点记录，重新到达时自然开启新链段
         *
         * @param op      操作上下文
         * @param actorId 当前审批人（兜底并入已审集合）
         * @return 本链段轮次与已审批人集合
         */
    LevelChainState loadLevelChainState(OpCtx op, Long actorId) {

        var tokenId = op.nodeInstance().getTokenId();
        var all = tokenId == null
                ? List.<SysFlowNodeInstanceEntity>of()
                : db.queryable(SysFlowNodeInstanceEntity.class)
                .where(ni -> ni.tokenId().eq(tokenId))
                .orderBy(ni -> ni.id().asc())
                .toList();
        int start = 0;
        for (int i = 0; i < all.size(); i++) {
            if (!op.node().getId().equals(all.get(i).getNodeId())) {
                start = i + 1;
            }
        }
        var rounds = all.subList(start, all.size()).stream()
                .filter(ni -> op.node().getId().equals(ni.getNodeId()))
                .toList();
        var nodeInstanceIds = rounds.stream().map(SysFlowNodeInstanceEntity::getId).toList();
        var approved = new LinkedHashSet<Long>();
        if (actorId != null) {
            approved.add(actorId);
        }
        if (ListUtils.isNotEmpty(nodeInstanceIds)) {
            db.queryable(SysFlowTaskEntity.class)
                    .where(t -> t.nodeInstanceId().in(nodeInstanceIds))
                    .where(t -> t.state().eq(FlowConst.TASK_DONE))
                    .select(t -> t.assigneeId())
                    .toList()
                    .stream()
                    .filter(Objects::nonNull)
                    .forEach(approved::add);
        }
        return new LevelChainState(approved, Math.max(rounds.size(), 1));
    
    }
}

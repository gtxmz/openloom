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
import lombok.extern.slf4j.Slf4j;
import static com.openloom.core.service.impl.flow.FlowTypes.*;

/**
 * {@code FlowEngineService} 拆分后的包内静态工具与常量宿主（无状态，不参与事务与容器编排）。
 */
@Slf4j
final class FlowStaticSupport {
    private FlowStaticSupport() {}

    /**
         * 明细行主键键名（提交行协议键，已保存行带该值）
         */
    static final String ROW_ID_KEY = "id";

    /**
         * 当前线程的推进递归深度：纯自动节点环路保护（人工/等待/子流程节点停靠后递归返回即归零）
         */
    static final ThreadLocal<Integer> ADVANCE_DEPTH = ThreadLocal.withInitial(() -> 0);

    /**
         * 净化处理意见：按 HTML 白名单统一消毒（富文本意见全链路写入收口点；对纯文本恒等无害），
         * null 原样返回
         *
         * @param comment 原始意见（可为null）
         * @return 净化后意见
         */
    static String sanitizeComment(String comment) {

        return ContentSanitizer.sanitize(ContentKind.HTML, comment);
    
    }

    /**
         * 删除流程时是否保留业务数据：仅新增数据已入库（CREATED 渠道）且开始节点显式关闭
         * 「同步删除业务数据」时保留并发取消事件；缺省/null/true 与其它渠道一律维持原有行为
         *
         * @param startProps 开始节点属性（可为null）
         * @param channel    删除渠道
         * @return true=保留业务行（跳过删行与附件清理）
         */
    static boolean keepsBizDataOnCancel(FlowNodeProps.Start startProps, IBizDataService.CancelChannel channel) {

        return IBizDataService.CancelChannel.CREATED == channel
                && startProps != null && Boolean.FALSE.equals(startProps.getDeleteDataOnCancel());
    
    }

    /**
         * 当前状态是否允许删除实例（与前端按钮显隐同源）：草稿态排除 never，退回态仅 always 放行
         *
         * @param policy 删除策略（非法值按退回后不可删处理）
         * @param state  实例状态
         * @return true=允许删除
         */
    static boolean canCancelInstance(String policy, String state) {

        var normalized = FlowConst.normalizeDeletePolicy(policy);
        if (FlowConst.STATE_DRAFT.equals(state)) {
            return !FlowConst.DELETE_POLICY_NEVER.equals(normalized);
        }
        return FlowConst.STATE_REJECTED.equals(state) && FlowConst.DELETE_POLICY_ALWAYS.equals(normalized);
    
    }

    /**
         * 是否仍停靠在发起节点待提交（hold 发起模式的一次性取消窗口）：
         * 节点为开始节点且其节点执行记录仍为运行态；一旦提交推进，开始节点记录即被办结
         *
         * @param node         任务对应节点定义
         * @param nodeInstance 节点执行记录
         * @return true=仍在发起节点待提交
         */
    static boolean isPendingStart(FlowNode node, SysFlowNodeInstanceEntity nodeInstance) {

        return node != null && nodeInstance != null
                && FlowNodeRegistry.isStartType(node.getType())
                && FlowConst.NODE_RUNNING.equals(nodeInstance.getState());
    
    }

    /**
         * 删除被拒时的提示文案（区分「全局禁删」与「退回后禁删」两种原因）
         *
         * @param policy 删除策略
         * @return 提示文案
         */
    static String deleteDeniedMessage(String policy) {

        return FlowConst.DELETE_POLICY_NEVER.equals(FlowConst.normalizeDeletePolicy(policy))
                ? "该流程不允许删除（开始节点配置为任何情况都不可删除）"
                : "流程已退回，当前配置不允许删除（如需删除请联系管理员）";
    
    }

    /**
         * 由候选目标与入参确定本次退回的目标节点：入参须命中候选；未传时要求候选唯一（超时自动退回不猜目标）
         *
         * @param targets           候选目标列表
         * @param requestedTargetId 前端提交的目标节点ID（可空）
         * @return 目标节点ID
         */
    static String pickRejectTarget(List<FlowRejectTargetDTO> targets, String requestedTargetId) {

        AssertUtils.isTrue(ListUtils.isNotEmpty(targets), "未配置退回目标");
        if (StringUtils.isNotEmpty(requestedTargetId)) {
            var hit = targets.stream()
                    .filter(t -> requestedTargetId.equals(t.getNodeId()))
                    .findFirst().orElse(null);
            AssertUtils.notNull(hit, "退回目标不在可选范围内");
            return hit.getNodeId();
        }
        //超时自动退回不传目标：设计器已限定该场景只能配置唯一目标，出现多个说明配置非法，不猜目标
        AssertUtils.isTrue(targets.size() == 1, "存在多个退回目标，请选择退回目标");
        return targets.getFirst().getNodeId();
    
    }

    /**
         * 按节点驳回策略计算退回候选目标（纯函数）：按策略顺序收集、按节点去重，
         * 只保留定义中存在的人工节点与开始节点
         *
         * @param def           流程定义
         * @param currentNodeId 当前人工节点ID
         * @param rawStrategies 节点配置的驳回策略（null/空按 prev 处理）
         * @param prevNodeId    prev 策略命中的前驱节点ID（调用方按执行记录解析；null=回落开始节点）
         * @return 候选目标列表（无可选目标时为空列表）
         */
    static List<FlowRejectTargetDTO> computeRejectTargets(FlowDefinition def, String currentNodeId,
                                                          List<String> rawStrategies, String prevNodeId) {

        var startNode = def.getStartNode();
        var targets = new ArrayList<FlowRejectTargetDTO>();
        var seen = new HashSet<String>();
        var edges = def.getEdges() == null ? List.<FlowEdge>of() : def.getEdges();
        for (var strategy : FlowStaticSupport.normalizeRejectStrategies(rawStrategies)) {
            switch (strategy) {
                case "initiator" -> FlowStaticSupport.addRejectTarget(targets, seen, def,
                        startNode == null ? null : startNode.getId(), "initiator");
                case "specified" -> {
                    //指定节点：目标由本节点连出的驳回线决定（退回本身不经连线，但候选来自驳回线）
                    for (var edge : edges) {
                        if (Boolean.TRUE.equals(edge.getIsReject()) && currentNodeId.equals(edge.getSourceNodeId())) {
                            FlowStaticSupport.addRejectTarget(targets, seen, def, edge.getTargetNodeId(), "specified");
                        }
                    }
                }
                default -> FlowStaticSupport.addRejectTarget(targets, seen, def,
                        prevNodeId != null ? prevNodeId : (startNode == null ? null : startNode.getId()), "prev");
            }
        }
        return targets;
    
    }

    /**
         * 归一化节点驳回策略：null/空（含全为空白项）按 prev 处理，剔除空项并按定义顺序去重
         *
         * @param rawStrategies 节点配置的驳回策略（可空）
         * @return 策略列表（至少包含一项）
         */
    static List<String> normalizeRejectStrategies(List<String> rawStrategies) {

        if (ListUtils.isEmpty(rawStrategies)) {
            return List.of("prev");
        }
        var strategies = rawStrategies.stream().filter(StringUtils::isNotEmpty).distinct().toList();
        return strategies.isEmpty() ? List.of("prev") : strategies;
    
    }

    /**
         * 加入候选目标：须为定义中存在的节点且类型为人工或开始，按节点ID去重
         *
         * @param targets 候选列表（追加）
         * @param seen    已加入的节点ID
         * @param def     流程定义
         * @param nodeId  目标节点ID（可空）
         * @param kind    命中来源
         */
    static void addRejectTarget(List<FlowRejectTargetDTO> targets, Set<String> seen, FlowDefinition def,
                                        String nodeId, String kind) {

        if (StringUtils.isEmpty(nodeId)) {
            return;
        }
        var node = def.getNode(nodeId);
        if (node == null) {
            return;
        }
        if (!FlowNodeRegistry.isFormEditableType(node.getType())) {
            return;
        }
        if (!seen.add(nodeId)) {
            return;
        }
        targets.add(new FlowRejectTargetDTO(nodeId, node.getName(), kind));
    
    }

    /**
         * 从执行记录（须已按倒序传入）取最近的前驱人工/开始节点：跳过当前节点自身与非人工/开始节点，
         * 且候选须在流程图上沿正向连线可达当前节点。
         * 退回本身不经连线，被退回节点的重执行记录会让“把令牌退过来的节点”（当前节点的下游）在时间上更近，
         * 不做可达性过滤就会把下游误判为上一节点——两个都配置超时自动退回的节点会互相退回形成死循环
         *
         * @param def           流程定义
         * @param currentNodeId 当前节点ID（可为null=不做可达性过滤）
         * @param history       该实例的历史节点执行记录（倒序）
         * @return 最近的前驱人工/开始节点ID；找不到返回null
         */
    static String firstReachablePrev(FlowDefinition def, String currentNodeId, List<SysFlowNodeInstanceEntity> history) {

        if (ListUtils.isEmpty(history)) {
            return null;
        }
        for (var record : history) {
            if (currentNodeId != null && currentNodeId.equals(record.getNodeId())) {
                continue;
            }
            if (!FlowNodeRegistry.isFormEditableType(record.getNodeType())) {
                continue;
            }
            if (currentNodeId != null && !FlowStaticSupport.canReach(def, record.getNodeId(), currentNodeId)) {
                continue;
            }
            return record.getNodeId();
        }
        return null;
    
    }

    /**
         * 判断 fromNodeId 沿正向连线（不含驳回展示线）是否可达 toNodeId，同节点视为不可达
         *
         * @param def        流程定义
         * @param fromNodeId 起点节点ID
         * @param toNodeId   终点节点ID
         * @return true=可达
         */
    static boolean canReach(FlowDefinition def, String fromNodeId, String toNodeId) {

        if (def == null || StringUtils.isEmpty(fromNodeId) || StringUtils.isEmpty(toNodeId)
                || fromNodeId.equals(toNodeId)) {
            return false;
        }
        var visited = new HashSet<String>();
        var queue = new ArrayDeque<String>();
        queue.add(fromNodeId);
        visited.add(fromNodeId);
        while (!queue.isEmpty()) {
            for (var edge : def.outEdges(queue.poll())) {
                var next = edge.getTargetNodeId();
                if (toNodeId.equals(next)) {
                    return true;
                }
                if (visited.add(next)) {
                    queue.add(next);
                }
            }
        }
        return false;
    
    }

    /**
         * 提交记录动作判定：草稿首次提交与 hold 发起（令牌停在开始节点）的首次提交都记「提交」，
         * 只有退回/强制跳转回起点生成的重提交待办才记「重新提交」（纯函数，便于单测）
         *
         * @param draft    实例是否仍为草稿
         * @param taskKind 待办类型
         * @return 记录表动作（submit_first / submit）
         */
    static String submitAction(boolean draft, String taskKind) {

        return draft || !FlowConst.KIND_RESUBMIT.equals(taskKind)
                ? FlowConst.ACTION_SUBMIT_FIRST : FlowConst.ACTION_SUBMIT;
    
    }

    /**
         * 推进深度守卫：单次调用栈超过上限视为纯自动节点环路（纯函数，便于单测）
         *
         * @param depth 当前递归深度（从1开始）
         */
    static void assertAdvanceDepth(int depth) {

        if (depth > FlowConst.FLOW_MAX_ADVANCE_HOPS) {
            throw new BusinessException("流程推进超过" + FlowConst.FLOW_MAX_ADVANCE_HOPS
                    + "跳，疑似存在环路，请检查条件节点分支与默认分支配置");
        }
    
    }

    /**
         * 条件节点选边：按分支顺序对求值上下文求值（表达式经安全校验后按 SnEL 求值），命中即取该分支边ID；
         * 全不中回落默认边ID（可为null）。上下文 = 数据行字段平铺 + data（整行）+ 流程变量命名空间；
         * 办结推进与提交前探测共用
         *
         * @param props    条件节点属性（不为null）
         * @param row      业务数据行（字段平铺；可为空映射）
         * @param flowVars 流程变量命名空间（可为null=不注入）
         * @param nodeName 节点名称（校验/异常定位用）
         * @param lenient  宽松模式：单个分支表达式校验/执行异常时跳过该分支而非抛错（探测期使用）
         * @return 命中边ID；全不中且未配置默认边时返回null
         */
    static String resolveConditionEdge(FlowNodeProps.Condition props, Map<String, Object> row,
                                       Map<String, Object> flowVars, String nodeName, boolean lenient) {

        var evalCtx = new HashMap<String, Object>(row);
        evalCtx.put("data", row);
        if (flowVars != null) {
            for (var entry : flowVars.entrySet()) {
                //业务字段与命名空间同名时业务字段优先，避免存量表达式语义被流程变量改写
                if (row.containsKey(entry.getKey())) {
                    log.warn("[flow]条件节点[{}]的业务字段与流程变量[{}]同名，本次不注入该命名空间（业务字段优先）",
                            nodeName, entry.getKey());
                    continue;
                }
                evalCtx.put(entry.getKey(), entry.getValue());
            }
        }
        String hitEdgeId = null;
        if (ListUtils.isNotEmpty(props.getConditions())) {
            for (var branch : props.getConditions()) {
                if (branch == null || StringUtils.isEmpty(branch.getExpression())) {
                    continue;
                }
                String location = "条件节点[" + nodeName + "]分支[" + branch.getLabel() + "]";
                try {
                    ConditionExprValidator.assertValid(branch.getExpression(), location);
                } catch (RuntimeException e) {
                    if (!lenient) {
                        throw e;
                    }
                    log.debug("[flow]{}表达式校验失败，探测跳过该分支：{}", location, e.getMessage());
                    continue;
                }
                Object result;
                try {
                    result = SnEL.eval(branch.getExpression(), evalCtx);
                } catch (Exception e) {
                    if (lenient) {
                        log.debug("[flow]{}表达式执行异常，探测跳过该分支：{}", location, e.getMessage());
                        continue;
                    }
                    throw new ArgumentException(location + "表达式执行异常: " + e.getMessage());
                }
                if (FlowStaticSupport.isConditionHit(result)) {
                    hitEdgeId = branch.getEdgeId();
                    break;
                }
            }
        }
        return hitEdgeId != null ? hitEdgeId : props.getDefaultEdgeId();
    
    }

    /**
         * 判定条件表达式求值结果是否命中：布尔 true 与字符串 "true"（忽略大小写）均视为命中
         *
         * @param result 表达式求值结果
         * @return true=命中该分支
         */
    static boolean isConditionHit(Object result) {

        return Boolean.TRUE.equals(result) || "true".equalsIgnoreCase(String.valueOf(result));
    
    }

    /**
         * 构造子流程触发失败文案（限500字，留痕操作流水）
         *
         * @param cause 异常
         * @return 失败文案
         */
    static String failureComment(Exception cause) {

        var reason = cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
        var comment = "子流程触发失败，已回退：" + reason;
        return comment.length() > 500 ? comment.substring(0, 500) : comment;
    
    }

    /**
         * 解析父侧子流程节点属性（不可联动场景返回null：节点缺失、未配置、异步模式）
         *
         * @param parentDef 父流程定义
         * @param nodeId    子流程节点ID
         * @return 节点属性；不可联动时返回null
         */
    static FlowNodeProps.Subprocess syncSubprocessPropsOf(FlowDefinition parentDef, String nodeId) {

        var subNode = parentDef.getNode(nodeId);
        if (subNode == null) {
            return null;
        }
        var props = FlowNodeProps.convert(subNode.getProperties(), FlowNodeProps.Subprocess.class);
        if (props == null || FlowConst.SUBPROCESS_MODE_ASYNC.equals(props.getMode())) {
            return null;
        }
        return props;
    
    }

    static boolean judgeCompletion(FlowNodeProps.Manual props, long total, long approved) {

        var mode = props == null || StringUtils.isEmpty(props.getApprovalMode())
                ? FlowConst.APPROVAL_OR : props.getApprovalMode();
        var cond = props == null ? null : props.getCompletionCondition();
        if (cond != null && "count".equals(cond.getType()) && cond.getValue() != null) {
            return approved >= cond.getValue();
        }
        if (cond != null && "percent".equals(cond.getType()) && cond.getValue() != null) {
            //交叉相乘避免整数除法截断（如1/3=33%，配置34%时原式误判为达成）
            return total > 0 && approved * 100L >= (long) cond.getValue() * total;
        }
        if (FlowConst.APPROVAL_AND.equals(mode)) {
            return approved >= total;
        }
        return approved >= 1;
    
    }

    /**
         * 明细行合并：以基准行（按 id 索引）为底，提交行覆盖同名字段；提交中不存在的旧行视为删除，不参与校验
         *
         * @param oldRows 基准明细行
         * @param newRows 提交明细行
         * @return 合并后的明细行
         */
    static List<Map<String, Object>> mergeRows(List<?> oldRows, List<?> newRows) {

        var byId = new HashMap<Long, Map<String, Object>>();
        for (var item : oldRows) {
            if (item instanceof Map<?, ?> map) {
                var row = FlowStaticSupport.toRowMap(map);
                var id = FlowStaticSupport.toRowId(row.get(ROW_ID_KEY));
                if (id != null) {
                    byId.put(id, row);
                }
            }
        }
        var result = new ArrayList<Map<String, Object>>(newRows.size());
        for (var item : newRows) {
            if (!(item instanceof Map<?, ?> map)) {
                continue;
            }
            var row = FlowStaticSupport.toRowMap(map);
            var id = FlowStaticSupport.toRowId(row.get(ROW_ID_KEY));
            var base = id == null ? null : byId.get(id);
            var mergedRow = base == null ? new LinkedHashMap<String, Object>() : new LinkedHashMap<>(base);
            mergedRow.putAll(row);
            result.add(mergedRow);
        }
        return result;
    
    }

    /**
         * 任意 Map 转字符串键 Map
         *
         * @param map 原 Map
         * @return 字符串键副本
         */
    static Map<String, Object> toRowMap(Map<?, ?> map) {

        var row = new LinkedHashMap<String, Object>(map.size());
        map.forEach((k, v) -> row.put(String.valueOf(k), v));
        return row;
    
    }

    /**
         * 明细行 ID 归一
         *
         * @param value 原始值
         * @return Long 值；无法解析返回 null
         */
    static Long toRowId(Object value) {

        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Long.valueOf(text.trim());
            } catch (RuntimeException ignored) {
                return null;
            }
        }
        return null;
    
    }

    /**
         * 构造批量取消事件：每个取消前仍为待办的任务一条，租户取任务所属实例；实例查不到时
         * 回退当前上下文租户（仅在该情况取值，避免无容器场景提前触发租户工具类初始化）
         *
         * @param cancelled  取消前仍为待办的任务快照
         * @param compIdMap  实例ID → 租户ID
         * @param operatorId 操作人ID（系统动作为null）
         * @return 取消事件列表
         */
    static List<FlowTaskEvent> buildCancelEvents(List<SysFlowTaskEntity> cancelled,
                                                 Map<Long, Long> compIdMap, Long operatorId) {

        var events = new ArrayList<FlowTaskEvent>(cancelled.size());
        for (var task : cancelled) {
            var compId = compIdMap.get(task.getInstanceId());
            if (compId == null) {
                compId = AuthSupport.getCompId();
            }
            events.add(new FlowTaskEvent(BusinessType.UPDATE, FlowConst.ACTION_CANCEL,
                    task.getInstanceId(), task.getId(), task.getNodeName(), task.getAssigneeId(),
                    operatorId, compId));
        }
        return events;
    
    }
}

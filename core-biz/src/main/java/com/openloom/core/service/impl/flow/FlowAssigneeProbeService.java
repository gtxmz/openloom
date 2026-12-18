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
 * {@code FlowEngineService} 拆分协作类：Probe 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class FlowAssigneeProbeService extends BaseService<SysFlowInstanceEntity, SysFlowInstanceEntityProxy> {

    @Inject
    private FlowContextSupport contextService;
    @Inject
    private FlowTokenService tokenService;
    @Inject
    private FlowAssigneeResolver assigneeResolver;
    @Inject
    private IBizDataService bizDataService;
    @Inject
    private IBizDesignService bizDesignService;
    @Inject
    private FlowOrgRefResolver orgRefResolver;

    List<FlowPrevAssigneeDTO> probePrevAssignees(FlowProbeDTO dto) {

        try {
            return doProbePrevAssignees(dto);
        } catch (Exception e) {
            //探测只读、失败不打断提交：真正到达时无预置按节点空匹配策略处理
            log.warn("[flow]下一节点待指定处理人探测失败，按无候选处理：{}", e.getMessage(), e);
            return List.of();
        }
    
    }

    /**
         * 探测实现：先按「本节点办结后是否放行」判定（会签未完成不探测），放行则从本节点前向模拟推进；
         * 条件求值行 = 当前数据行（含编辑暂存/库行）合并本次提交数据
         *
         * @param dto 探测入参（taskId 模式或 workflowId 模式）
         * @return 待指定处理人的人工节点列表（无则空列表）
         */
    List<FlowPrevAssigneeDTO> doProbePrevAssignees(FlowProbeDTO dto) {

        FlowDefinition def;
        FlowNode fromNode;
        var row = new LinkedHashMap<String, Object>();
        //taskId 模式有实例与动作人，注入真实流程变量；workflowId 模式（发起前探测）无上下文，宽松跳过表达式异常
        Map<String, Object> flowVars = null;
        var lenient = true;
        if (dto.getTaskId() != null) {
            //发起草稿提交（实例仍为 DRAFT）同样是合法推进动作：探测只读且已校验任务待办与归属，放行 DRAFT
            var op = contextService.loadOpCtx(dto.getTaskId(), dto.getInstanceId(), true, null, true);
            var instance = op.flow().instance();
            def = op.flow().def();
            fromNode = op.node();
            flowVars = tokenService.buildConditionVars(instance, op.task().getAssigneeId());
            lenient = false;
            var formData = bizDataService.readInstanceFormData(instance.getModelId(), instance.getDataId(),
                    instance.getId()).data();
            if (formData != null) {
                row.putAll(formData);
            }
            if (contextService.registry().get(fromNode.getType()).manualNode()) {
                //人工节点：本任务办结后按完成条件判定是否放行（会签未完成/加签在途不探测）
                var nodeTasks = db.queryable(SysFlowTaskEntity.class)
                        .where(t -> t.nodeInstanceId().eq(op.task().getNodeInstanceId()))
                        .toList();
                long total = nodeTasks.stream()
                        .filter(t -> FlowConst.TASK_PENDING.equals(t.getState()) || FlowConst.TASK_DONE.equals(t.getState()))
                        .count();
                long approved = nodeTasks.stream().filter(t -> FlowConst.TASK_DONE.equals(t.getState())).count();
                if (!FlowStaticSupport.judgeCompletion(op.manualProps(), total, approved + 1)) {
                    return List.of();
                }
            }
        } else {
            AssertUtils.notNull(dto.getWorkflowId(), "任务ID与工作流ID至少传一个");
            var workflow = bizDesignService.getWorkflowById(dto.getWorkflowId());
            AssertUtils.notNull(workflow, "工作流不存在");
            var versionJson = contextService.versionDefinitionJson(dto.getWorkflowId(), workflow.getVersion());
            AssertUtils.notNull(versionJson, "工作流版本定义不存在");
            def = JsonUtils.deserialize(versionJson, FlowDefinition.class);
            AssertUtils.notNull(def, "流程定义解析失败");
            fromNode = def.getStartNode();
            AssertUtils.notNull(fromNode, "流程定义缺少开始节点");
            //编辑流程提交：以现业务行为条件求值基线（运行时条件评估走暂存行合并后的全量形态，此处近似一致）
            if (dto.getModelId() != null && dto.getDataId() != null) {
                var dataRow = bizDataService.readDataRow(dto.getModelId(), dto.getDataId());
                if (dataRow != null) {
                    row.putAll(dataRow);
                }
            }
            //发起/编辑/删除提交前探测无实例上下文：以当前提交人作为动作人与发起人口径注入，供条件分支预判选人路径
            var submitter = assigneeResolver.conditionProfile(AuthSupport.getLoginIdNotNull());
            flowVars = FlowConditionVars.of(null, submitter, submitter);
        }
        if (dto.getData() != null) {
            row.putAll(dto.getData());
        }
        var result = new ArrayList<FlowPrevAssigneeDTO>();
        var edges = def.outEdges(fromNode.getId());
        if (ListUtils.isNotEmpty(edges)) {
            probeAdvance(def, edges.getFirst().getTargetNodeId(), row, flowVars, lenient, result, 0);
        }
        //并行分支汇聚到同一节点时按节点ID去重（保留首个）
        var deduped = new LinkedHashMap<String, FlowPrevAssigneeDTO>();
        result.forEach(item -> deduped.putIfAbsent(item.getNodeId(), item));
        var unique = new ArrayList<>(deduped.values());
        //开关开启的节点补充范围明细名称，供选人弹窗列出具体角色/岗位/部门
        fillScopeLabels(unique);
        return unique;
    
    }

    /**
         * 模拟令牌在指定节点上推进（与真实推进同口径：出边取首条、条件按 SnEL 选边、并行全分支）：
         * 人工节点 assigneeType=prev 收集后停止该路径，其余人工节点停止；
         * 等待事件/子流程/聚合/结束/作废节点停止（不可预测处不探测）
         *
         * @param def      流程定义
         * @param nodeId   当前节点ID（模拟令牌所在节点，可为null）
         * @param row      条件求值数据行（字段平铺）
         * @param flowVars 流程变量命名空间（可为null）
         * @param lenient  宽松模式：条件表达式异常/变量缺失时跳过该分支而非终止探测
         * @param result   收集结果
         * @param hops     已推进跳数（异常定义环路保护）
         */
    void probeAdvance(FlowDefinition def, String nodeId, Map<String, Object> row,
                              Map<String, Object> flowVars, boolean lenient,
                              List<FlowPrevAssigneeDTO> result, int hops) {

        if (nodeId == null) {
            return;
        }
        if (hops > 200) {
            log.warn("[flow]下一节点处理人探测推进超过200跳，疑似流程定义存在环路，停止探测");
            return;
        }
        var node = def.getNode(nodeId);
        if (node == null) {
            return;
        }
        contextService.registry().get(node.getType()).probe(new FlowProbeContext(this, def, node, row, flowVars, lenient,
                result, hops));
    
    }

    /**
         * 把人员范围配置的业务编码解析为当前环境的组织ID（供选人弹窗过滤；失效编码忽略）
         *
         * @param scope 人员范围配置（编码形式，不为null且至少配置一组）
         * @return 解析后的范围（ID形式）
         */
    FlowPrevAssigneeDTO.Scope resolveScopeIds(FlowNodeProps.PrevAssigneeScope scope) {

        var result = new FlowPrevAssigneeDTO.Scope();
        var roleCodes = scope.getRoleCodes();
        if (ListUtils.isNotEmpty(roleCodes)) {
            result.setRoleIds(orgRefResolver.roleIds(roleCodes).stream().map(String::valueOf).toList());
        }
        var postCodes = scope.getPostCodes();
        if (ListUtils.isNotEmpty(postCodes)) {
            result.setPostIds(orgRefResolver.postIds(postCodes).stream().map(String::valueOf).toList());
        }
        var deptCodes = scope.getDeptCodes();
        if (ListUtils.isNotEmpty(deptCodes)) {
            result.setDeptIds(orgRefResolver.deptIds(deptCodes).stream().map(String::valueOf).toList());
        }
        return result;
    
    }

    /**
         * 补充人员范围明细名称（仅 prevScopeTip 开启的节点）：把范围解析出的角色/岗位/部门ID解析为名称，
         * 供选人弹窗列出具体限制；解析失败只丢明细（前端回落通用范围提示），不影响探测结果
         *
         * @param items 探测结果（就地填充，可为空）
         */
    void fillScopeLabels(List<FlowPrevAssigneeDTO> items) {

        for (var item : items) {
            var scope = item.getScope();
            if (!Boolean.TRUE.equals(item.getPrevScopeTip()) || scope == null) {
                continue;
            }
            try {
                item.setScopeRoleNames(roleNames(scope.getRoleIds()));
                item.setScopePostNames(postNames(scope.getPostIds()));
                item.setScopeDeptNames(deptNames(scope.getDeptIds()));
            } catch (Exception e) {
                log.warn("[flow]节点[{}]人员范围明细解析失败，仅展示通用范围提示：{}", item.getNodeName(), e.getMessage());
            }
        }
    
    }

    /**
         * 角色ID→名称（按配置顺序，已失效ID跳过）
         *
         * @param ids 角色ID列表（可为null/空）
         * @return 角色名称列表（无有效ID时为空列表）
         */
    List<String> roleNames(List<String> ids) {

        var longIds = toLongIds(ids);
        if (longIds.isEmpty()) {
            return List.of();
        }
        return orderedNames(ids, db.queryable(SysRoleEntity.class).where(r -> r.id().in(longIds)).toList().stream()
                .filter(e -> StringUtils.isNotEmpty(e.getName()))
                .collect(Collectors.toMap(SysRoleEntity::getId, SysRoleEntity::getName, (a, b) -> a)));
    
    }

    /**
         * 岗位ID→名称（按配置顺序，已失效ID跳过）
         *
         * @param ids 岗位ID列表（可为null/空）
         * @return 岗位名称列表（无有效ID时为空列表）
         */
    List<String> postNames(List<String> ids) {

        var longIds = toLongIds(ids);
        if (longIds.isEmpty()) {
            return List.of();
        }
        return orderedNames(ids, db.queryable(SysPostEntity.class).where(p -> p.id().in(longIds)).toList().stream()
                .filter(e -> StringUtils.isNotEmpty(e.getName()))
                .collect(Collectors.toMap(SysPostEntity::getId, SysPostEntity::getName, (a, b) -> a)));
    
    }

    /**
         * 部门ID→名称（按配置顺序，已失效ID跳过）
         *
         * @param ids 部门ID列表（可为null/空）
         * @return 部门名称列表（无有效ID时为空列表）
         */
    List<String> deptNames(List<String> ids) {

        var longIds = toLongIds(ids);
        if (longIds.isEmpty()) {
            return List.of();
        }
        return orderedNames(ids, db.queryable(SysDeptEntity.class).where(d -> d.id().in(longIds)).toList().stream()
                .filter(e -> StringUtils.isNotEmpty(e.getName()))
                .collect(Collectors.toMap(SysDeptEntity::getId, SysDeptEntity::getName, (a, b) -> a)));
    
    }

    /**
         * 按原始ID顺序取出名称（保持设计器配置顺序，查不到的ID跳过）
         *
         * @param ids      原始ID列表（字符串形式）
         * @param nameById ID→名称映射
         * @return 名称列表（可为空列表）
         */
    List<String> orderedNames(List<String> ids, Map<Long, String> nameById) {

        var names = new ArrayList<String>();
        for (var id : ids) {
            try {
                var name = nameById.get(Long.valueOf(id.trim()));
                if (StringUtils.isNotEmpty(name)) {
                    names.add(name);
                }
            } catch (RuntimeException ignored) {
                //非法ID跳过（正常由设计器保证合法）
            }
        }
        return names;
    
    }

    /**
         * 字符串ID列表转为Long列表（非法项跳过）
         *
         * @param ids 字符串ID列表（可为null/空）
         * @return Long ID列表（无有效项时为空列表）
         */
    List<Long> toLongIds(List<String> ids) {

        var result = new ArrayList<Long>();
        if (ListUtils.isEmpty(ids)) {
            return result;
        }
        for (var id : ids) {
            try {
                result.add(Long.valueOf(id.trim()));
            } catch (RuntimeException ignored) {
                //非法ID跳过（正常由设计器保证合法）
            }
        }
        return result;
    
    }

    /**
         * 取节点第一条正向出边的目标节点ID
         *
         * @param def  流程定义
         * @param node 节点
         * @return 目标节点ID；无出边返回null
         */
    String firstEdgeTarget(FlowDefinition def, FlowNode node) {

        var edges = def.outEdges(node.getId());
        return ListUtils.isEmpty(edges) ? null : edges.getFirst().getTargetNodeId();
    
    }
}

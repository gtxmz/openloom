package com.openloom.core.service.impl.flow;

import com.easy.query.core.api.pagination.DefaultPageResult;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.func.def.enums.OrderByModeEnum;
import com.easy.query.core.proxy.sql.GroupKeys;
import com.easy.query.core.proxy.sql.Select;
import com.openloom.common.exception.NotAllowedException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizData.SysBizDataDeleteEntity;
import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;
import com.openloom.core.domain.bizDesign.SysBizDataModelEntity;
import com.openloom.core.domain.bizDesign.SysBizViewEntity;
import com.openloom.core.domain.bizDesign.SysBizWorkflowEntity;
import com.openloom.core.domain.bizModule.SysBizModuleEntity;
import com.openloom.core.domain.bizModule.SysBusinessEntity;
import com.openloom.core.domain.dept.SysDeptEntity;
import com.openloom.core.domain.flow.BizDataChangeDiff;
import com.openloom.core.domain.flow.FlowAdminTaskPageQuery;
import com.openloom.core.domain.flow.FlowCcListDTO;
import com.openloom.core.domain.flow.FlowCcPageQuery;
import com.openloom.core.domain.flow.FlowChildInstanceDTO;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.FlowDataChangeDTO;
import com.openloom.core.domain.flow.FlowDataChangePageQuery;
import com.openloom.core.domain.flow.FlowFormDataDTO;
import com.openloom.core.domain.flow.FlowInstanceAnchor;
import com.openloom.core.domain.flow.FlowInstanceListDTO;
import com.openloom.core.domain.flow.FlowInstancePageQuery;
import com.openloom.core.domain.flow.FlowInstanceStatusDTO;
import com.openloom.core.domain.flow.FlowInstanceSummaryDTO;
import com.openloom.core.domain.flow.FlowNodeOperatorDTO;
import com.openloom.core.domain.flow.FlowNodeStatusDTO;
import com.openloom.core.domain.flow.FlowPendingTaskDTO;
import com.openloom.core.domain.flow.FlowProgressDTO;
import com.openloom.core.domain.flow.FlowRecordDTO;
import com.openloom.core.domain.flow.FlowRecordPageQuery;
import com.openloom.core.domain.flow.FlowTaskListDTO;
import com.openloom.core.domain.flow.FlowTaskPageQuery;
import com.openloom.core.domain.flow.FlowWorkflowOptionDTO;
import com.openloom.core.domain.flow.SysFlowCcEntity;
import com.openloom.core.domain.flow.SysBizDataChangeLogEntity;
import com.openloom.core.domain.flow.SysFlowInstanceEntity;
import com.openloom.core.domain.flow.SysFlowNodeInstanceEntity;
import com.openloom.core.domain.flow.SysFlowRecordEntity;
import com.openloom.core.domain.flow.SysFlowTaskEntity;
import com.openloom.core.domain.flow.SysFlowTokenEntity;
import com.openloom.core.domain.flow.definition.FlowDefinition;
import com.openloom.core.domain.flow.definition.FlowNode;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.domain.flow.proxy.SysFlowInstanceEntityProxy;
import com.openloom.core.domain.flow.proxy.SysFlowRecordEntityProxy;
import com.openloom.core.domain.post.SysPostDeptEntity;
import com.openloom.core.domain.post.SysPostEntity;
import com.openloom.core.domain.user.SysAdminDTO;
import com.openloom.core.domain.user.SysAdminEntity;
import com.openloom.core.domain.user.SysUserPostEntity;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.bizDesign.IBizDesignService;
import com.openloom.core.service.perm.IFieldPermService;
import com.openloom.core.service.flow.IFlowDraftService;
import com.openloom.core.service.flow.IFlowEngineService;
import com.openloom.core.service.flow.IFlowQueryService;
import com.openloom.core.service.notice.INoticeService;
import com.openloom.core.service.perm.IPermService;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.service.impl.auth.AuthSupport;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import com.openloom.core.service.impl.bizData.BizChangeLogStore;
import com.openloom.core.service.impl.bizData.BizDataService;
import com.openloom.core.service.impl.bizDesign.BizModelMetaService;
import com.openloom.core.service.impl.perm.FieldPermService;

/**
 * 工作流查询服务实现：待办/实例分页、流程表单页数据、进度、意见、代码任务管理。
 * 进度节点状态对齐前端 FlowInstanceStatus（completed/active/skipped，未到达不返回由前端置灰）。
 */
@Component
@Valid
@XSlf4j
public class FlowQueryService extends BaseService<SysFlowInstanceEntity, SysFlowInstanceEntityProxy> implements IFlowQueryService {
    @Inject
    private IBizDataService bizDataService;
    @Inject
    private IBizDesignService bizDesignService;
    @Inject
    private IUserService userService;
    @Inject
    private IFlowEngineService flowEngineService;
    @Inject
    private IFlowDraftService flowDraftService;
    @Inject
    private IFieldPermService fieldPermService;
    @Inject
    private IPermService permService;
    @Inject
    private BizChangeLogStore changeLogStore;
    @Inject
    private BizModelMetaService modelMetaService;
    @Inject
    private INoticeService noticeService;

    /**
     * 操作动作中文标签（意见时间线展示用）
     */
    private static final Map<String, String> ACTION_LABELS = Map.ofEntries(
            Map.entry(FlowConst.ACTION_START, "发起"),
            Map.entry(FlowConst.ACTION_SUBMIT, "重新提交"),
            Map.entry(FlowConst.ACTION_SUBMIT_FIRST, "提交"),
            Map.entry(FlowConst.ACTION_APPROVE, "批准"),
            Map.entry(FlowConst.ACTION_REJECT, "退回"),
            Map.entry(FlowConst.ACTION_TRANSFER, "转办"),
            Map.entry(FlowConst.ACTION_ADD_SIGN, "加签"),
            Map.entry(FlowConst.ACTION_CC, "抄送"),
            Map.entry(FlowConst.ACTION_SAVE, "保存"),
            Map.entry(FlowConst.ACTION_VOID, "作废"),
            Map.entry(FlowConst.ACTION_AUTO_PASS, "超时自动通过"),
            Map.entry(FlowConst.ACTION_AUTO_REJECT, "超时自动退回"),
            Map.entry(FlowConst.ACTION_SKIP, "自动跳过"),
            Map.entry(FlowConst.ACTION_FAIL, "异常终止"),
            Map.entry(FlowConst.ACTION_FORCE_JUMP, "强制跳转"),
            Map.entry(FlowConst.ACTION_FORCE_END, "强制结束"),
            Map.entry(FlowConst.ACTION_TRIGGER_EVENT, "触发事件"),
            Map.entry(FlowConst.ACTION_LEVEL_ASCEND, "转交上级"),
            Map.entry(FlowConst.ACTION_LEVEL_CHAIN_END, "逐级结束"));
    private static final String DEVICE_MOBILE = "mobile";
    /**
     * 生效定义Map形态的进程内缓存（key=实例ID+定义版本），及其条数上限：达到上限整体清空，避免长期运行无界增长
     */
    private static final int DEFINITION_MAP_CACHE_LIMIT = 100;
    private static final Map<String, Map<String, Object>> DEFINITION_MAP_CACHE = new ConcurrentHashMap<>();
    /**
     * 接收人姓名解析失败时的占位名（保证targetNames与targetIds等长，避免前端按下标配对错位）
     */
    private static final String UNKNOWN_USER_NAME = "未知用户";
    /**
     * 管理员干预动作（强制跳转/强制结束）：「是否干预过」标记与干预筛选共用这一份口径，两处不一致会导致筛选结果与列表标记互相矛盾
     */
    private static final List<String> INTERVENE_ACTIONS = List.of(FlowConst.ACTION_FORCE_JUMP, FlowConst.ACTION_FORCE_END);
    /**
     * 管理员转办的记录标记：管理员转办与普通转办同为 action=transfer，仅记录 extra 里带 admin=true；
     * 全仓只有管理员转办会写 admin 键，故与 transfer 动作共同构成干预口径（不依赖键值间空格）
     */
    private static final String ADMIN_TRANSFER_EXTRA_MARK = "%\"admin\"%";

    // ==================== 分页 ====================

    /**
     * 日期范围归一（yyyy-MM-dd 两元素闭区间）：起始日 00:00 含、结束日次日 00:00 不含
     *
     * @param range 日期范围（起、止）
     * @return 查询边界数组 [起, 止)；参数缺失/不完整/非法时为 null（调用方按不限处理）
     */
    private static LocalDateTime[] dayRange(List<LocalDate> range) {
        if (range == null || range.size() != 2 || range.get(0) == null || range.get(1) == null) {
            return null;
        }
        return new LocalDateTime[]{range.get(0).atStartOfDay(), range.get(1).plusDays(1).atStartOfDay()};
    }

    @Override
    public EasyPageResult<FlowTaskListDTO> taskPage(FlowTaskPageQuery query) {
        var userId = AuthSupport.getLoginIdNotNull();
        var state = StringUtils.isEmpty(query.getState()) ? FlowConst.TASK_PENDING : query.getState();
        var queryable = db.queryable(SysFlowTaskEntity.class)
                .leftJoin(SysFlowInstanceEntity.class, (t, i) -> i.id().eq(t.instanceId()))
                .where((t, _) -> t.assigneeId().eq(userId))
                .where((t, _) -> t.state().eq(state));
        if (StringUtils.isNotEmpty(query.getKeyword())) {
            queryable = queryable.where((t, i) -> i.or(() -> {
                i.title().like(query.getKeyword());
                t.nodeName().like(query.getKeyword());
            }));
        }
        if (query.getBusinessId() != null) {
            queryable = queryable.where((_, i) -> i.businessId().eq(query.getBusinessId()));
        }
        if (query.getWorkflowId() != null) {
            queryable = queryable.where((_, i) -> i.workflowId().eq(query.getWorkflowId()));
        }
        if (StringUtils.isNotEmpty(query.getInstanceState())) {
            queryable = queryable.where((_, i) -> i.state().eq(query.getInstanceState()));
        }
        if (StringUtils.isNotEmpty(query.getCurrentNodeNames())) {
            var nodeName = query.getCurrentNodeNames().trim();
            if (StringUtils.isNotEmpty(nodeName)) {
                queryable = queryable.where((_, i) -> i.currentNodeNames().like(nodeName));
            }
        }
        var startRange = dayRange(query.getStartDateRange());
        if (startRange != null) {
            queryable = queryable.where((_, i) -> {
                i.startTime().ge(startRange[0]);
                i.startTime().lt(startRange[1]);
            });
        }
        var receiveRange = dayRange(query.getReceiveDateRange());
        if (receiveRange != null) {
            queryable = queryable.where((t, _) -> {
                t.createTime().ge(receiveRange[0]);
                t.createTime().lt(receiveRange[1]);
            });
        }
        var operateRange = dayRange(query.getOperateDateRange());
        if (operateRange != null) {
            queryable = queryable.where((t, _) -> {
                t.finishTime().ge(operateRange[0]);
                t.finishTime().lt(operateRange[1]);
            });
        }
        if (Boolean.TRUE.equals(query.getOverdue())) {
            var now = LocalDateTime.now();
            //与 FlowTimeoutService 超时扫描同源口径：仅到期未处理的待办（是否已查看不影响超时）
            queryable = queryable
                    .where((t, _) -> t.timeoutAction().isNotNull())
                    .where((t, _) -> t.dueTime().le(now));
        }
        //排序语义：待办/超时按接收时间（任务创建）倒序；已办按我的办结时间倒序（finishTime 为空的历史行置尾）
        if (FlowConst.TASK_DONE.equals(state)) {
            queryable = queryable.orderBy((t, _) -> {
                t.finishTime().desc(OrderByModeEnum.NULLS_LAST);
                t.id().desc();
            });
        } else {
            queryable = queryable.orderBy((t, _) -> {
                t.createTime().desc();
                t.id().desc();
            });
        }
        var result = queryable
                .select((t, i) -> Select.of(FlowTaskListDTO.class,
                        t.FETCHER.id().assigneeId().instanceId().nodeId().nodeName().taskKind().state().action().dueTime().finishTime().createTime().isRead(),
                        i.title().as("instanceTitle"),
                        i.state().as("instanceState"),
                        i.businessId().as("businessId"),
                        i.workflowId().as("workflowId"),
                        i.modelId().as("modelId"),
                        i.dataId().as("dataId"),
                        i.initiatorId().as("initiatorId"),
                        i.currentNodeNames().as("currentNodeNames")))
                .toPageResult(query.getPageNum(), query.getPageSize());
        fillTaskListInfo(result.getData());
        return result;
    }

    @Override
    public EasyPageResult<FlowTaskListDTO> adminTaskPage(FlowAdminTaskPageQuery query) {
        //前端多选清空后可能提交空数组，空即不限（与实例状态缺省口径一致：仅存活实例）
        var states = ListUtils.isNotEmpty(query.getInstanceStates()) ? query.getInstanceStates() : FlowConst.INSTANCE_ALIVE_STATES;
        var queryable = db.queryable(SysFlowTaskEntity.class)
                .leftJoin(SysFlowInstanceEntity.class, (t, i) -> i.id().eq(t.instanceId()))
                .where((t, _) -> t.state().eq(FlowConst.TASK_PENDING))
                .where((_, i) -> i.state().in(states));
        if (query.getAssigneeId() != null) {
            queryable = queryable.where((t, _) -> t.assigneeId().eq(query.getAssigneeId()));
        }
        if (StringUtils.isNotEmpty(query.getKeyword())) {
            var keyword = query.getKeyword().trim();
            if (StringUtils.isNotEmpty(keyword)) {
                queryable = queryable.where((t, i) -> i.or(() -> {
                    i.title().like(keyword);
                    t.nodeName().like(keyword);
                }));
            }
        }
        if (StringUtils.isNotEmpty(query.getTaskKind())) {
            queryable = queryable.where((t, _) -> t.taskKind().eq(query.getTaskKind()));
        }
        if (query.getBusinessId() != null) {
            queryable = queryable.where((_, i) -> i.businessId().eq(query.getBusinessId()));
        }
        if (ListUtils.isNotEmpty(query.getBusinessIds())) {
            queryable = queryable.where((_, i) -> i.businessId().in(query.getBusinessIds()));
        }
        if (query.getWorkflowId() != null) {
            queryable = queryable.where((_, i) -> i.workflowId().eq(query.getWorkflowId()));
        }
        var startRange = dayRange(query.getStartDateRange());
        if (startRange != null) {
            queryable = queryable.where((_, i) -> {
                i.startTime().ge(startRange[0]);
                i.startTime().lt(startRange[1]);
            });
        }
        var receiveRange = dayRange(query.getReceiveDateRange());
        if (receiveRange != null) {
            queryable = queryable.where((t, _) -> {
                t.createTime().ge(receiveRange[0]);
                t.createTime().lt(receiveRange[1]);
            });
        }
        var result = queryable
                .orderBy((t, _) -> {
                    t.createTime().desc();
                    t.id().desc();
                })
                .select((t, i) -> Select.of(FlowTaskListDTO.class,
                        t.FETCHER.id().assigneeId().instanceId().nodeId().nodeName().taskKind().state().dueTime().createTime(),
                        i.title().as("instanceTitle"),
                        i.state().as("instanceState"),
                        i.businessId().as("businessId"),
                        i.workflowId().as("workflowId"),
                        i.modelId().as("modelId"),
                        i.dataId().as("dataId"),
                        i.initiatorId().as("initiatorId"),
                        i.currentNodeNames().as("currentNodeNames")))
                .toPageResult(query.getPageNum(), query.getPageSize());
        fillTaskListInfo(result.getData());
        fillAdminTaskFlags(result.getData());
        return result;
    }

    /**
     * 管理端待办行标记回填：是否本人待办（决定打开业务表单的办理态/只读详情）与引用模型是否缺失（缺失时不可打开表单）
     *
     * @param rows 当前页任务列表
     */
    private void fillAdminTaskFlags(List<FlowTaskListDTO> rows) {
        if (!ListUtils.isNotEmpty(rows)) {
            return;
        }
        var loginId = AuthSupport.getLoginIdNotNull();
        var modelIds = rows.stream().map(FlowTaskListDTO::getModelId).filter(Objects::nonNull).distinct().toList();
        var existingModelIds = modelIds.isEmpty() ? Set.<Long>of() : new HashSet<>(db.queryable(SysBizDataModelEntity.class)
                .where(m -> m.id().in(modelIds))
                .select(m -> m.id())
                .toList());
        rows.forEach(row -> {
            row.setOwnTask(loginId.equals(row.getAssigneeId()));
            row.setModelMissing(row.getModelId() == null || !existingModelIds.contains(row.getModelId()));
        });
    }

    /**
     * 任务列表行批量回填：办理人/发起人姓名、流程名称、发起时间、业务与模型名称、单据号
     * （我的待办与管理端待办共用，保证两处展示口径一致）
     *
     * @param rows 当前页任务列表
     */
    private void fillTaskListInfo(List<FlowTaskListDTO> rows) {
        if (!ListUtils.isNotEmpty(rows)) {
            return;
        }
        //先按实例ID批量取实例，再批量取关联名称
        var instanceIds = rows.stream().map(FlowTaskListDTO::getInstanceId).distinct().toList();
        var instanceById = db.queryable(SysFlowInstanceEntity.class)
                .where(i -> i.id().in(instanceIds))
                .toList().stream()
                .collect(Collectors.toMap(SysFlowInstanceEntity::getId, i -> i, (a, _) -> a));
        var nameMap = userNames(instanceById.values().stream().map(SysFlowInstanceEntity::getInitiatorId).distinct().toList());
        var assigneeNameMap = userNames(rows.stream().map(FlowTaskListDTO::getAssigneeId).toList());
        var workflowNameMap = workflowNames(instanceById.values().stream().map(SysFlowInstanceEntity::getWorkflowId).toList());
        var businessNameMap = businessNames(instanceById.values().stream().map(SysFlowInstanceEntity::getBusinessId).distinct().toList());
        var modelNameMap = modelNames(instanceById.values().stream().map(SysFlowInstanceEntity::getModelId).distinct().toList());
        //单据号在动态表内，按模型分组批量查（一页内模型数有限）
        var dataIdsByModel = rows.stream()
                .filter(row -> row.getModelId() != null && row.getDataId() != null)
                .collect(Collectors.groupingBy(FlowTaskListDTO::getModelId,
                        Collectors.mapping(FlowTaskListDTO::getDataId, Collectors.toList())));
        var billNoByModel = new HashMap<Long, Map<Long, String>>();
        dataIdsByModel.forEach((modelId, dataIds) -> billNoByModel.put(modelId, bizDataService.billNoMap(modelId, dataIds)));
        rows.forEach(row -> {
            row.setAssigneeName(assigneeNameMap.get(row.getAssigneeId()));
            var instance = instanceById.get(row.getInstanceId());
            if (instance == null) {
                return;
            }
            row.setInitiatorName(nameMap.get(instance.getInitiatorId()));
            row.setWorkflowName(workflowNameMap.get(instance.getWorkflowId()));
            row.setSubmitTime(instance.getStartTime());
            row.setBusinessName(businessNameMap.get(instance.getBusinessId()));
            row.setModelName(modelNameMap.get(instance.getModelId()));
            row.setBillNo(billNoByModel.getOrDefault(row.getModelId(), Map.of()).get(row.getDataId()));
        });
        //草稿/「审批通过后入库」实例尚无业务行，动态表未命中时按实例批量回退未生效数据表取单据号
        var missedBillNoInstanceIds = rows.stream()
                .filter(row -> row.getBillNo() == null && row.getInstanceId() != null)
                .map(FlowTaskListDTO::getInstanceId)
                .distinct()
                .toList();
        if (ListUtils.isNotEmpty(missedBillNoInstanceIds)) {
            var draftBillNoMap = flowDraftService.billNoByInstanceIds(missedBillNoInstanceIds);
            if (!draftBillNoMap.isEmpty()) {
                rows.stream()
                        .filter(row -> row.getBillNo() == null)
                        .forEach(row -> row.setBillNo(draftBillNoMap.get(row.getInstanceId())));
            }
        }
    }

    @Override
    public EasyPageResult<FlowCcListDTO> ccPage(FlowCcPageQuery query) {
        var userId = AuthSupport.getLoginIdNotNull();
        var queryable = db.queryable(SysFlowCcEntity.class)
                .leftJoin(SysFlowInstanceEntity.class, (c, i) -> i.id().eq(c.instanceId()))
                .where((c, _) -> c.userId().eq(userId))
                .where((c, _) -> c.isRead().eq(false));
        if (StringUtils.isNotEmpty(query.getKeyword())) {
            queryable = queryable.where((_, i) -> i.title().like(query.getKeyword()));
        }
        if (query.getBusinessId() != null) {
            queryable = queryable.where((_, i) -> i.businessId().eq(query.getBusinessId()));
        }
        if (query.getWorkflowId() != null) {
            queryable = queryable.where((_, i) -> i.workflowId().eq(query.getWorkflowId()));
        }
        if (StringUtils.isNotEmpty(query.getState())) {
            queryable = queryable.where((_, i) -> i.state().eq(query.getState()));
        }
        if (StringUtils.isNotEmpty(query.getCurrentNodeNames())) {
            var nodeName = query.getCurrentNodeNames().trim();
            if (StringUtils.isNotEmpty(nodeName)) {
                queryable = queryable.where((_, i) -> i.currentNodeNames().like(nodeName));
            }
        }
        var startRange = dayRange(query.getStartDateRange());
        if (startRange != null) {
            queryable = queryable.where((_, i) -> {
                i.startTime().ge(startRange[0]);
                i.startTime().lt(startRange[1]);
            });
        }
        var receiveRange = dayRange(query.getReceiveDateRange());
        if (receiveRange != null) {
            queryable = queryable.where((c, _) -> {
                c.createTime().ge(receiveRange[0]);
                c.createTime().lt(receiveRange[1]);
            });
        }
        //排序语义：按抄送接收时间倒序
        var result = queryable
                .orderBy((c, _) -> {
                    c.createTime().desc();
                    c.id().desc();
                })
                .select((c, i) -> Select.of(FlowCcListDTO.class,
                        c.FETCHER.id().instanceId().isRead().readTime(),
                        c.createTime().as("ccTime"),
                        i.title().as("instanceTitle"),
                        i.state().as("instanceState"),
                        i.currentNodeNames().as("currentNodeNames"),
                        i.businessId().as("businessId"),
                        i.workflowId().as("workflowId"),
                        i.modelId().as("modelId"),
                        i.dataId().as("dataId"),
                        i.initiatorId().as("initiatorId"),
                        i.startTime().as("submitTime")))
                .toPageResult(query.getPageNum(), query.getPageSize());
        //发起人姓名批量回填（列表展示需要）
        if (ListUtils.isNotEmpty(result.getData())) {
            var nameMap = userNames(result.getData().stream().map(FlowCcListDTO::getInitiatorId).distinct().toList());
            result.getData().forEach(row -> row.setInitiatorName(nameMap.get(row.getInitiatorId())));
        }
        return result;
    }

    @Override
    public void markTaskRead(Long taskId) {
        var userId = AuthSupport.getLoginIdNotNull();
        var task = db.queryable(SysFlowTaskEntity.class).whereById(taskId).firstOrNull();
        AssertUtils.notNull(task, "任务不存在");
        AssertUtils.isTrue(userId.equals(task.getAssigneeId()), "您不是该任务的办理人");
        //任务被查看即视为看过关联待办消息：先补齐消息已读，再走任务自身的幂等更新
        noticeService.markFlowTodoReadByTask(userId, taskId);
        if (Boolean.TRUE.equals(task.getIsRead())) {
            return;//幂等：已查看不重复更新
        }
        db.updatable(SysFlowTaskEntity.class)
                .setColumns(t -> {
                    t.isRead().set(true);
                    t.readTime().set(LocalDateTime.now());
                })
                .whereById(taskId)
                .executeRows();
    }

    @Override
    public void markCcRead(Long ccId) {
        var userId = AuthSupport.getLoginIdNotNull();
        var cc = db.queryable(SysFlowCcEntity.class).whereById(ccId).firstOrNull();
        AssertUtils.notNull(cc, "抄送记录不存在");
        AssertUtils.isTrue(userId.equals(cc.getUserId()), "您不是该抄送记录的接收人");
        if (Boolean.TRUE.equals(cc.getIsRead())) {
            return;//幂等：已查看不重复更新
        }
        db.updatable(SysFlowCcEntity.class)
                .setColumns(c -> {
                    c.isRead().set(true);
                    c.readTime().set(LocalDateTime.now());
                })
                .whereById(ccId)
                .executeRows();
    }

    @Override
    public List<FlowWorkflowOptionDTO> workflowOptions(Long businessId) {
        return db.queryable(SysBizWorkflowEntity.class)
                .where(w -> w.businessId().eq(businessId))
                .orderBy(w -> w.id().asc())
                .select(FlowWorkflowOptionDTO.class)
                .toList();
    }

    @Override
    public EasyPageResult<FlowInstanceListDTO> instancePage(FlowInstancePageQuery query) {
        var userId = AuthSupport.getLoginIdNotNull();
        var queryable = db.queryable(SysFlowInstanceEntity.class)
                .where(i -> i.initiatorId().eq(userId));
        var states = query.getState() == null ? List.<String>of()
                : query.getState().stream().filter(StringUtils::isNotEmpty).distinct().toList();
        if (ListUtils.isNotEmpty(states)) {
            queryable = queryable.where(i -> i.state().in(states));
        }
        if (StringUtils.isNotEmpty(query.getKeyword())) {
            queryable = queryable.where(i -> i.title().like(query.getKeyword()));
        }
        if (query.getBusinessId() != null) {
            queryable = queryable.where(i -> i.businessId().eq(query.getBusinessId()));
        }
        if (query.getWorkflowId() != null) {
            queryable = queryable.where(i -> i.workflowId().eq(query.getWorkflowId()));
        }
        if (StringUtils.isNotEmpty(query.getCurrentNodeNames())) {
            var nodeName = query.getCurrentNodeNames().trim();
            if (StringUtils.isNotEmpty(nodeName)) {
                queryable = queryable.where(i -> i.currentNodeNames().like(nodeName));
            }
        }
        var startRange = dayRange(query.getStartDateRange());
        if (startRange != null) {
            queryable = queryable.where(i -> {
                i.startTime().ge(startRange[0]);
                i.startTime().lt(startRange[1]);
            });
        }
        //我的请求的「接收日期」即流程发起时间，与创建日期同列
        var receiveRange = dayRange(query.getReceiveDateRange());
        if (receiveRange != null) {
            queryable = queryable.where(i -> {
                i.startTime().ge(receiveRange[0]);
                i.startTime().lt(receiveRange[1]);
            });
        }
        //排序语义：按我提交流程的时间倒序
        var result = queryable
                .orderBy(i -> {
                    i.startTime().desc();
                    i.id().desc();
                })
                .select(FlowInstanceListDTO.class)
                .toPageResult(query.getPageNum(), query.getPageSize());
        if (ListUtils.isNotEmpty(result.getData())) {
            fillInstanceListInfo(result.getData());
        }
        return result;
    }

    @Override
    public EasyPageResult<FlowInstanceListDTO> adminInstancePage(FlowInstancePageQuery query) {
        var queryable = db.queryable(SysFlowInstanceEntity.class);
        var states = query.getState() == null ? List.<String>of()
                : query.getState().stream().filter(StringUtils::isNotEmpty).distinct().toList();
        if (ListUtils.isNotEmpty(states)) {
            queryable = queryable.where(i -> i.state().in(states));
        }
        if (StringUtils.isNotEmpty(query.getKeyword())) {
            queryable = queryable.where(i -> i.title().like(query.getKeyword()));
        }
        if (query.getBusinessId() != null) {
            queryable = queryable.where(i -> i.businessId().eq(query.getBusinessId()));
        }
        if (ListUtils.isNotEmpty(query.getBusinessIds())) {
            queryable = queryable.where(i -> i.businessId().in(query.getBusinessIds()));
        }
        if (query.getIntervened() != null) {
            queryable = queryable.where(i -> interveneCondition(i, query.getIntervened()));
        }
        if (query.getModelMissing() != null) {
            queryable = queryable.where(i -> modelMissingCondition(i, query.getModelMissing()));
        }
        if (StringUtils.isNotEmpty(query.getCurrentNodeNames())) {
            var nodeName = query.getCurrentNodeNames().trim();
            if (StringUtils.isNotEmpty(nodeName)) {
                queryable = queryable.where(i -> i.currentNodeNames().like(nodeName));
            }
        }
        var startDateRange = query.getStartDateRange();
        if (startDateRange != null && startDateRange.size() == 2
                && startDateRange.get(0) != null && startDateRange.get(1) != null) {
            var start = startDateRange.get(0).atStartOfDay();
            var endExclusive = startDateRange.get(1).plusDays(1).atStartOfDay();
            queryable = queryable.where(i -> {
                i.startTime().ge(start);
                i.startTime().lt(endExclusive);
            });
        }
        var result = queryable
                .orderBy(i -> i.id().desc())
                .select(FlowInstanceListDTO.class)
                .toPageResult(query.getPageNum(), query.getPageSize());
        if (ListUtils.isNotEmpty(result.getData())) {
            fillInstanceListInfo(result.getData());
            fillBusinessInfo(result.getData());
            fillIntervened(result.getData());
            fillModelMissing(result.getData());
        }
        return result;
    }

    /**
     * 干预记录谓词：强制跳转/强制结束，或管理员转办（超管在待办管理中发起，记录 extra 带 admin=true）
     *
     * @param r 流转记录代理
     */
    private void applyIntervenePredicate(SysFlowRecordEntityProxy r) {
        r.or(() -> {
            r.action().in(INTERVENE_ACTIONS);
            r.and(() -> {
                r.action().eq(FlowConst.ACTION_TRANSFER);
                r.extra().like(ADMIN_TRANSFER_EXTRA_MARK);
            });
        });
    }

    /**
     * 干预筛选条件：实例是否存在管理员干预（强制跳转/强制结束/管理员转办）的流转记录
     *
     * @param i          外层实例代理（子查询按实例ID关联）
     * @param intervened true只查干预过的，false只查未干预过的
     */
    private void interveneCondition(SysFlowInstanceEntityProxy i, boolean intervened) {
        var sub = db.queryable(SysFlowRecordEntity.class).where(r -> {
            r.instanceId().eq(i.id());
            applyIntervenePredicate(r);
        });
        if (intervened) {
            i.expression().exists(sub);
        } else {
            i.expression().notExists(sub);
        }
    }

    /**
     * 回填干预标记：按当页实例ID批量查一次干预记录，避免逐行子查询
     *
     * @param rows 当前页实例列表
     */
    private void fillIntervened(List<FlowInstanceListDTO> rows) {
        var instanceIds = rows.stream().map(FlowInstanceListDTO::getId).filter(Objects::nonNull).distinct().toList();
        var intervenedIds = instanceIds.isEmpty() ? Set.<Long>of() : new HashSet<>(db.queryable(SysFlowRecordEntity.class)
                .where(r -> r.instanceId().in(instanceIds))
                .where(this::applyIntervenePredicate)
                .select(r -> r.instanceId())
                .toList());
        rows.forEach(row -> row.setIntervened(intervenedIds.contains(row.getId())));
    }

    /**
     * 模型缺失筛选条件：实例引用的业务模型是否已逻辑删除或不存在
     *
     * @param i            外层实例代理（子查询按模型ID关联）
     * @param modelMissing true只查模型缺失的，false只查模型正常的
     */
    private void modelMissingCondition(SysFlowInstanceEntityProxy i, boolean modelMissing) {
        var sub = db.queryable(SysBizDataModelEntity.class).where(m -> m.id().eq(i.modelId()));
        if (modelMissing) {
            i.expression().notExists(sub);
        } else {
            i.expression().exists(sub);
        }
    }

    /**
     * 回填模型缺失标记：按当页实例的模型ID批量查一次模型表，避免逐行子查询
     *
     * @param rows 当前页实例列表
     */
    private void fillModelMissing(List<FlowInstanceListDTO> rows) {
        var modelIds = rows.stream().map(FlowInstanceListDTO::getModelId).filter(Objects::nonNull).distinct().toList();
        var existingIds = modelIds.isEmpty() ? Set.<Long>of() : new HashSet<>(db.queryable(SysBizDataModelEntity.class)
                .where(m -> m.id().in(modelIds))
                .select(m -> m.id())
                .toList());
        rows.forEach(row -> row.setModelMissing(row.getModelId() == null || !existingIds.contains(row.getModelId())));
    }

    /**
     * 实例列表补充信息：工作流名称与发起人姓名批量回填（列表DTO不含定义）
     *
     * @param rows 当前页实例列表
     */
    private void fillInstanceListInfo(List<FlowInstanceListDTO> rows) {
        var workflowNameMap = workflowNames(rows.stream().map(FlowInstanceListDTO::getWorkflowId).toList());
        var nameMap = userNames(rows.stream().map(FlowInstanceListDTO::getInitiatorId).toList());
        rows.forEach(row -> {
            row.setWorkflowName(workflowNameMap.get(row.getWorkflowId()));
            row.setInitiatorName(nameMap.get(row.getInitiatorId()));
        });
    }

    /**
     * 批量解析工作流名称
     *
     * @param workflowIds 工作流ID列表（可空可含null）
     * @return 工作流ID->名称（无解析结果者缺键）
     */
    private Map<Long, String> workflowNames(List<Long> workflowIds) {
        var ids = workflowIds == null ? List.<Long>of() : workflowIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return db.queryable(SysBizWorkflowEntity.class)
                .where(w -> w.id().in(ids))
                .toList().stream()
                .collect(Collectors.toMap(SysBizWorkflowEntity::getId, SysBizWorkflowEntity::getName, (a, _) -> a));
    }

    /**
     * 批量解析业务名称
     *
     * @param businessIds 业务ID列表（可空可含null）
     * @return 业务ID->名称（无解析结果者缺键）
     */
    private Map<Long, String> businessNames(List<Long> businessIds) {
        var ids = businessIds == null ? List.<Long>of() : businessIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return db.queryable(SysBusinessEntity.class)
                .where(b -> b.id().in(ids))
                .toList().stream()
                .collect(Collectors.toMap(SysBusinessEntity::getId, SysBusinessEntity::getName, (a, _) -> a));
    }

    /**
     * 管理端实例列表补充业务与模块名称（回填 businessName/moduleName，仅管理端列表展示需要）
     *
     * @param rows 当前页实例列表
     */
    private void fillBusinessInfo(List<FlowInstanceListDTO> rows) {
        var businessIds = rows.stream().map(FlowInstanceListDTO::getBusinessId).filter(Objects::nonNull).distinct().toList();
        if (businessIds.isEmpty()) {
            return;
        }
        var businesses = db.queryable(SysBusinessEntity.class)
                .where(b -> b.id().in(businessIds))
                .toList();
        var businessNameMap = new HashMap<Long, String>();
        var moduleIdMap = new HashMap<Long, Long>();
        businesses.forEach(b -> {
            businessNameMap.put(b.getId(), b.getName());
            moduleIdMap.put(b.getId(), b.getModuleId());
        });
        var moduleNameMap = moduleNames(new ArrayList<>(moduleIdMap.values()));
        rows.forEach(row -> {
            row.setBusinessName(businessNameMap.get(row.getBusinessId()));
            var moduleId = moduleIdMap.get(row.getBusinessId());
            row.setModuleName(moduleId == null ? null : moduleNameMap.get(moduleId));
        });
    }

    /**
     * 批量解析模块名称
     *
     * @param moduleIds 模块ID列表（可空可含null）
     * @return 模块ID->名称（无解析结果者缺键）
     */
    private Map<Long, String> moduleNames(List<Long> moduleIds) {
        var ids = moduleIds == null ? List.<Long>of() : moduleIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return db.queryable(SysBizModuleEntity.class)
                .where(m -> m.id().in(ids))
                .toList().stream()
                .collect(Collectors.toMap(SysBizModuleEntity::getId, SysBizModuleEntity::getName, (a, _) -> a));
    }

    /**
     * 批量解析数据模型名称
     *
     * @param modelIds 数据模型ID列表（可空可含null）
     * @return 数据模型ID->名称（无解析结果者缺键）
     */
    private Map<Long, String> modelNames(List<Long> modelIds) {
        var ids = modelIds == null ? List.<Long>of() : modelIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return db.queryable(SysBizDataModelEntity.class)
                .where(m -> m.id().in(ids))
                .toList().stream()
                .collect(Collectors.toMap(SysBizDataModelEntity::getId, SysBizDataModelEntity::getName, (a, _) -> a));
    }

    // ==================== 流程表单页 ====================

    @Override
    public FlowFormDataDTO taskForm(@NotNull(message = "任务ID不能为空") Long taskId, String device) {
        //受限待办会话只允许访问其绑定的任务
        AuthSupport.checkTodoTaskBound(taskId);
        var userId = AuthSupport.getLoginIdNotNull();
        var task = db.queryable(SysFlowTaskEntity.class).whereById(taskId).firstOrNull();
        AssertUtils.notNull(task, "任务不存在");
        AssertUtils.isTrue(userId.equals(task.getAssigneeId()), "您不是该任务的办理人");
        //打开任务办理页即视为看过关联待办消息（含任务已处理的历史待办入口降级分支）
        noticeService.markFlowTodoReadByTask(userId, taskId);
        var instance = db.queryable(SysFlowInstanceEntity.class).whereById(task.getInstanceId()).firstOrNull();
        AssertUtils.notNull(instance, "流程实例不存在");
        if (!FlowConst.TASK_PENDING.equals(task.getState())) {
            //任务已被处理：不再报错，降级返回最小数据，前端转只读详情（消息中心历史待办入口）
            var degraded = new FlowFormDataDTO();
            degraded.setTaskProcessed(true);
            degraded.setInstanceId(instance.getId());
            degraded.setTitle(instance.getTitle());
            degraded.setModelId(instance.getModelId());
            degraded.setDataId(instance.getDataId());
            degraded.setBusinessId(instance.getBusinessId());
            degraded.setWorkflowId(instance.getWorkflowId());
            return degraded;
        }
        //发起草稿（DRAFT）由发起人持有开始节点待办，与在途/已退回同口径放行到开始节点分支
        AssertUtils.isTrue(FlowConst.INSTANCE_UNFINISHED_STATES.contains(instance.getState()),
                "流程实例未在进行中");
        if (modelMetaService.getMeta(instance.getModelId()) == null) {
            //业务模型已被删除（旧实例/待办悬挂）：降级返回，前端展示可读提示
            return modelMissingDegraded(instance, task);
        }
        var def = parseDefinition(instance);
        var node = def.getNode(task.getNodeId());
        AssertUtils.notNull(node, "任务对应节点不存在于流程定义");
        var dto = buildTaskFormData(instance, task, def, node, device);
        //按任务精确打开时，我的待办集合即这一条
        dto.setMyPendingTasks(List.of(toPendingTaskDto(task)));
        return dto;
    }

    /**
     * 组装任务处理态表单数据：taskForm（按任务精确打开）与 instanceDetail（实例直开命中待办）共用同一口径。
     * 可见性、办理人归属、实例状态与节点存在性由调用方先行校验。
     *
     * @param instance 流程实例
     * @param task     当前待办任务（PENDING，办理人为当前登录人）
     * @param def      流程定义（调用方解析后传入，避免重复解析）
     * @param node     任务所属节点
     * @param device   设备类型：pc（默认）/mobile，决定取节点的 pcView 或 mobileView
     * @return 任务处理态数据（mode=task）
     */
    private FlowFormDataDTO buildTaskFormData(SysFlowInstanceEntity instance, SysFlowTaskEntity task,
                                              FlowDefinition def, FlowNode node, String device) {
        var dto = new FlowFormDataDTO();
        dto.setMode("task");
        dto.setInstanceId(instance.getId());
        dto.setTitle(instance.getTitle());
        dto.setModelId(instance.getModelId());
        dto.setDataId(instance.getDataId());
        dto.setBusinessId(instance.getBusinessId());
        dto.setWorkflowId(instance.getWorkflowId());
        dto.setState(instance.getState());
        dto.setNodeId(node.getId());
        dto.setNodeName(node.getName());
        dto.setMyTaskId(task.getId());
        //删除流程：审批页只展示「删除审批」提示与批准/退回，不渲染可编辑表单（data/schema/permissions 置空）
        var deleteFlow = bizDataService.isDeleteFlow(instance.getId());
        dto.setDeleteFlow(deleteFlow);
        if (deleteFlow) {
            var deleteRow = db.queryable(SysBizDataDeleteEntity.class)
                    .where(d -> d.instanceId().eq(instance.getId())).firstOrNull();
            dto.setDeleteReason(deleteRow == null ? null : deleteRow.getReason());
            dto.setPermissions(List.of());
            dto.setEditableFields(List.of());
        } else {
            //人工节点字段权限配置：null 表示节点未启用，保持历史「编辑全放开」行为
            FlowNodeProps.FieldPerm fieldPerm = null;
            if (FlowNodeRegistry.isManualType(node.getType())) {
                var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Manual.class);
                var permissions = new ArrayList<String>();
                if (props != null && ListUtils.isNotEmpty(props.getPermissions())) {
                    permissions.addAll(props.getPermissions());
                }
                //历史字段兼容：allowReject 等同 permissions 含 reject（同意恒允许，不在权限列表）
                if (props != null && Boolean.TRUE.equals(props.getAllowReject()) && !permissions.contains("reject")) {
                    permissions.add("reject");
                }
                dto.setPermissions(permissions);
                //退回候选目标：仅当前节点允许退回时下发（候选由引擎按驳回策略计算，前端不自行推导）
                if (permissions.contains("reject")) {
                    dto.setRejectTargets(flowEngineService.listRejectTargets(task.getId()));
                }
                dto.setSchema(resolveManualViewSchema(instance, props, device));
                if (props != null) {
                    fieldPerm = props.getFieldPerm();
                }
            } else if (FlowNodeRegistry.isStartType(node.getType())) {
                //退回至发起人的重提交任务
                dto.setPermissions(List.of());
                //重提交页展示开始节点配置的表单视图，与当初发起/编辑打开时一致（两端均未配置则返回null，前端回落自动表单）
                dto.setSchema(resolveStartViewSchema(instance, def, device));
                //开始节点字段权限：重提交表单的只读渲染与提交校验沿用首次发起的配置
                var startProps = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Start.class);
                if (startProps != null) {
                    fieldPerm = startProps.getFieldPerm();
                }
                //删除确认文案区分：新增数据已入库且开始节点开启「同步删除业务数据」时，删除流程会连带删除业务行（编辑流程/草稿无此语义）
                var keepBizData = startProps != null && Boolean.FALSE.equals(startProps.getDeleteDataOnCancel());
                dto.setDeleteDataOnCancel((bizDataService.resolveCancelChannel(instance.getId())
                        == IBizDataService.CancelChannel.CREATED) && !keepBizData);
            }
            //编辑流程渠道返回暂存值（审批中的待生效数据），普通渠道返回业务行（正式值）
            var formData = bizDataService.readInstanceFormData(instance.getModelId(), instance.getDataId(),
                    instance.getId());
            dto.setData(formData.data());
            if (dto.getData() != null) {
                dto.getData().put(BizDesignFieldConstants.FLOW_TITLE_FIELD_KEY, instance.getTitle());
            }
            //乐观锁基线：编辑渠道=暂存version（办理期CAS），普通渠道=业务行version；
            //前端提交时原样带回，期间被他人推进过则拒绝写入并引导重新加载
            dto.setVersion(formData.version());
            dto.setPendingEdit(formData.pendingEdit());
            dto.setFields(bizDesignService.getModelFieldListForForm(instance.getModelId()));
            var subModelKeys = bizDataService.getSubModelKeys(instance.getModelId());
            var fieldKeys = new ArrayList<String>();
            if (dto.getFields() != null) {
                dto.getFields().forEach(field -> fieldKeys.add(field.getFieldKey()));
            }
            //明细表容器的field是子模型code，不在主模型字段列表中，缺它会导致动态行整体被判不可编辑
            fieldKeys.addAll(subModelKeys);
            if (fieldPerm == null) {
                //节点未配置字段权限：编辑全放开（历史行为，存量流程零迁移）
                dto.setEditableFields(fieldKeys);
            } else {
                //按当前表单值算首屏可编辑字段（编辑流程渠道=暂存值）；配置原样下发，前端在用户改动条件依赖字段后自行实时重算，
                //提交时服务端以「基准行 merge 提交数据」的上下文兜底校验（见 FieldPermService.validateAndFilter）
                var roleCodes = currentRoleCodes();
                dto.setEditableFields(fieldPermService.resolveEditableFields(
                        fieldPerm, instance.getModelId(), dto.getData(), fieldKeys, roleCodes));
                dto.setFieldPerm(fieldPerm);
                //角色编码随下发供前端求值规则 when 里的角色条件；名称仅权限说明展示（按当前环境解析角色后取名称）
                dto.setFieldPermRoleCodes(roleCodes);
                dto.setFieldPermRoleNames(permService.getRoleNamesByCodes(roleCodes));
            }
            dto.setSubModelKeys(subModelKeys);
        }
        dto.setProgress(buildProgress(instance, def));
        fillParentAndChildren(dto, instance);
        return dto;
    }

    /**
     * 当前登录用户的角色编码集合（与工作流角色条件同一口径）；无登录上下文时返回空集合（仅按基线求值）
     *
     * @return 角色编码集合（不会为null）
     */
    private List<String> currentRoleCodes() {
        var userId = AuthSupport.getLoginId();
        if (userId == null) {
            return List.of();
        }
        var roleCodes = permService.getRoleCodes(userId);
        return roleCodes == null ? List.of() : roleCodes;
    }

    /**
     * 业务模型已被删除的降级返回（悬挂实例/待办）：不解析流程定义，仅取实例与任务表冗余字段，
     * 供前端展示「模型已删除」可读提示，替代裸报「数据模型不存在」
     *
     * @param instance 流程实例
     * @param task     当前待办任务（提供节点ID与节点名称；只读详情口径下可为 null）
     * @return 降级表单数据（modelMissing=true）
     */
    private static FlowFormDataDTO modelMissingDegraded(SysFlowInstanceEntity instance, SysFlowTaskEntity task) {
        var dto = new FlowFormDataDTO();
        dto.setModelMissing(true);
        dto.setMode("task");
        dto.setInstanceId(instance.getId());
        dto.setTitle(instance.getTitle());
        dto.setModelId(instance.getModelId());
        dto.setDataId(instance.getDataId());
        dto.setBusinessId(instance.getBusinessId());
        dto.setWorkflowId(instance.getWorkflowId());
        dto.setState(instance.getState());
        if (task != null) {
            dto.setNodeId(task.getNodeId());
            dto.setNodeName(task.getNodeName());
            dto.setMyTaskId(task.getId());
        }
        return dto;
    }

    /**
     * 查询当前登录人在指定实例下的全部待办任务（id 倒序）
     *
     * @param instanceId 流程实例ID
     * @param userId     当前登录用户ID
     * @return 待办任务列表（无待办时为空列表，不会为 null）
     */
    private List<SysFlowTaskEntity> queryMyPendingTasks(Long instanceId, Long userId) {
        return db.queryable(SysFlowTaskEntity.class)
                .where(t -> t.instanceId().eq(instanceId))
                .where(t -> t.assigneeId().eq(userId))
                .where(t -> t.state().eq(FlowConst.TASK_PENDING))
                .orderBy(t -> t.id().desc())
                .toList();
    }

    /**
     * 从我的待办集合中选出本次办理的任务：优先取指定任务（须属于本人本实例且未处理），否则取最新一条
     *
     * @param tasks  我的待办任务（id 倒序）
     * @param taskId 指定任务ID（可为空）
     * @return 本次办理的任务；无待办时返回 null
     */
    private static SysFlowTaskEntity pickMyPendingTask(List<SysFlowTaskEntity> tasks, Long taskId) {
        if (taskId != null) {
            for (var task : tasks) {
                if (taskId.equals(task.getId())) {
                    return task;
                }
            }
        }
        return tasks.isEmpty() ? null : tasks.get(0);
    }

    /**
     * 待办任务摘要转换
     *
     * @param task 待办任务
     * @return 待办摘要（任务ID/节点ID/节点名称）
     */
    private static FlowPendingTaskDTO toPendingTaskDto(SysFlowTaskEntity task) {
        var dto = new FlowPendingTaskDTO();
        dto.setId(task.getId());
        dto.setNodeId(task.getNodeId());
        dto.setNodeName(task.getNodeName());
        return dto;
    }

    /**
     * 待办任务摘要列表转换
     *
     * @param tasks 待办任务列表
     * @return 待办摘要列表（无待办时为空列表）
     */
    private static List<FlowPendingTaskDTO> toPendingTaskDtos(List<SysFlowTaskEntity> tasks) {
        if (tasks.isEmpty()) {
            return List.of();
        }
        return tasks.stream().map(FlowQueryService::toPendingTaskDto).toList();
    }

    /**
     * 受限待办会话的实例级绑定校验：绑定任务所属实例必须与请求实例一致（非受限会话直接放行）
     *
     * @param instanceId 请求的流程实例ID
     */
    @Override
    public void checkTodoInstanceBound(Long instanceId) {
        var boundTaskId = AuthSupport.getRestrictedBoundTaskId();
        if (boundTaskId == null) {
            return;
        }
        var task = db.queryable(SysFlowTaskEntity.class).whereById(boundTaskId).firstOrNull();
        if (task == null || !instanceId.equals(task.getInstanceId())) {
            throw new NotAllowedException("无权访问该流程实例");
        }
    }

    /**
     * 受限待办会话的数据级绑定校验：绑定任务所属实例的模型与数据必须与请求一致（非受限会话直接放行）
     *
     * @param modelId 数据模型ID
     * @param dataId  业务数据ID
     */
    @Override
    public void checkTodoDataBound(Long modelId, Long dataId) {
        var boundTaskId = AuthSupport.getRestrictedBoundTaskId();
        if (boundTaskId == null) {
            return;
        }
        var task = db.queryable(SysFlowTaskEntity.class).whereById(boundTaskId).firstOrNull();
        var instance = task == null ? null
                : db.queryable(SysFlowInstanceEntity.class).whereById(task.getInstanceId()).firstOrNull();
        if (instance == null || !modelId.equals(instance.getModelId()) || !dataId.equals(instance.getDataId())) {
            throw new NotAllowedException("无权访问该业务数据");
        }
    }

    /**
     * 判断当前登录人是否为指定流程实例的参与人（发起人/历史办理人/被抄送人）
     *
     * @param instanceId 实例ID
     * @return true=是参与人；实例不存在时为false
     */
    @Override
    public boolean isInstanceParticipant(Long instanceId) {
        var instance = db.queryable(SysFlowInstanceEntity.class).whereById(instanceId).firstOrNull();
        return instance != null && isParticipant(instance);
    }

    /**
     * 判断当前登录人是否为指定业务数据关联最新流程实例的参与人（发起人/历史办理人/被抄送人）
     *
     * @param modelId 数据模型ID
     * @param dataId  业务数据ID
     * @return true=是参与人；无关联实例时为false
     */
    @Override
    public boolean isDataParticipant(Long modelId, Long dataId) {
        var instance = db.queryable(SysFlowInstanceEntity.class)
                .where(i -> i.modelId().eq(modelId))
                .where(i -> i.dataId().eq(dataId))
                .orderBy(i -> i.id().desc())
                .firstOrNull();
        return instance != null && isParticipant(instance);
    }

    /**
     * 查询流程实例所属业务ID（动态权限码校验用）
     *
     * @param instanceId 实例ID
     * @return 业务ID，实例不存在时报"流程实例不存在"
     */
    @Override
    public Long getInstanceBusinessId(Long instanceId) {
        var instance = db.queryable(SysFlowInstanceEntity.class).whereById(instanceId).firstOrNull();
        AssertUtils.notNull(instance, "流程实例不存在");
        return instance.getBusinessId();
    }

    /**
     * 按流程实例ID反查业务数据锚点（数据模型ID + 数据ID），实例不存在时报"流程实例不存在"
     *
     * @param instanceId 实例ID
     * @return 数据锚点
     */
    @Override
    public FlowInstanceAnchor getInstanceAnchor(Long instanceId) {
        var instance = db.queryable(SysFlowInstanceEntity.class).whereById(instanceId).firstOrNull();
        AssertUtils.notNull(instance, "流程实例不存在");
        return new FlowInstanceAnchor(instance.getModelId(), instance.getDataId());
    }

    /**
     * 流程参与判定：发起人/历史办理人/被抄送人（任务表不物理删除，历史任务可查）
     *
     * @param instance 流程实例
     * @return true=当前登录人是该实例参与人
     */
    private boolean isParticipant(SysFlowInstanceEntity instance) {
        var userId = AuthSupport.getLoginIdNotNull();
        if (userId.equals(instance.getInitiatorId())) {
            return true;
        }
        return db.queryable(SysFlowTaskEntity.class)
                .where(t -> t.instanceId().eq(instance.getId()))
                .where(t -> t.assigneeId().eq(userId))
                .any()
                || db.queryable(SysFlowCcEntity.class)
                .where(c -> c.instanceId().eq(instance.getId()))
                .where(c -> c.userId().eq(userId))
                .any();
    }

    /**
     * 实例详情（只读模式）：表单数据+进度+流转记录。
     * 可见性（参与人/该业务get码/超管）由Controller校验。
     * 视图按查看人解析：参与人（有任务记录/发起人）取任务节点或开始节点视图，
     * 未参与人取业务组件配置的详情视图（detailViewCode，可空），均不可得时回落开始节点视图。
     *
     * @param instanceId        实例ID（必传）
     * @param device            设备类型（视图解析用，可空）
     * @param detailViewCode    业务组件配置的详情视图编码（未参与人展示用，可空）
     * @param detailViewVersion 详情视图版本号（为空按最新版本）
     * @return 详情数据（含 schema/data/progress/records/myTaskId）
     */
    @Override
    public FlowFormDataDTO instanceDetail(@NotNull(message = "实例ID不能为空") Long instanceId, String device,
                                          String detailViewCode, Integer detailViewVersion, Long taskId) {
        var userId = AuthSupport.getLoginIdNotNull();
        var instance = db.queryable(SysFlowInstanceEntity.class).whereById(instanceId).firstOrNull();
        AssertUtils.notNull(instance, "流程实例不存在");
        //当前登录人在本实例的全部待办：页面身份（办理/查看）由此判定，多条时支持指定办理其中一条
        var myTasks = queryMyPendingTasks(instanceId, userId);
        var myTask = pickMyPendingTask(myTasks, taskId);
        if (myTask != null) {
            //打开办理页即视为看过该任务关联的待办消息（按任务精确，不扩大到同实例其它通知）
            noticeService.markFlowTodoReadByTask(userId, myTask.getId());
            if (modelMetaService.getMeta(instance.getModelId()) == null) {
                var degraded = modelMissingDegraded(instance, myTask);
                degraded.setMyPendingTasks(toPendingTaskDtos(myTasks));
                return degraded;
            }
            var taskDef = parseDefinition(instance);
            var taskNode = taskDef.getNode(myTask.getNodeId());
            //节点缺失或实例已不在进行中：退回只读详情口径，历史实例直开不报错
            if (taskNode != null && FlowConst.INSTANCE_UNFINISHED_STATES.contains(instance.getState())) {
                var taskDto = buildTaskFormData(instance, myTask, taskDef, taskNode, device);
                taskDto.setMyPendingTasks(toPendingTaskDtos(myTasks));
                return taskDto;
            }
        }
        //未命中待办：只读详情；打开实例详情即视为看过该用户在此实例下的待办消息
        noticeService.markFlowTodoReadByInstance(userId, instanceId);
        var def = parseDefinition(instance);
        if (modelMetaService.getMeta(instance.getModelId()) == null) {
            var degraded = modelMissingDegraded(instance, null);
            degraded.setMode("detail");
            degraded.setMyPendingTasks(toPendingTaskDtos(myTasks));
            return degraded;
        }
        var dto = new FlowFormDataDTO();
        dto.setMode("detail");
        dto.setInstanceId(instance.getId());
        dto.setTitle(instance.getTitle());
        dto.setModelId(instance.getModelId());
        dto.setDataId(instance.getDataId());
        dto.setBusinessId(instance.getBusinessId());
        dto.setWorkflowId(instance.getWorkflowId());
        dto.setState(instance.getState());
        dto.setPermissions(List.of());
        dto.setEditableFields(List.of());
        //删除流程：详情页不展示业务数据（可能已被删除），仅展示删除审批信息与进度
        var deleteFlow = bizDataService.isDeleteFlow(instance.getId());
        dto.setDeleteFlow(deleteFlow);
        if (deleteFlow) {
            var deleteRow = db.queryable(SysBizDataDeleteEntity.class)
                    .where(d -> d.instanceId().eq(instanceId)).firstOrNull();
            dto.setDeleteReason(deleteRow == null ? null : deleteRow.getReason());
        } else {
            dto.setSchema(resolveDetailViewSchema(instance, def, device, detailViewCode, detailViewVersion));
            var row = bizDataService.readDataRow(instance.getModelId(), instance.getDataId());
            //编辑在途标记：详情页顶显示"修改审批中"提示（本页 data 恒为正式旧值，待生效新值在任务办理页看）；
            //发起草稿/新增未入库不属于修改在途，标记为 false（业务行不存在，走下方 dataUnapplied 分支）
            var pendingEdit = bizDataService.hasPendingEdit(instance.getId());
            var version = IBizDataService.versionOf(row);
            if (row == null) {
                //发起草稿/「审批通过后入库」的在途实例还没有业务行：回退未生效数据表展示，并打未入库标记
                var formData = bizDataService.readInstanceFormData(instance.getModelId(), instance.getDataId(),
                        instance.getId());
                if (formData != null && formData.data() != null) {
                    row = formData.data();
                    //业务行不存在时 version 必为 null，未生效数据版本即前端提交基线
                    version = formData.version();
                    dto.setDataUnapplied(true);
                }
            }
            dto.setData(row);
            if (row != null) {
                //流程标题虚拟字段不落表：在途时与正式数据同口径回退显示最近一次审批通过实例的标题，
                //否则（审批已通过/无暂存）取本实例标题；无审批通过历史则不注入（与"无流程数据不显示流程标题"一致）
                var title = pendingEdit ? latestApprovedTitle(instance.getModelId(), instance.getDataId())
                        : instance.getTitle();
                if (title != null) {
                    row.put(BizDesignFieldConstants.FLOW_TITLE_FIELD_KEY, title);
                }
            }
            //乐观锁基线：前端提交时原样带回，期间被他人推进过则拒绝写入并引导重新加载
            dto.setVersion(version);
            dto.setPendingEdit(pendingEdit);
        }
        dto.setFields(bizDesignService.getModelFieldListForForm(instance.getModelId()));
        dto.setSubModelKeys(bizDataService.getSubModelKeys(instance.getModelId()));
        dto.setProgress(buildProgress(instance, def));
        //未命中待办时 myTaskId 为空；待办集合恒下发（本分支通常为空）
        dto.setMyPendingTasks(toPendingTaskDtos(myTasks));
        fillParentAndChildren(dto, instance);
        return dto;
    }

    /**
     * 填充父子流程信息：父实例（子实例才有）与子实例列表（有子实例才有）
     *
     * @param dto      表单数据（原地填充）
     * @param instance 当前流程实例
     */
    private void fillParentAndChildren(FlowFormDataDTO dto, SysFlowInstanceEntity instance) {
        if (instance.getParentInstanceId() != null) {
            var parent = db.queryable(SysFlowInstanceEntity.class)
                    .whereById(instance.getParentInstanceId()).firstOrNull();
            if (parent != null) {
                dto.setParentInstanceId(parent.getId());
                dto.setParentTitle(parent.getTitle());
            }
        }
        var children = db.queryable(SysFlowInstanceEntity.class)
                .where(child -> child.parentInstanceId().eq(instance.getId()))
                .orderBy(child -> child.id().asc())
                .toList();
        dto.setChildren(children.stream().map(this::toChildInstance).toList());
    }

    /**
     * 子实例展示行
     *
     * @param child 子流程实例
     * @return 展示行（标题/当前节点/状态）
     */
    private FlowChildInstanceDTO toChildInstance(SysFlowInstanceEntity child) {
        var row = new FlowChildInstanceDTO();
        row.setInstanceId(child.getId());
        row.setTitle(child.getTitle());
        row.setNodeName(child.getCurrentNodeNames());
        row.setState(child.getState());
        return row;
    }

    @Override
    public FlowInstanceSummaryDTO instanceByData(@NotNull(message = "模型ID不能为空") Long modelId,
                                                 @NotNull(message = "数据ID不能为空") Long dataId) {
        var instance = db.queryable(SysFlowInstanceEntity.class)
                .where(i -> i.modelId().eq(modelId))
                .where(i -> i.dataId().eq(dataId))
                .orderBy(i -> i.id().desc())
                .firstOrNull();
        if (instance == null) {
            return null;
        }
        var dto = new FlowInstanceSummaryDTO();
        dto.setInstanceId(instance.getId());
        dto.setBusinessId(instance.getBusinessId());
        dto.setState(instance.getState());
        dto.setTitle(instance.getTitle());
        dto.setCurrentNodeNames(instance.getCurrentNodeNames());
        dto.setWorkflowId(instance.getWorkflowId());
        //编辑在途标记：详情页顶显示"修改审批中"提示（data 仍为正式旧值）；发起草稿/新增未入库为 false
        dto.setPendingEdit(bizDataService.hasPendingEdit(instance.getId()));
        var userId = AuthSupport.getLoginId();
        if (userId != null) {
            var myTask = db.queryable(SysFlowTaskEntity.class)
                    .where(t -> t.instanceId().eq(instance.getId()))
                    .where(t -> t.assigneeId().eq(userId))
                    .where(t -> t.state().eq(FlowConst.TASK_PENDING))
                    .orderBy(t -> t.id().desc())
                    .firstOrNull();
            dto.setMyPendingTaskId(myTask == null ? null : myTask.getId());
        }
        return dto;
    }

    @Override
    public boolean hasAliveInstanceByData(@NotNull(message = "模型ID不能为空") Long modelId,
                                          @NotNull(message = "数据ID不能为空") Long dataId) {
        //判定口径与 FlowConst.INSTANCE_ALIVE_STATES 同源：任意一条活跃实例都算在途，不只看最新一条
        return db.queryable(SysFlowInstanceEntity.class)
                .where(i -> i.modelId().eq(modelId))
                .where(i -> i.dataId().eq(dataId))
                .where(i -> i.state().in(FlowConst.INSTANCE_ALIVE_STATES))
                .any();
    }

    @Override
    public String latestApprovedTitle(@NotNull(message = "模型ID不能为空") Long modelId,
                                      @NotNull(message = "数据ID不能为空") Long dataId) {
        var instance = db.queryable(SysFlowInstanceEntity.class)
                .where(i -> i.modelId().eq(modelId))
                .where(i -> i.dataId().eq(dataId))
                .where(i -> i.state().eq(FlowConst.STATE_APPROVED))
                .orderBy(i -> i.id().desc())
                .firstOrNull();
        return instance == null ? null : instance.getTitle();
    }

    @Override
    public List<FlowInstanceListDTO> instanceListByData(@NotNull(message = "模型ID不能为空") Long modelId,
                                                        @NotNull(message = "数据ID不能为空") Long dataId) {
        //单数据实例数有限（建档 + 历次编辑流程），id 倒序不分页
        var instances = db.queryable(SysFlowInstanceEntity.class)
                .where(i -> i.modelId().eq(modelId))
                .where(i -> i.dataId().eq(dataId))
                .orderBy(i -> i.id().desc())
                .toList();
        var result = new ArrayList<FlowInstanceListDTO>(instances.size());
        for (var instance : instances) {
            var item = new FlowInstanceListDTO();
            item.setId(instance.getId());
            item.setTitle(instance.getTitle());
            item.setWorkflowId(instance.getWorkflowId());
            item.setState(instance.getState());
            item.setStartTime(instance.getStartTime());
            result.add(item);
        }
        return result;
    }

    @Override
    public EasyPageResult<FlowDataChangeDTO> dataChanges(FlowDataChangePageQuery query) {
        //分片键=数据行创建年份：行不可读（如已逻辑删除被过滤）或物理不存在时返回空页
        var rowCreateTime = bizDataService.readDataCreateTime(query.getModelId(), query.getDataId());
        var logs = changeLogStore.pageByData(query.getModelId(), query.getDataId(), rowCreateTime,
                query.getPageNum(), query.getPageSize());
        return new DefaultPageResult<>(logs.getTotal(), buildChanges(logs.getData()));
    }

    // ==================== 进度与意见 ====================

    @Override
    public FlowProgressDTO progress(@NotNull(message = "实例ID不能为空") Long instanceId) {
        var instance = db.queryable(SysFlowInstanceEntity.class).whereById(instanceId).firstOrNull();
        AssertUtils.notNull(instance, "流程实例不存在");
        //定义存在性由 buildProgress 内的缓存解析统一校验，此处不再额外反序列化一份 FlowDefinition
        return buildProgress(instance, null);
    }

    /**
     * 流程操作/意见记录分页：id 倒序（最新在前）分页查询，含中文动作标签、操作人姓名/岗位/部门、接收人与待办停留时长。
     * 接收人：转办/加签/抄送解析自extra（userIds或targetUserId）；其余动作取时间上更晚的第一条有操作人记录（下一处理人），
     * 页面内找不到时做一次跨页导航扫描（id大于本页最大id的第一条有操作人记录），仍无且流程进行中时取当前待办任务的受理人；
     * 岗位/部门按操作人主岗位（无主岗位取任一岗位）及其首个部门解析；
     * 流程去向：强制跳转解析extra的from/to，其余取时间上更晚的第一条有节点名的记录（同样以跨页扫描兜底），
     * 仍无时按实例状态推导（进行中=当前节点，已退回=开始节点，终态为空）；
     * 时长：本记录与时间上更早一条记录的时差（毫秒），最早一条为null（页底记录以跨页扫描的最近更早记录补齐）。
     *
     * @param query 分页参数（instanceId/pageNum/pageSize 必传；实例存在性在此校验）
     * @return 分页结果（id 倒序）；无记录返回空页
     */
    @Override
    public EasyPageResult<FlowRecordDTO> recordPage(FlowRecordPageQuery query) {
        var instance = db.queryable(SysFlowInstanceEntity.class).whereById(query.getInstanceId()).firstOrNull();
        AssertUtils.notNull(instance, "流程实例不存在");
        var page = db.queryable(SysFlowRecordEntity.class)
                .where(r -> r.instanceId().eq(query.getInstanceId()))
                .orderBy(r -> r.id().desc())
                .toPageResult(query.getPageNum(), query.getPageSize());
        return new DefaultPageResult<>(page.getTotal(), buildRecordRows(page.getData(), instance));
    }

    /**
     * 当前流程定义原文：返回实例引用版本的定义JSON（实时读取，与 {@link #progress} 的生效定义同一真源，用于问题分析）。
     *
     * @param instanceId 实例ID（必传）
     * @return 当前流程定义JSON原文
     */
    @Override
    public String instanceDefinition(@NotNull(message = "实例ID不能为空") Long instanceId) {
        var instance = db.queryable(SysFlowInstanceEntity.class).whereById(instanceId).firstOrNull();
        AssertUtils.notNull(instance, "流程实例不存在");
        return flowEngineService.effectiveDefinitionJson(instance);
    }

    /**
     * 构建流程进度：生效定义原文返回（实时读取实例引用版本）+ 节点状态映射。
     * 节点取最近一轮执行记录：RUNNING→active（操作人=该节点全部操作记录+当前轮待办人）、
     * COMPLETED/REJECTED→completed（操作人=该节点全部操作记录）、SKIPPED→skipped；未到达节点不返回。
     * 连线另返回全实例令牌的激活边并集：即实际走过的边，供前端按真实路径点亮（而非用两端节点都到达反推）。
     *
     * @param instance 流程实例（含版本引用）
     * @param def      生效定义解析结果（调用方已持有则传入；定义本身由 {@link #definitionMap} 缓存解析，此处不再使用）
     * @return 进度数据
     */
    private FlowProgressDTO buildProgress(SysFlowInstanceEntity instance, FlowDefinition def) {
        var dto = new FlowProgressDTO();
        dto.setDefinition(definitionMap(instance));
        //定义解析失败视为实例数据损坏：与原先 parseDefinition 的校验口径一致（不静默返回空定义）
        AssertUtils.notNull(dto.getDefinition(), "流程定义解析失败");
        var status = new FlowInstanceStatusDTO();
        status.setDefinitionId(instance.getWorkflowId());
        status.setInstanceId(instance.getId());
        status.setState(instance.getState());
        //最近一轮：同节点多条记录（退回重入/并行）取ID最大者，由SQL按节点分组取max(id)后仅回表这些行
        var latestByNode = new LinkedHashMap<String, SysFlowNodeInstanceEntity>();
        loadLatestNodeInstances(instance.getId()).forEach(ni -> latestByNode.putIfAbsent(ni.getNodeId(), ni));
        //全部操作记录按节点分组供已完成/进行中节点展示轨迹；进行中节点额外以无动作条目补充当前轮待办人
        var activeIds = latestByNode.values().stream()
                .filter(ni -> FlowConst.NODE_RUNNING.equals(ni.getState()))
                .map(SysFlowNodeInstanceEntity::getId)
                .toList();
        var activeTasks = ListUtils.isEmpty(activeIds) ? List.<SysFlowTaskEntity>of()
                : db.queryable(SysFlowTaskEntity.class)
                .where(t -> t.nodeInstanceId().in(activeIds))
                .where(t -> t.state().in(List.of(FlowConst.TASK_PENDING, FlowConst.TASK_DONE)))
                .toList();
        //按节点执行记录ID建索引：避免节点循环内对 activeTasks 全量重复扫描（nodes × tasks）
        var tasksByNodeInstance = activeTasks.stream()
                .filter(t -> t.getNodeInstanceId() != null)
                .collect(Collectors.groupingBy(SysFlowTaskEntity::getNodeInstanceId));
        var records = db.queryable(SysFlowRecordEntity.class)
                .where(r -> r.instanceId().eq(instance.getId()))
                .orderBy(r -> r.id().asc())
                .toList();
        var recordsByNode = records.stream()
                .filter(r -> r.getNodeId() != null)
                .collect(Collectors.groupingBy(SysFlowRecordEntity::getNodeId));
        //用户名批量回填（操作人 + 待办人）
        var userIds = new ArrayList<Long>();
        records.forEach(r -> {
            if (r.getOperatorId() != null) {
                userIds.add(r.getOperatorId());
            }
        });
        activeTasks.forEach(t -> userIds.add(t.getAssigneeId()));
        var nameMap = userNames(userIds);
        var nodeStatuses = new ArrayList<FlowNodeStatusDTO>();
        for (var ni : latestByNode.values()) {
            var nodeStatus = new FlowNodeStatusDTO();
            nodeStatus.setNodeId(ni.getNodeId());
            nodeStatus.setStartTime(ni.getStartTime());
            nodeStatus.setEndTime(ni.getEndTime());
            var operators = new ArrayList<FlowNodeOperatorDTO>();
            switch (ni.getState()) {
                case FlowConst.NODE_RUNNING -> {
                    nodeStatus.setStatus("active");
                    //操作轨迹取自全部记录（暂存等不改任务的动作同样可见，与"处理意见"同源）；当前轮待办人无记录，追加于后
                    appendRecordOperators(operators, recordsByNode.getOrDefault(ni.getNodeId(), List.of()), nameMap);
                    tasksByNodeInstance.getOrDefault(ni.getId(), List.of()).stream()
                            .filter(t -> FlowConst.TASK_PENDING.equals(t.getState()))
                            .forEach(t -> operators.add(buildOperator(t.getAssigneeId(), nameMap.get(t.getAssigneeId()),
                                    null, null, null)));
                }
                case FlowConst.NODE_SKIPPED -> nodeStatus.setStatus("skipped");
                default -> {
                    //COMPLETED/REJECTED 均视为已完成（前端无 rejected 状态）
                    nodeStatus.setStatus("completed");
                    appendRecordOperators(operators, recordsByNode.getOrDefault(ni.getNodeId(), List.of()), nameMap);
                }
            }
            nodeStatus.setOperators(operators);
            nodeStatuses.add(nodeStatus);
        }
        //激活边并集：同一实例并行分支各令牌各记一段，取并集即实际走过的连线；令牌消耗后行仍保留，历史实例同样可回溯
        var activatedEdgeIds = new HashSet<String>();
        db.queryable(SysFlowTokenEntity.class)
                .where(t -> t.instanceId().eq(instance.getId()))
                .toList()
                .forEach(t -> {
                    if (StringUtils.isEmpty(t.getActivatedEdges())) {
                        return;
                    }
                    List<?> edges = JsonUtils.deserialize(t.getActivatedEdges(), List.class);
                    if (edges != null) {
                        edges.forEach(edge -> activatedEdgeIds.add(String.valueOf(edge)));
                    }
                });
        status.setActivatedEdgeIds(new ArrayList<>(activatedEdgeIds));
        status.setNodeStatuses(nodeStatuses);
        dto.setStatus(status);
        return dto;
    }

    /**
     * 取实例每个节点最新一条执行记录：SQL 侧按 nodeId 分组取 max(id)，再按ID批量回表，
     * 避免长周期实例（多轮退回重入/并行分支/加签转办）把全部节点记录加载到内存后再分组
     *
     * @param instanceId 实例ID
     * @return 每节点最新一条执行记录（ID倒序）；无记录返回空列表
     */
    private List<SysFlowNodeInstanceEntity> loadLatestNodeInstances(Long instanceId) {

        var latestIds = db.queryable(SysFlowNodeInstanceEntity.class)
                .where(ni -> ni.instanceId().eq(instanceId))
                .groupBy(ni -> GroupKeys.of(ni.nodeId()))
                .select(group -> Select.DRAFT.of(group.key1(), group.max(ni -> ni.id())))
                .toList()
                .stream()
                .map(draft -> draft.getValue2())
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (latestIds.isEmpty()) {
            return List.of();
        }
        //同节点ID分组保证唯一，回表即为每节点一条
        return db.queryable(SysFlowNodeInstanceEntity.class)
                .where(ni -> ni.id().in(latestIds))
                .orderBy(ni -> ni.id().desc())
                .toList();
    
    }

    /**
     * 生效定义的Map形态（进度接口下发用）：按实例ID+定义版本做进程内缓存，避免每次打开详情都重新反序列化整份定义。
     * 返回值只读共享，调用方不得修改；缓存超上限整体清空，防止长期运行无界增长
     *
     * @param instance 流程实例
     * @return 定义Map（可能为null）
     */
    private Map<String, Object> definitionMap(SysFlowInstanceEntity instance) {

        var key = instance.getId() + ":" + instance.getWorkflowVersion();
        var cached = DEFINITION_MAP_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        Map<String, Object> parsed = JsonUtils.deserialize(flowEngineService.effectiveDefinitionJson(instance));
        if (parsed == null) {
            return null;
        }
        if (DEFINITION_MAP_CACHE.size() >= DEFINITION_MAP_CACHE_LIMIT) {
            DEFINITION_MAP_CACHE.clear();
        }
        DEFINITION_MAP_CACHE.put(key, parsed);
        return parsed;
    
    }

    /**
     * 组装分页记录行（与入参同序：id 倒序=最新在前）。
     * 跨页语义：页顶/页底边界记录的「下一条有操作人记录」「下一条有节点名记录」「更早一条记录」分别做一次
     * 单行导航查询补齐（每页至多三查询，全页共用），使接收人/流程去向/停留时长在翻页后与全量一致。
     *
     * @param records  当前页记录（id 倒序）
     * @param instance 流程实例（状态兜底与待办人兜底用；存在性由调用方保证）
     * @return 记录行列表；空页返回空列表
     */
    private List<FlowRecordDTO> buildRecordRows(List<SysFlowRecordEntity> records, SysFlowInstanceEntity instance) {
        if (ListUtils.isEmpty(records)) {
            return List.of();
        }
        //extra中的显式接收人（转办/加签/抄送）
        var targetsByRecord = new HashMap<Long, List<Long>>();
        records.forEach(r -> {
            var targets = parseTargetIds(r.getExtra());
            if (!targets.isEmpty()) {
                targetsByRecord.put(r.getId(), targets);
            }
        });
        //当前待办人：流程进行中且后面再无操作记录时，接收人只能取待办任务的受理人
        var pendingAssigneeIds = FlowConst.STATE_RUNNING.equals(instance.getState())
                ? db.queryable(SysFlowTaskEntity.class)
                .where(t -> t.instanceId().eq(instance.getId()))
                .where(t -> t.state().eq(FlowConst.TASK_PENDING))
                .toList().stream()
                .map(SysFlowTaskEntity::getAssigneeId)
                .filter(Objects::nonNull)
                .distinct()
                .toList()
                : List.<Long>of();
        //页边界跨页导航扫描（各单行）：页顶之上更晚的第一条有操作人记录、更晚的第一条有节点名记录、页底之下更早的最近一条记录
        var crossNextOperator = db.queryable(SysFlowRecordEntity.class)
                .where(r -> r.instanceId().eq(instance.getId()))
                .where(r -> r.id().gt(records.getFirst().getId()))
                .where(r -> r.operatorId().isNotNull())
                .orderBy(r -> r.id().asc())
                .limit(0, 1).firstOrNull();
        var crossNextNode = db.queryable(SysFlowRecordEntity.class)
                .where(r -> r.instanceId().eq(instance.getId()))
                .where(r -> r.id().gt(records.getFirst().getId()))
                .where(r -> r.nodeName().isNotNull())
                .where(r -> r.nodeName().ne(""))
                .orderBy(r -> r.id().asc())
                .limit(0, 1).firstOrNull();
        var crossPrev = db.queryable(SysFlowRecordEntity.class)
                .where(r -> r.instanceId().eq(instance.getId()))
                .where(r -> r.id().lt(records.getLast().getId()))
                .orderBy(r -> r.id().desc())
                .limit(0, 1).firstOrNull();
        //用户名批量回填（操作人+接收人+待办人+跨页下一条操作人）
        var userIds = new ArrayList<Long>();
        records.forEach(r -> {
            if (r.getOperatorId() != null) {
                userIds.add(r.getOperatorId());
            }
            //转办记录会作为其前一条记录的接收人来源（取被转走的原办理人），姓名须一并回填
            var sourceAssigneeId = parseSourceAssigneeId(r.getExtra());
            if (sourceAssigneeId != null) {
                userIds.add(sourceAssigneeId);
            }
        });
        targetsByRecord.values().forEach(userIds::addAll);
        userIds.addAll(pendingAssigneeIds);
        var crossNextAssigneeId = resolveNextAssigneeId(null, -1, crossNextOperator);
        if (crossNextAssigneeId != null) {
            userIds.add(crossNextAssigneeId);
        }
        var nameMap = userNames(userIds);
        //操作人岗位/部门（主岗位链）
        var orgNames = userOrgNames(records.stream().map(SysFlowRecordEntity::getOperatorId).toList());
        var dtos = new ArrayList<FlowRecordDTO>(records.size());
        for (int i = 0; i < records.size(); i++) {
            var r = records.get(i);
            var dto = new FlowRecordDTO();
            dto.setId(r.getId());
            dto.setNodeId(r.getNodeId());
            dto.setNodeName(r.getNodeName());
            dto.setOperatorId(r.getOperatorId());
            dto.setOperatorName(r.getOperatorId() == null ? "系统" : nameMap.get(r.getOperatorId()));
            //operatorId 为 null 的系统动作记录：不可变 Map.get(null) 会抛 NPE，须先判空
            dto.setOperatorPost(r.getOperatorId() == null ? null : orgNames.posts().get(r.getOperatorId()));
            dto.setOperatorDept(r.getOperatorId() == null ? null : orgNames.depts().get(r.getOperatorId()));
            dto.setAction(r.getAction());
            //ACTION_LABELS为不可变Map，getOrDefault(null,..)会抛NPE（如流程结束系统记录action为null），须先判空
            dto.setActionLabel(r.getAction() == null ? null : ACTION_LABELS.getOrDefault(r.getAction(), r.getAction()));
            dto.setComment(r.getComment());
            dto.setCreateTime(r.getCreateTime());
            //接收人：优先extra显式目标，其次时间上更晚的最近一条有操作人记录（页面内优先、跨页扫描兜底），最后当前待办人
            var targetIds = targetsByRecord.get(r.getId());
            if (targetIds == null) {
                var nextAssigneeId = resolveNextAssigneeId(records, i, crossNextOperator);
                targetIds = nextAssigneeId != null ? List.of(nextAssigneeId) : pendingAssigneeIds;
            }
            dto.setTargetIds(targetIds);
            dto.setTargetNames(targetIds.stream().map(id -> targetName(nameMap, id)).toList());
            //流程去向：强制跳转取extra的from/to，其余取时间上更晚的第一条有节点名记录（跨页扫描兜底），仍无时按实例状态兜底
            if (FlowConst.ACTION_FORCE_JUMP.equals(r.getAction())) {
                var jump = parseJumpExtra(r.getExtra());
                dto.setFromNodeNames(jump.from());
                dto.setNextNodeName(jump.to());
            } else {
                var nextNode = "";
                for (int j = i - 1; j >= 0; j--) {
                    if (StringUtils.isNotEmpty(records.get(j).getNodeName())) {
                        nextNode = records.get(j).getNodeName();
                        break;
                    }
                }
                if (StringUtils.isEmpty(nextNode) && crossNextNode != null) {
                    nextNode = crossNextNode.getNodeName();
                }
                if (StringUtils.isEmpty(nextNode)) {
                    if (FlowConst.STATE_RUNNING.equals(instance.getState())) {
                        nextNode = instance.getCurrentNodeNames();
                    } else if (FlowConst.STATE_REJECTED.equals(instance.getState())) {
                        nextNode = "开始节点";
                    }
                }
                dto.setNextNodeName(StringUtils.isEmpty(nextNode) ? null : nextNode);
            }
            //停留时长：与时间上更早一条记录的时差（页底记录以跨页扫描的最近更早记录补齐，最早一条为null）
            var prev = i + 1 < records.size() ? records.get(i + 1) : crossPrev;
            if (prev != null && r.getCreateTime() != null && prev.getCreateTime() != null) {
                var millis = Duration.between(prev.getCreateTime(), r.getCreateTime()).toMillis();
                if (millis >= 0) {
                    dto.setDurationMillis(millis);
                }
            }
            dtos.add(dto);
        }
        return dtos;
    }

    /**
     * 解析记录extra中的接收人用户ID（加签/抄送存{"userIds":[...]}，转办存{"targetUserId":id}）
     *
     * @param extra 扩展信息JSON（可为空）
     * @return 接收人用户ID列表（无则空列表）
     */
    private List<Long> parseTargetIds(String extra) {
        if (StringUtils.isEmpty(extra)) {
            return List.of();
        }
        Map<String, Object> map = JsonUtils.deserialize(extra, Map.class);
        if (map == null) {
            return List.of();
        }
        if (map.get("userIds") instanceof List<?> rawIds && !rawIds.isEmpty()) {
            return rawIds.stream()
                    .filter(Number.class::isInstance)
                    .map(o -> ((Number) o).longValue())
                    .toList();
        }
        //转办写入的是单值targetUserId（引擎侧既有格式），与userIds同为显式接收人
        if (map.get("targetUserId") instanceof Number targetUserId) {
            return List.of(targetUserId.longValue());
        }
        return List.of();
    }

    /**
     * 解析转办记录extra中的原办理人（标识被转走的人）
     *
     * @param extra 扩展信息JSON（可为空）
     * @return 原办理人用户ID；无则null
     */
    private Long parseSourceAssigneeId(String extra) {
        if (StringUtils.isEmpty(extra)) {
            return null;
        }
        Map<String, Object> map = JsonUtils.deserialize(extra, Map.class);
        if (map == null) {
            return null;
        }
        if (map.get("sourceAssigneeId") instanceof Number sourceAssigneeId) {
            return sourceAssigneeId.longValue();
        }
        return null;
    }

    /**
     * 解析某条记录之后实际收到待办的人：取时间上更晚的最近一条有操作人记录（页面内优先、跨页兜底）；
     * 命中转办记录时取其上记录的原办理人，避免未处理就被转办的历史接收人被转办人覆盖
     *
     * @param records           当前页记录（id 倒序；跨页场景传null）
     * @param index             当前记录下标（跨页场景传-1）
     * @param crossNextOperator 跨页扫描到的更晚最近一条有操作人记录（可为null）
     * @return 接收人用户ID；无则null
     */
    private Long resolveNextAssigneeId(List<SysFlowRecordEntity> records, int index,
                                       SysFlowRecordEntity crossNextOperator) {
        var next = records == null ? null : nextOperator(records, index);
        if (next == null) {
            next = crossNextOperator;
        }
        if (next == null) {
            return null;
        }
        if (FlowConst.ACTION_TRANSFER.equals(next.getAction())) {
            var sourceAssigneeId = parseSourceAssigneeId(next.getExtra());
            if (sourceAssigneeId != null) {
                return sourceAssigneeId;
            }
        }
        return next.getOperatorId();
    }

    /**
     * 解析强制跳转记录extra中的来源/目标节点名（存{"from":来源节点名清单,"to":目标节点名}格式）
     *
     * @param extra 扩展信息JSON（可为空）
     * @return from->来源节点名清单原文、to->目标节点名（缺省空串）
     */
    private JumpExtra parseJumpExtra(String extra) {
        if (StringUtils.isEmpty(extra)) {
            return new JumpExtra("", "");
        }
        Map<String, Object> map = JsonUtils.deserialize(extra, Map.class);
        var from = map != null && map.get("from") instanceof String s ? s : "";
        var to = map != null && map.get("to") instanceof String s ? s : "";
        return new JumpExtra(from, to);
    }

    /**
     * 强制跳转去向解析结果
     *
     * @param from 来源节点名清单（逗号分隔原文）
     * @param to   目标节点名
     */
    private record JumpExtra(String from, String to) {
    }

    /**
     * 批量解析用户岗位/部门展示名（主岗位及其首个部门）
     *
     * @param userIds 用户ID列表（可空可含null）
     * @return userId->岗位名与userId->部门名（无解析结果者缺键）
     */
    private OrgNames userOrgNames(List<Long> userIds) {
        var ids = userIds == null ? List.<Long>of() : userIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return new OrgNames(new HashMap<>(), new HashMap<>());
        }
        //主岗位（无主岗位取任一岗位）
        var userPosts = db.queryable(SysUserPostEntity.class)
                .where(up -> up.userId().in(ids))
                .orderBy(up -> up.mainPost().desc())
                .toList();
        var primaryPost = new LinkedHashMap<Long, Long>();
        userPosts.forEach(up -> {
            if (up.getPostId() != null) {
                primaryPost.putIfAbsent(up.getUserId(), up.getPostId());
            }
        });
        if (primaryPost.isEmpty()) {
            return new OrgNames(new HashMap<>(), new HashMap<>());
        }
        var postIds = primaryPost.values().stream().distinct().toList();
        var postNames = db.queryable(SysPostEntity.class)
                .whereByIds(postIds).toList().stream()
                .collect(Collectors.toMap(SysPostEntity::getId, SysPostEntity::getName, (a, _) -> a));
        var posts = new HashMap<Long, String>();
        primaryPost.forEach((uid, pid) -> posts.put(uid, postNames.get(pid)));
        //岗位首个部门
        var deptByPost = new HashMap<Long, Long>();
        db.queryable(SysPostDeptEntity.class)
                .where(pd -> pd.postId().in(postIds))
                .toList()
                .forEach(pd -> deptByPost.putIfAbsent(pd.getPostId(), pd.getDeptId()));
        var depts = new HashMap<Long, String>();
        var deptIds = deptByPost.values().stream().filter(Objects::nonNull).distinct().toList();
        if (!deptIds.isEmpty()) {
            var deptNames = db.queryable(SysDeptEntity.class)
                    .whereByIds(deptIds).toList().stream()
                    .collect(Collectors.toMap(SysDeptEntity::getId, SysDeptEntity::getName, (a, _) -> a));
            primaryPost.forEach((uid, pid) -> {
                var deptId = deptByPost.get(pid);
                if (deptId != null) {
                    depts.put(uid, deptNames.get(deptId));
                }
            });
        }
        return new OrgNames(posts, depts);
    }

    /**
     * 接收人展示名
     *
     * @param nameMap userId->姓名
     * @param userId  接收人用户ID（可为null）
     * @return 展示名（姓名解析不到时返回占位名，保证与targetIds等长）
     */
    private String targetName(Map<Long, String> nameMap, Long userId) {
        var name = userId == null ? null : nameMap.get(userId);
        return StringUtils.isEmpty(name) ? UNKNOWN_USER_NAME : name;
    }

    /**
     * 取页面内时间上更晚的最近一条有操作人的记录（当前记录接收人展示；接收人是谁就是谁，不排除同操作人）
     *
     * @param records 当前页记录（id 倒序=最新在前）
     * @param index   当前记录下标
     * @return 更晚的最近一条有操作人记录（页面内无则null，由调用方跨页扫描兜底）
     */
    private SysFlowRecordEntity nextOperator(List<SysFlowRecordEntity> records, int index) {
        for (int i = index - 1; i >= 0; i--) {
            var next = records.get(i);
            if (next.getOperatorId() != null) {
                return next;
            }
        }
        return null;
    }

    /**
     * 岗位/部门名称批量解析结果
     *
     * @param posts userId->岗位名
     * @param depts userId->部门名
     */
    private record OrgNames(Map<Long, String> posts, Map<Long, String> depts) {
    }

    /**
     * 构建节点操作人信息（进行中节点的操作人动作/意见/时间为null）
     *
     * @param userId      用户ID（可为null）
     * @param userName    用户姓名（可为null）
     * @param action      操作动作（见 FlowConst.ACTION_*，可为null）
     * @param comment     处理意见（可为null）
     * @param operateTime 操作时间（可为null）
     * @return 操作人信息（字段与前端 NodeOperator 对齐）
     */
    private FlowNodeOperatorDTO buildOperator(Long userId, String userName, String action, String comment,
                                              java.time.LocalDateTime operateTime) {
        var operator = new FlowNodeOperatorDTO();
        operator.setUserId(userId);
        operator.setUserName(userName);
        operator.setAction(action);
        operator.setComment(comment);
        operator.setOperateTime(operateTime);
        return operator;
    }

    /**
     * 将节点操作记录映射为操作人条目追加到列表（节点全量操作轨迹，含暂存等不改任务的动作）。
     *
     * @param operators 操作人列表（追加写入）
     * @param records   该节点的操作记录（按时间升序）
     * @param nameMap   用户ID→姓名映射
     */
    private void appendRecordOperators(List<FlowNodeOperatorDTO> operators, List<SysFlowRecordEntity> records,
                                       Map<Long, String> nameMap) {
        for (var record : records) {
            var operatorName = record.getOperatorId() == null ? "系统" : nameMap.get(record.getOperatorId());
            operators.add(buildOperator(record.getOperatorId(), operatorName,
                    record.getAction(), record.getComment(), record.getCreateTime()));
        }
    }

    // ==================== 视图解析 ====================

    /**
     * 解析人工节点表单视图schema：按设备取 pcView/mobileView（移动端未配置时回落PC端）。
     * 视图引用兼容两种历史格式：{code,version} 对象 / 视图ID字符串。
     *
     * @param instance 流程实例（定位业务）
     * @param props    人工节点属性（可为null）
     * @param device   设备（mobile/pc）
     * @return 合并后的视图schema；未配置或解析失败返回null（前端回退字段自动渲染）
     */
    private Map<String, Object> resolveManualViewSchema(SysFlowInstanceEntity instance, FlowNodeProps.Manual props,
                                                        String device) {
        if (props == null) {
            return null;
        }
        var viewRef = pickDeviceView(props.getPcView(), props.getMobileView(), device);
        return viewRef == null ? null : resolveViewSchema(instance.getBusinessId(), viewRef);
    }

    /**
     * 详情页视图（按查看人解析，优先级从高到低）：
     * 1.查看人在本实例有任务记录 → 取最近一条任务对应人工节点的视图（全状态任务均算参与）；
     * 2.仅发起未产生任务 → 取开始节点视图；
     * 3.未参与（非发起人且无任务，含抄送人）→ 取业务组件配置的详情视图（调用方传入）；
     * 4.兜底开始节点视图（历史流程未配置时为null，前端回退字段自动渲染）。
     *
     * @param instance          流程实例（含版本引用）
     * @param def               定义解析结果
     * @param device            设备（mobile/pc）
     * @param detailViewCode    业务组件配置的详情视图编码（可空）
     * @param detailViewVersion 详情视图版本号（可空=最新版本）
     * @return 视图schema或null（前端回退字段自动渲染）
     */
    private Map<String, Object> resolveDetailViewSchema(SysFlowInstanceEntity instance, FlowDefinition def, String device,
                                                        String detailViewCode, Integer detailViewVersion) {
        var userId = AuthSupport.getLoginIdNotNull();
        //查看人最近一条任务（任务表不物理删除，历史任务可查；PENDING/DONE/CANCELLED全状态均算参与）
        var task = db.queryable(SysFlowTaskEntity.class)
                .where(t -> t.instanceId().eq(instance.getId()))
                .where(t -> t.assigneeId().eq(userId))
                .orderBy(t -> t.id().desc())
                .firstOrNull();
        if (task != null) {
            var node = def.getNode(task.getNodeId());
            if (node != null && FlowNodeRegistry.isManualType(node.getType())) {
                var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Manual.class);
                var schema = resolveManualViewSchema(instance, props, device);
                if (schema != null) {
                    return schema;
                }
            }
        }
        //开始节点视图：仅发起未产生任务的人优先使用；同样作为最终兜底
        var startSchema = resolveStartViewSchema(instance, def, device);
        if (userId.equals(instance.getInitiatorId()) && startSchema != null) {
            return startSchema;
        }
        //业务组件配置的详情视图（未参与人；消息中心/实例直开等无组件上下文的入口不传参，自然跳过）
        if (StringUtils.isNotEmpty(detailViewCode)) {
            var ref = new HashMap<String, Object>();
            ref.put("code", detailViewCode);
            if (detailViewVersion != null) {
                ref.put("version", detailViewVersion);
            }
            var schema = resolveViewSchema(instance.getBusinessId(), ref);
            if (schema != null) {
                return schema;
            }
        }
        return startSchema;
    }

    /**
     * 开始节点视图解析：按设备取 pcView/mobileView（移动端未配置时回落PC端）。
     * 详情场景未配置返回null静默回落自动表单（新增场景的必填报错口径见 BizDataService.resolveWorkflowStartForm）。
     *
     * @param instance 流程实例（定位业务）
     * @param def      定义解析结果
     * @param device   设备（mobile/pc）
     * @return 合并后的视图schema；未配置或解析失败返回null
     */
    private Map<String, Object> resolveStartViewSchema(SysFlowInstanceEntity instance, FlowDefinition def, String device) {
        var startNode = def.getStartNode();
        if (startNode == null) {
            return null;
        }
        var props = FlowNodeProps.convert(startNode.getProperties(), FlowNodeProps.Start.class);
        if (props == null) {
            return null;
        }
        var viewRef = pickDeviceView(props.getPcView(), props.getMobileView(), device);
        return viewRef == null ? null : resolveViewSchema(instance.getBusinessId(), viewRef);
    }

    /**
     * 按设备选取视图引用：移动端优先移动视图（为空回落PC端），PC端取PC视图（为空回落移动端）
     *
     * @param pcView     PC端视图引用（可空）
     * @param mobileView 移动端视图引用（可空）
     * @param device     设备（mobile/pc）
     * @return 视图引用；两端均未配置返回null
     */
    private Object pickDeviceView(Object pcView, Object mobileView, String device) {
        if (DEVICE_MOBILE.equals(device) && mobileView != null) {
            return mobileView;
        }
        return pcView != null ? pcView : mobileView;
    }

    /**
     * 视图引用 → 合并后的视图schema（{code,version} 对象 / 视图ID字符串两种格式）
     *
     * @param businessId 业务ID
     * @param viewRef    节点属性中的视图引用值（不为null）
     * @return 视图schema；解析失败返回null（前端回退字段自动渲染）
     */
    private Map<String, Object> resolveViewSchema(Long businessId, Object viewRef) {
        if (viewRef instanceof Map<?, ?> ref) {
            var code = Objects.toString(ref.get("code"), null);
            if (StringUtils.isEmpty(code)) {
                return null;
            }
            var version = ref.get("version") instanceof Number number ? number.intValue() : null;
            return bizDesignService.getViewSchemaByCode(businessId, code, version);
        }
        //legacy：节点属性存的是视图ID字符串，查视图编码后按最新版本取（与 BizDataService.buildViewForm 同策略）
        long viewId;
        try {
            viewId = Long.parseLong(viewRef.toString().trim());
        } catch (NumberFormatException e) {
            return null;
        }
        var view = db.queryable(SysBizViewEntity.class).whereById(viewId).firstOrNull();
        if (view == null || StringUtils.isEmpty(view.getCode())) {
            return null;
        }
        return bizDesignService.getViewSchemaByCode(businessId, view.getCode(), null);
    }

    // ==================== 工具 ====================

    /**
     * 组装业务数据变更记录展示 DTO（diff 展开为条目列表，变更人姓名回填，系统动作为"系统"）
     *
     * @param logs 当前页变更日志（id 倒序）
     * @return 变更记录列表；空页返回空列表
     */
    private List<FlowDataChangeDTO> buildChanges(List<SysBizDataChangeLogEntity> logs) {
        if (ListUtils.isEmpty(logs)) {
            return List.of();
        }
        var nameMap = userNames(logs.stream().map(SysBizDataChangeLogEntity::getCreateBy).toList());
        //来源实例标题批量反查（变更日志只存实例ID；无来源实例的历史日志为空，前端按"—"展示）
        var instanceIds = logs.stream().map(SysBizDataChangeLogEntity::getInstanceId)
                .filter(Objects::nonNull).distinct().toList();
        var titleMap = new HashMap<Long, String>();
        if (ListUtils.isNotEmpty(instanceIds)) {
            db.queryable(SysFlowInstanceEntity.class)
                    .where(i -> i.id().in(instanceIds))
                    .toList()
                    .forEach(i -> titleMap.put(i.getId(), i.getTitle()));
        }
        var changes = new ArrayList<FlowDataChangeDTO>(logs.size());
        for (var log : logs) {
            var change = new FlowDataChangeDTO();
            change.setId(log.getId());
            change.setOperatorId(log.getCreateBy());
            //脚本节点无登录态 create_by 为空，显示"系统"（与流转记录口径一致）
            change.setOperatorName(log.getCreateBy() == null ? "系统" : nameMap.get(log.getCreateBy()));
            change.setIp(log.getCreateIp());
            change.setCreateTime(log.getCreateTime());
            change.setInstanceId(log.getInstanceId());
            change.setInstanceTitle(log.getInstanceId() == null ? null : titleMap.get(log.getInstanceId()));
            change.setItems(parseChangeItems(log.getDiff()));
            changes.add(change);
        }
        return changes;
    }

    /**
     * 解析变更日志 diff JSON 为展示条目（field=主表字段 / sub=子表明细整体；解析失败返回空列表，不阻断表单页）
     *
     * @param diff diff JSON
     * @return 条目列表
     */
    private List<FlowDataChangeDTO.Item> parseChangeItems(String diff) {
        if (StringUtils.isEmpty(diff)) {
            return List.of();
        }
        try {
            BizDataChangeDiff parsed = JsonUtils.deserialize(diff, BizDataChangeDiff.class);
            var items = new ArrayList<FlowDataChangeDTO.Item>();
            if (parsed == null) {
                return items;
            }
            if (ListUtils.isNotEmpty(parsed.getFields())) {
                for (var f : parsed.getFields()) {
                    var item = new FlowDataChangeDTO.Item();
                    item.setKind("field");
                    item.setFieldKey(f.getFieldKey());
                    item.setFieldName(f.getFieldName());
                    item.setOldValue(f.getOldValue());
                    item.setNewValue(f.getNewValue());
                    items.add(item);
                }
            }
            if (ListUtils.isNotEmpty(parsed.getSubs())) {
                for (var s : parsed.getSubs()) {
                    var item = new FlowDataChangeDTO.Item();
                    item.setKind("sub");
                    item.setFieldKey(s.getSubModelCode());
                    item.setFieldName(s.getSubModelName());
                    item.setOldValue(s.getOldValue());
                    item.setNewValue(s.getNewValue());
                    items.add(item);
                }
            }
            return items;
        } catch (Exception e) {
            log.warn("变更日志diff解析失败: {}", e.getMessage());
            return List.of();
        }
    }

    /**
     * 解析实例的生效定义（实时读取实例引用版本；原文保留节点坐标）
     *
     * @param instance 流程实例（版本引用非空）
     * @return 定义对象，解析失败报错（实例数据损坏）
     */
    private FlowDefinition parseDefinition(SysFlowInstanceEntity instance) {
        FlowDefinition def = JsonUtils.deserialize(flowEngineService.effectiveDefinitionJson(instance), FlowDefinition.class);
        AssertUtils.notNull(def, "流程定义解析失败");
        return def;
    }

    /**
     * 批量查用户姓名（自动去重去null，分批500）
     *
     * @param userIds 用户ID列表（可含null）
     * @return 用户ID→姓名映射（sys_user查无的回退sys_admin超管，均无者不含）
     */
    private Map<Long, String> userNames(List<Long> userIds) {
        var ids = userIds == null ? List.<Long>of()
                : userIds.stream().filter(Objects::nonNull).distinct().toList();
        //统一返回HashMap：调用方存在map.get(key)动态查找，不可变Map遇null key会抛NPE（HashMap.get(null)安全）
        var map = new java.util.HashMap<Long, String>();
        if (ids.isEmpty()) {
            return map;
        }
        for (var part : ListUtils.splitList(ids, 500)) {
            userService.getByIds(part, null).forEach(u -> map.put(u.getId(), u.getName()));
        }
        //超管账号在sys_admin表不在sys_user中（如强制跳转/结束记录的操作人），仅对缺失ID批量 in 查询回填，
        //不再 getList() 取整张超管表（每请求全表装配）
        var missing = ids.stream().filter(id -> !map.containsKey(id)).toList();
        if (!missing.isEmpty()) {
            for (var part : ListUtils.splitList(missing, 500)) {
                var admins = db.queryable(SysAdminEntity.class)
                        .where(a -> a.id().in(part))
                        .select(a -> Select.of(SysAdminDTO.class, a.FETCHER.id().name()))
                        .toList();
                admins.forEach(admin -> {
                    if (admin.getName() != null) {
                        map.put(admin.getId(), admin.getName());
                    }
                });
            }
        }
        return map;
    }

}

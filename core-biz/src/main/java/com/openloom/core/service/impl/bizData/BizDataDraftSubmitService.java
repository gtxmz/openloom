package com.openloom.core.service.impl.bizData;

import com.easy.query.core.api.client.EasyQueryClient;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.basic.api.flat.MapQueryable;
import com.easy.query.core.basic.jdbc.executor.internal.enumerable.JdbcStreamResult;
import com.easy.query.core.common.MapValue;
import com.easy.query.core.expression.parser.core.base.WherePredicate;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.*;
import com.openloom.common.utils.*;
import com.openloom.core.domain.bizData.*;
import com.openloom.core.domain.bizData.proxy.SysBizDataTemplateEntityProxy;
import com.openloom.core.domain.bizDesign.*;
import com.openloom.core.domain.bizModule.SysBusinessDTO;
import com.openloom.core.domain.bizQuery.BizQueryConstants;
import com.openloom.core.domain.file.FileContext;
import com.openloom.core.domain.file.FileContextType;
import com.openloom.core.domain.file.SysFileContextEntity;
import com.openloom.core.domain.flow.*;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.domain.user.SimpleSysUserDTO;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.*;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizCalc.IBizCalcService;
import com.openloom.core.service.bizData.IBizDataDraftService;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.bizDesign.IBizDesignService;
import com.openloom.core.service.bizModule.IBizModelService;
import com.openloom.core.service.file.IFileCleanupService;
import com.openloom.core.service.flow.IFlowDraftService;
import com.openloom.core.service.flow.IFlowEngineService;
import com.openloom.core.service.flow.IFlowQueryService;
import com.openloom.core.service.impl.bizDesign.BizModelMetaService;
import com.openloom.core.service.impl.bizDesign.BizScriptExecutor;
import com.openloom.core.service.perm.IFieldPermService;
import com.openloom.core.service.perm.IPermService;
import com.openloom.core.service.user.IUserService;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.utils.ContextUtils;
import com.openloom.core.utils.DbUtils;
import com.openloom.core.service.impl.bizDesign.ContentSanitizer;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.Valid;
import tools.jackson.core.type.TypeReference;

import java.sql.Clob;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.openloom.core.domain.bizDesign.BizDesignFieldConstants.FIELD_KEY_PATTERN;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import static com.openloom.core.service.impl.schema.DynamicTableFacade.columnName;
import com.openloom.core.service.impl.auth.AuthSupport;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import com.easy.query.api.proxy.client.EasyEntityQuery;
import static com.openloom.core.service.impl.bizData.BizDataSchemaSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataFilterSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataRowSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataBillSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataTypes.*;

/**
 * {@code BizDataService} 拆分协作类：Draft 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizDataDraftSubmitService {

    @Inject
    private BizDataAuditService auditService;
    @Inject
    private BizDataBillSupport billSupport;
    @Inject
    private BizDataFormInitService formInitService;
    @Inject
    private BizDataPendingService pendingService;
    @Inject
    private BizDataRowSupport rowSupport;
    @Inject
    private BizDataSchemaSupport schemaSupport;
    @Inject
    private BizDataSubTableService subTableService;
    @Inject
    private BizDataWriteService writeService;
    @Inject
    private IBizDataDraftService bizDataDraftService;
    @Inject
    private IBizDesignService bizDesignService;
    @Inject
    private IBizModelService bizModelService;
    @Inject
    private BizChangeLogStore changeLogStore;
    @Inject
    private IFieldPermService fieldPermService;
    @Inject
    private IFlowDraftService flowDraftService;
    @Inject
    private IFlowEngineService flowEngineService;
    @Inject
    private ModelRequiredValidator modelRequiredValidator;
    @Inject
    private EasyEntityQuery db;

    BizDataSaveResult saveDraft(BizDataSaveDraftDTO dto) {

        var business = bizModelService.getBusinessById(dto.getBusinessId());
        AssertUtils.isTrue(business != null && Boolean.TRUE.equals(business.getEnable()),
                "业务不存在或已停用，无法发起流程");
        var workflow = bizDesignService.getWorkflowById(dto.getWorkflowId());
        AssertUtils.isTrue(workflow != null && dto.getBusinessId().equals(workflow.getBusinessId()),
                "工作流不存在或不属于该业务");
        AssertUtils.isTrue(Boolean.TRUE.equals(workflow.getPublished()), "工作流未发布，不能发起流程");
        AssertUtils.isFalse(Boolean.FALSE.equals(workflow.getEnable()), "工作流已停用，不能发起流程");
        var model = formInitService.getMainModel(dto.getBusinessId());
        AssertUtils.notNull(model, "业务[" + business.getName() + "]未配置主表数据模型");
        BizDataSchemaSupport.assertModelWritable(model, "保存草稿");
        //幂等：同一前端草稿容器（sourceDraftId）只创建一个实例，重复保存直接回放已有实例
        if (dto.getSourceDraftId() != null) {
            var existing = flowDraftService.findBySourceDraftId(dto.getSourceDraftId());
            if (existing != null) {
                AssertUtils.isTrue(FlowConst.DRAFT_STATUS_DRAFT.equals(existing.getStatus())
                                || FlowConst.DRAFT_STATUS_PENDING.equals(existing.getStatus()),
                        "该草稿已提交或已失效，请刷新后重新发起");
                return draftResult(existing);
            }
        }
        var fields = schemaSupport.getModelFields(model.getId());
        var subModels = rowSupport.getSubModels(model.getId());
        var subCodes = rowSupport.getSubCodes(subModels);
        var fieldByColumn = BizDataSchemaSupport.mainFieldColumns(fields);
        var subData = subTableService.splitSubData(subModels, dto.getData());
        //字段白名单过滤：审计列/租户列/单据号由服务端管理，未知字段拒绝
        var mainData = auditService.filterMainData(dto.getData(), subCodes, fieldByColumn);
        //单据号仅系统生成：草稿不携带前端传值（提交时取号）
        mainData.keySet().removeIf(col -> {
            var field = fieldByColumn.get(col);
            return field != null && "BILL_NO".equals(field.getType());
        });
        //字段权限只验可写性：草稿允许缺必填项，必填在提交（入库）时校验
        assertStartFieldPerm(model.getBusinessId(), dto.getWorkflowId(), model.getId(), null, mainData, subData, false);
        //未生效数据按展示形态落库：主表键 + 子表数组（与表单读回形态一致）
        var display = new LinkedHashMap<>(mainData);
        display.putAll(subData);
        var dataId = IdUtils.getId();
        var titleValue = dto.getData().get(BizDesignFieldConstants.FLOW_TITLE_FIELD_KEY);
        var flowTitle = resolveFlowTitle(null, titleValue == null ? null : String.valueOf(titleValue), business,
                dto.getWorkflowId());
        var instanceId = flowEngineService.createDraftInstance(dto.getWorkflowId(), dto.getBusinessId(),
                model.getId(), dataId, flowTitle);
        flowDraftService.create(instanceId, dto.getBusinessId(), model.getId(), dataId, display,
                dto.getSourceDraftId(), dto.getRemovedFileIds());
        //附件上下文迁到预留业务数据ID：此后新增附件直接挂 BIZ_DATA(dataId)，入库即为业务行附件
        bizDataDraftService.migrateToData(dto.getSourceDraftId(), model.getId(), dataId);
        var result = new BizDataSaveResult();
        result.setId(dataId);
        result.setInstanceId(instanceId);
        result.setTaskId(draftStartTaskId(instanceId));
        //与 flowDraftService.create 的初值一致：后续保存/提交以此为乐观锁基线
        result.setVersion(1L);
        return result;
    
    }

    void commitDraftData(Long instanceId) {

        var draft = flowDraftService.findByInstanceId(instanceId);
        if (draft == null || !FlowConst.DRAFT_STATUS_DRAFT.equals(draft.getStatus())) {
            return;//无草稿或已提交（PENDING/APPLIED/INVALID）：幂等 no-op，普通流程零行为变化
        }
        var model = schemaSupport.getModel(draft.getModelId());
        BizDataSchemaSupport.assertModelWritable(model, "提交数据");
        var business = bizModelService.getBusinessById(draft.getBusinessId());
        AssertUtils.isTrue(business != null && Boolean.TRUE.equals(business.getEnable()),
                "业务不存在或已停用，无法提交数据");
        //草稿不阻塞编辑/删除流程发起；提交建行前闭环校验该数据是否存在其他在途的编辑/删除流程（排除自身），
        //任务办理中的暂存/保存不走此校验（编辑流程自身在跑，校验会挡住正常暂存）
        var alive = db.queryable(SysFlowInstanceEntity.class)
                .where(i -> i.modelId().eq(draft.getModelId()))
                .where(i -> i.dataId().eq(draft.getDataId()))
                .where(i -> i.id().ne(instanceId))
                .where(i -> i.state().in(FlowConst.INSTANCE_ALIVE_STATES))
                .any();
        AssertUtils.isFalse(alive, "该数据存在在途的编辑或删除流程，请先处理后再提交");
        var instance = db.queryable(SysFlowInstanceEntity.class).whereById(instanceId).firstOrNull();
        AssertUtils.notNull(instance, "流程实例不存在");
        var fields = schemaSupport.getModelFields(model.getId());
        var subModels = rowSupport.getSubModels(model.getId());
        var subCodes = rowSupport.getSubCodes(subModels);
        var fieldByColumn = BizDataSchemaSupport.mainFieldColumns(fields);
        var display = BizDataPendingService.parsePendingData(draft.getData());
        var mainData = auditService.filterMainData(display, subCodes, fieldByColumn);
        var subData = subTableService.splitSubData(subModels, display);
        var removedFileIds = BizDataService.parseRemovedFileIds(draft.getRemovedFileIds());
        //单据号仅系统生成：草稿展示形态从未携带单号，此处清掉可能的越权传值
        mainData.keySet().removeIf(col -> {
            var field = fieldByColumn.get(col);
            return field != null && "BILL_NO".equals(field.getType());
        });
        if (Boolean.TRUE.equals(business.getFlowCommitOnApprove())) {
            //延后入库：本分支不经过入库内核，模型必填必须在提交时校验，否则要等审批通过落库才拦
            modelRequiredValidator.validate(model.getId(), mainData, subData,
                    startUneditableFields(model.getBusinessId(), instance.getWorkflowId(), model.getId(),
                            draft.getDataId(), mainData, subData));
            //延后入库：只取号并置待入库（业务行在审批通过时以预留 dataId 建），审批期间表单以草稿为工作副本
            var billNoField = fields.stream()
                    .filter(f -> "BILL_NO".equals(f.getType()))
                    .findFirst().orElse(null);
            var billNo = billNoField == null ? null : billSupport.generateBillNo(business);
            flowDraftService.markSubmitted(instanceId, billNo, display, removedFileIds);
            billSupport.insertFlowRel(model, instance.getWorkflowId(), instance.getWorkflowVersion(), draft.getDataId(),
                    instance.getTitle());
            return;
        }
        //立即入库：以预留 dataId 为强制主键写业务行（单号现场取号，与新增发起口径一致）
        writeService.saveInternal(model, draft.getDataId(), instanceId, instance.getWorkflowId(), instance.getWorkflowVersion(),
                instance.getTitle(), mainData, subData, business, null, draft.getSourceDraftId(), removedFileIds);
        flowDraftService.deleteByInstanceId(instanceId);
    
    }

    /**
         * 组装发起草稿的保存结果（幂等回放复用）
         *
         * @param draft 未生效数据行
         * @return 保存结果（预留数据ID/实例ID/开始节点待办任务ID）
         */
    BizDataSaveResult draftResult(SysBizFlowDraftEntity draft) {

        var result = new BizDataSaveResult();
        result.setId(draft.getDataId());
        result.setInstanceId(draft.getInstanceId());
        result.setBillNo(draft.getBillNo());
        result.setTaskId(draftStartTaskId(draft.getInstanceId()));
        result.setVersion(draft.getVersion());
        return result;
    
    }

    /**
         * 查询草稿实例发起人持有的开始节点待办任务（草稿态实例仅此一条待办）
         *
         * @param instanceId 流程实例ID
         * @return 待办任务ID；无待办时返回null
         */
    Long draftStartTaskId(Long instanceId) {

        var task = db.queryable(SysFlowTaskEntity.class)
                .where(t -> t.instanceId().eq(instanceId))
                .where(t -> t.state().eq(FlowConst.TASK_PENDING))
                .orderBy(t -> t.id().asc())
                .firstOrNull();
        return task == null ? null : task.getId();
    
    }

    /**
         * 审批通过建行：以草稿行预留 dataId 为主键插入动态业务主表与子表，审计列归属发起人与草稿时刻，
         * 并补一条「创建」变更记录；完成后草稿行置 APPLIED。主键已存在视为已建行（幂等）。
         *
         * @param draft 未生效数据行（status=PENDING）
         */
    void applyDraftData(SysBizFlowDraftEntity draft) {

        var model = schemaSupport.getModel(draft.getModelId());
        BizDataSchemaSupport.assertModelWritable(model, "提交数据");
        var dataId = draft.getDataId();
        var client = DbUtils.getEasyQueryClientNotNull();
        if (rowSupport.readRawRow(model, dataId, client) != null) {
            //幂等：业务行已按预留ID建好（重复回调/审批重试），不重复插入
            flowDraftService.markApplied(draft.getInstanceId());
            return;
        }
        var instance = db.queryable(SysFlowInstanceEntity.class).whereById(draft.getInstanceId()).firstOrNull();
        AssertUtils.notNull(instance, "流程实例不存在");
        var business = bizModelService.getBusinessById(model.getBusinessId());
        var fields = schemaSupport.getModelFields(model.getId());
        var subModels = rowSupport.getSubModels(model.getId());
        var subCodes = rowSupport.getSubCodes(subModels);
        var fieldByColumn = BizDataSchemaSupport.mainFieldColumns(fields);
        var builtins = BizDataSchemaSupport.builtinColumnsOf(model.getModelType(), fields);
        var display = BizDataPendingService.parsePendingData(draft.getData());
        var mainData = auditService.filterMainData(display, subCodes, fieldByColumn);
        var subData = subTableService.splitSubData(subModels, display);
        //单据号取提交时已取的号（业务行单号仅系统生成，忽略表单传值）
        var billNoField = fields.stream()
                .filter(f -> "BILL_NO".equals(f.getType()))
                .findFirst().orElse(null);
        if (billNoField != null) {
            var billNo = StringUtils.isNotEmpty(draft.getBillNo()) ? draft.getBillNo()
                    : (business == null ? null : billSupport.generateBillNo(business));
            if (billNo != null) {
                mainData.put(billNoField.getFieldKey(), billNo);
            }
        }
        //变更记录口径：主表逐列新增、子表整体新增（旧值为空）
        var businessData = new LinkedHashMap<>(mainData);
        //新行审计归属发起人与草稿时刻：审批人不是数据创建人
        var rowCreateTime = draft.getCreateTime() == null ? LocalDateTime.now() : draft.getCreateTime();
        var createBy = instance.getInitiatorId();
        var createIp = draft.getCreateIp();
        //年表必须先于任何写库动作建好（事务中段 DDL 会被部分方言隐式提交）
        changeLogStore.ensureCreate(rowCreateTime);
        mainData.put(Entity.Fields.id, dataId);
        if (builtins.contains(columnName(Entity.Fields.createTime))) {
            mainData.put(columnName(Entity.Fields.createTime), rowCreateTime);
        }
        if (builtins.contains(columnName(Entity.Fields.createBy))) {
            mainData.put(columnName(Entity.Fields.createBy), createBy);
        }
        if (builtins.contains(columnName(Entity.Fields.createIp))) {
            mainData.put(columnName(Entity.Fields.createIp), createIp);
        }
        if (builtins.contains(Entity.Fields.deleted)) {
            mainData.put(Entity.Fields.deleted, false);
        }
        if (builtins.contains(IBizDataService.VERSION_COLUMN)) {
            mainData.put(IBizDataService.VERSION_COLUMN, 0L);
        }
        boolean cross = business != null && Boolean.TRUE.equals(business.getCrossCompany());
        var compId = draft.getCompId() == null ? AuthSupport.getCompId() : draft.getCompId();
        if (cross && builtins.contains(COMPANY_COLUMN) && compId != null) {
            mainData.put(COMPANY_COLUMN, compId);
        }
        var database = DynamicDatabase.from(DbUtils.getDbType(client));
        BizDataSubTableService.normalizeMainData(mainData, fieldByColumn, database);
        //写路径强制重算：草稿审批通过建行时按服务端规则重算物化计算字段
        billSupport.applyCalcOnWrite(model.getId(), dataId, BizQueryConstants.STAGE_APPLY, mainData, fieldByColumn, database);
        ContentSanitizer.sanitizeRow(fields, mainData);
        //模型必填兜底：审批通过落库是最后一道防线（延后入库通道提交时已按发起人视角校验过）
        modelRequiredValidator.validate(model.getId(), mainData, subData,
                startUneditableFields(model.getBusinessId(), instance.getWorkflowId(), model.getId(), dataId,
                        mainData, subData));
        var insertData = new LinkedHashMap<>(mainData);
        FieldEncryptor.encryptRow(fields, insertData);
        if (client.mapInsertable(insertData).asTable(schemaSupport.getTableName(model)).executeRows() == 0) {
            throw new InsertException();
        }
        //子表按 saveSubRows 口径插入：新行审计显式归属发起人（不是当前审批人）
        for (var entry : subData.entrySet()) {
            var sub = subModels.stream().filter(s -> s.getCode().equals(entry.getKey())).findFirst().orElse(null);
            if (sub == null) {
                continue;
            }
            BizDataSchemaSupport.assertModelWritable(sub, "保存明细");
            subTableService.saveSubRows(sub, model, dataId, entry.getValue(), rowCreateTime, createBy, createIp);
        }
        //「创建」变更记录：归属发起人（经 IGNORE_AUDIT 保留草稿审计，而非写入时刻的当前登录人）
        var diff = BizDataRowSupport.collectPendingDiff(new LinkedHashMap<>(), businessData, subData, BizDataSchemaSupport.subModelByCode(subModels),
                schemaSupport.subFieldColumnsByCode(subModels), fieldByColumn);
        if (diff != null) {
            var changeLog = BizDataRowSupport.newDataChangeLog(model.getId(), dataId, diff.getFields(), diff.getSubs());
            //无版本列模型固定 0（年表 version 列 NOT NULL），仅作审计留痕
            changeLog.setVersion(0L);
            changeLog.setInstanceId(draft.getInstanceId());
            changeLog.setCreateBy(createBy);
            changeLog.setCreateTime(rowCreateTime);
            changeLog.setCreateIp(createIp);
            changeLogStore.insertBatch(List.of(changeLog), rowCreateTime);
        }
        //附件清理：提交前从表单移除的附件在业务行落库后登记删除（回读复核仍被引用则跳过）
        pendingService.scheduleFileCleanup(BizDataService.parseRemovedFileIds(draft.getRemovedFileIds()), model.getId(), dataId);
        flowDraftService.markApplied(draft.getInstanceId());
    
    }

    /**
         * 开始节点字段权限强校验（首次发起、退回重提交、流程编辑提交共用）。
         * <p>首次发起无库行基准：只读字段出现即越权；流程编辑提交以当前业务行为基准，未变化的只读值放行。
         * 隐藏字段出现、明细行增删改越权、隐藏/只读列越权与必填缺失与人工节点同口径，
         * 全部由 {@link IFieldPermService#validate} 聚合后整单拒绝。</p>
         *
         * @param businessId 业务ID（限定流程归属）
         * @param workflowId 工作流ID
         * @param modelId    数据模型ID
         * @param dataId     业务数据ID（首次发起为null）
         * @param data       主表提交数据（单据号/审计列/流程标题已剔除）
         * @param subData    子表提交数据（仅含提交体中出现的子表key）
         */
    void assertStartFieldPerm(Long businessId, Long workflowId, Long modelId, Long dataId,
                                      Map<String, Object> data, Map<String, List<Map<String, Object>>> subData) {

        assertStartFieldPerm(businessId, workflowId, modelId, dataId, data, subData, true);
    
    }

    /**
         * 开始节点字段权限强校验（可控制必填口径）：发起草稿「保存」只验可写性（草稿允许缺项），
         * 提交入库与发起/编辑提交必填照常校验
         *
         * @param businessId       业务ID（限定流程归属）
         * @param workflowId       工作流ID
         * @param modelId          数据模型ID
         * @param dataId           业务数据ID（首次发起为null）
         * @param data             主表提交数据（单据号/审计列/流程标题已剔除）
         * @param subData          子表提交数据（仅含提交体中出现的子表key）
         * @param validateRequired 是否校验必填
         */
    void assertStartFieldPerm(Long businessId, Long workflowId, Long modelId, Long dataId,
                                      Map<String, Object> data, Map<String, List<Map<String, Object>>> subData,
                                      boolean validateRequired) {

        var startPerm = formInitService.resolveStartFieldPerm(businessId, workflowId);
        if (startPerm == null) {
            return;
        }
        //与人工节点同口径：主表数据 + 子表整表键合并后交给字段权限服务校验
        var payload = new LinkedHashMap<>(data);
        payload.putAll(subData);
        fieldPermService.validate(startPerm, modelId, dataId, null, payload, validateRequired);
    
    }

    /**
         * 解析开始节点字段权限下当前用户不可填写的字段（模型必填校验的跳过集合）
         * <p>用户看不到/改不了的字段强行拦必填会造成流程死锁，物理 NOT NULL 仍是最后防线。</p>
         *
         * @param businessId 业务ID（限定流程归属）
         * @param workflowId 工作流ID
         * @param modelId    数据模型ID
         * @param dataId     业务数据ID（首次发起为null）
         * @param data       主表提交数据
         * @param subData    子表提交数据
         * @return 不可填写字段键集合；开始节点未配置字段权限时为空集合
         */
    Set<String> startUneditableFields(Long businessId, Long workflowId, Long modelId, Long dataId,
                                              Map<String, Object> data,
                                              Map<String, List<Map<String, Object>>> subData) {

        var startPerm = formInitService.resolveStartFieldPerm(businessId, workflowId);
        if (startPerm == null) {
            return Set.of();
        }
        var payload = new LinkedHashMap<>(data);
        payload.putAll(subData);
        return fieldPermService.resolveUneditableFields(startPerm, modelId, dataId, null, payload);
    
    }

    /**
         * 解析发起流程标题：显式传参 > 表单流程标题字段 > 默认规则组装
         *
         * @param explicitTitle 发起参数显式标题，可为空
         * @param formTitle     表单流程标题字段值，可为空
         * @param business      业务（业务名与模块名来源，发起场景非空）
         * @param workflowId    工作流ID（标题规则来源）
         * @return 流程标题
         */
    String resolveFlowTitle(String explicitTitle, String formTitle, SysBusinessDTO business, Long workflowId) {

        if (StringUtils.isNotEmpty(explicitTitle)) {
            return explicitTitle;
        }
        if (StringUtils.isNotEmpty(formTitle)) {
            return formTitle;
        }
        return buildDefaultFlowTitle(business, workflowId);
    
    }

    /**
         * 组装流程标题：工作流配置了流程标题规则（且拼出非空结果）时按规则拼接；否则回退默认规则：业务名-提交人姓名-提交日期(yyyy-MM-dd)，无业务名时为提交人姓名-提交日期
         *
         * @param business   业务（业务名与模块名来源，发起场景非空）
         * @param workflowId 工作流ID（标题规则来源）
         * @return 默认流程标题
         */
    String buildDefaultFlowTitle(SysBusinessDTO business, Long workflowId) {

        var userInfo = AuthSupport.getUserInfo();
        var submitterName = userInfo == null ? null : userInfo.getName();
        var workflow = workflowId == null ? null : bizDesignService.getWorkflowById(workflowId);
        if (workflow != null && workflow.getFlowTitleRule() != null && !workflow.getFlowTitleRule().isEmpty()) {
            String moduleName = null;
            if (business != null && business.getModuleId() != null) {
                var module = bizModelService.getModelById(business.getModuleId());
                moduleName = module == null ? null : module.getName();
            }
            var title = BizDataService.joinFlowTitleRule(workflow.getFlowTitleRule(), moduleName,
                    business == null ? null : business.getName(), submitterName);
            if (StringUtils.isNotEmpty(title)) {
                return title;
            }
        }
        var parts = new ArrayList<String>();
        if (business != null && StringUtils.isNotEmpty(business.getName())) {
            parts.add(business.getName());
        }
        if (StringUtils.isNotEmpty(submitterName)) {
            parts.add(submitterName);
        }
        parts.add(LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd")));
        return String.join("-", parts);
    
    }
}

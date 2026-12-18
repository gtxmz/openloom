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
 * {@code BizDataService} 拆分协作类：Write 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizDataWriteService {

    @Inject
    private BizDataAuditService auditService;
    @Inject
    private BizDataBillSupport billSupport;
    @Inject
    private BizDataDraftSubmitService draftSubmitService;
    @Inject
    private BizDataPendingService pendingService;
    @Inject
    private BizDataQueryService queryService;
    @Inject
    private BizDataRowSupport rowSupport;
    @Inject
    private BizDataSchemaSupport schemaSupport;
    @Inject
    private BizDataSubTableService subTableService;
    @Inject
    private IBizDataDraftService bizDataDraftService;
    @Inject
    private IBizDesignService bizDesignService;
    @Inject
    private IBizModelService bizModelService;
    @Inject
    private BizChangeLogStore changeLogStore;
    @Inject
    private IFlowEngineService flowEngineService;
    @Inject
    private IFlowQueryService flowQueryService;
    @Inject
    private BizModelMetaService modelMetaService;
    @Inject
    private ModelRequiredValidator modelRequiredValidator;
    @Inject
    private BizScriptExecutor scriptExecutor;
    @Inject
    private EasyEntityQuery db;

    Long updateDataRow(Long modelId, Long dataId, Map<String, Object> data, Long expectedVersion, Long instanceId,
                              List<Long> removedFileIds) {

        return updateDataRow(modelId, dataId, data, expectedVersion, instanceId, null, removedFileIds, BizQueryConstants.STAGE_SUBMIT);
    
    }

    /**
         * 业务行写入通道（带编辑流程批次日志）：直写渠道传入 null 走原单条日志口径；
         * 编辑流程 apply 传入暂存期逐批采集的日志（变更人/时间已按各批实际编辑人填好），
         * 本次不再按最终值重算 diff，逐批插入后变更人归属各批编辑人
         *
         * @param modelId         数据模型ID
         * @param dataId          业务数据ID
         * @param data            数据内容（key=列名，可含子表模型code键以整体对齐明细）
         * @param expectedVersion 基线版本（有版本列模型必传，无版本列时忽略）
         * @param instanceId      产生变更的流程实例ID（直改等无实例来源为 null）
         * @param pendingLogs     暂存期逐批采集的变更日志（编辑流程 apply 专用）；null=按本次提交构建单条日志
         * @param removedFileIds  本次从表单移除的附件ID（写入成功后校验归属并清理）；可为空
         * @param calcStage       字段计算留痕阶段（SUBMIT/TASK_SAVE/APPLY）
         * @return 写入后的版本号；无版本列的模型返回 null，未写库时原样返回 {@code expectedVersion}
         */
    Long updateDataRow(Long modelId, Long dataId, Map<String, Object> data, Long expectedVersion, Long instanceId,
                               List<SysBizDataChangeLogEntity> pendingLogs, List<Long> removedFileIds,
                               String calcStage) {

        AssertUtils.notNull(dataId, "数据ID不能为空");
        if (data == null || data.isEmpty()) {
            return expectedVersion;
        }
        var meta = modelMetaService.getMeta(modelId);
        AssertUtils.notNull(meta, "数据模型ID[" + modelId + "]不存在");
        var model = meta.getModel();
        BizDataSchemaSupport.assertModelWritable(model, "修改数据");
        var subModels = meta.getSubModels();
        var subCodes = rowSupport.getSubCodes(subModels);
        var subData = subTableService.splitSubData(subModels, data);
        var fields = meta.getFields();
        var fieldByColumn = fields.stream()
                .filter(f -> !BizDataSchemaSupport.builtinColumnKeys(model.getModelType()).contains(f.getFieldKey()))
                .collect(Collectors.toMap(SysBizDataModelFieldEntity::getFieldKey, f -> f, (a, _) -> a));
        var updateData = auditService.filterMainData(data, subCodes, fieldByColumn);
        if (updateData.isEmpty() && subData.isEmpty()) {
            //提交体过滤后无可落库内容（只含内置列/租户列/流程标题虚拟字段）：数据行没有实际变化，
            //此时递增版本会让其他人的基线无故失效，白白触发一次并发冲突
            return expectedVersion;
        }
        var client = DbUtils.getEasyQueryClientNotNull();
        var database = DynamicDatabase.from(DbUtils.getDbType(client));
        //值转换先于 diff/版本判定：审计与不相交合并看到的都是与物理列匹配的规范值
        BizDataSubTableService.normalizeMainData(updateData, fieldByColumn, database);
        //写路径强制重算：物化计算字段恒以服务端结果覆盖提交值；差异确认在此抛出，早于任何写库动作
        billSupport.applyCalcOnWrite(model.getId(), dataId, calcStage, updateData, fieldByColumn, database);
        //旧快照只读一次，版本判定与审计 diff 共用：两处对「有无改动」的判断必须同源，
        //否则会出现审计记了变更而版本没涨（或反之），Level 2 的合并判定就失去了依据
        var oldRow = rowSupport.readRawRow(model, dataId, client);
        if (oldRow == null) {
            throw new UpdateException();
        }
        //旧快照解密为明文：变更 diff 与不相交合并判定必须明文对明文（否则加密列会记出「明文→密文」的假变更）
        FieldEncryptor.decryptRow(fields, oldRow);
        //分叉判据=旧快照里的版本值：无版本列（未勾选「版本」表类型）时跳过乐观锁按 id 直写，
        //并发同改一行为最后写入者胜；有版本列时基线必填并做不相交合并判定
        var currentVersion = IBizDataService.versionOf(oldRow);
        //分片键=数据行创建年份：变更日志按行创建年份落对应年表（路由见 BizChangeLogStore）
        var rowCreateTime = BizChangeLogStore.shardKeyOf(oldRow);
        AssertUtils.notNull(rowCreateTime, "数据行缺少创建时间列，请在业务建模中重新保存该数据模型以同步表结构");
        Long writeVersion = null;
        if (currentVersion != null) {
            AssertUtils.notNull(expectedVersion, "版本号不能为空");
            //基线过期时先判定能否不相交合并：能则把写入基准重放到当前版本，不能则报出撞车的字段
            writeVersion = auditService.resolveWriteVersion(model.getId(), dataId, rowCreateTime, expectedVersion, currentVersion,
                    BizDataRowSupport.intentKeys(updateData, subData), BizDataRowSupport.derivedKeys(fieldByColumn));
        }
        //流程内修改审计：写库前用旧快照计算 diff（无实质变更不落日志）；
        //编辑流程 apply 传入暂存期逐批采集的日志（变更人归各批编辑人），本次不再按最终值重算
        var changeLog = pendingLogs == null
                ? rowSupport.buildDataChangeLog(model, subModels, subData, fieldByColumn, updateData, oldRow, dataId)
                : null;
        var batchLogs = pendingLogs == null ? List.<SysBizDataChangeLogEntity>of() : pendingLogs;
        //年表缺失先建表：DDL 必须发生在任何写库动作之前，事务中段的 DDL 会被部分方言隐式提交，把已写入的业务数据提前提交
        if (changeLog != null || !batchLogs.isEmpty()) {
            changeLogStore.ensureCreate(rowCreateTime);
        }
        updateData.put(Entity.Fields.id, dataId);
        //审计列按字段行存在性写入（无该字段行 = 无物理列，写入会报列不存在）
        var builtins = BizDataSchemaSupport.builtinColumnsOf(model.getModelType(), fields);
        if (builtins.contains(columnName(Entity.Fields.updateTime))) {
            updateData.put(columnName(Entity.Fields.updateTime), LocalDateTime.now());
        }
        if (builtins.contains(columnName(Entity.Fields.updateBy))) {
            updateData.put(columnName(Entity.Fields.updateBy), AuthSupport.getLoginId());
        }
        if (builtins.contains(columnName(Entity.Fields.updateIp))) {
            updateData.put(columnName(Entity.Fields.updateIp), ContextUtils.getIp());
        }
        //加密列在落库前加密：diff/版本判定均已按明文完成（变更日志保持明文口径）
        FieldEncryptor.encryptRow(fields, updateData);
        //主表 CAS 先于子表明细写入：版本冲突时立即失败，不必先动一遍明细再靠事务回滚
        if (writeVersion == null) {
            //无版本列：不加版本条件按 id 直写；executeRows()==0 只可能是行被删除（读取与写入之间）
            if (client.mapUpdatable(updateData).whereColumns(Entity.Fields.id)
                    .asTable(schemaSupport.getTableName(model)).executeRows() == 0) {
                throw new UpdateException();
            }
        } else {
            //MapValue(写入值, 条件值)：version 同一列在 SET 取新版本、在 WHERE 取基准版本
            updateData.put(IBizDataService.VERSION_COLUMN, new MapValue(writeVersion + 1, writeVersion));
            if (client.mapUpdatable(updateData).whereColumns(Entity.Fields.id, IBizDataService.VERSION_COLUMN)
                    .asTable(schemaSupport.getTableName(model)).executeRows() == 0) {
                //基准版本是本次刚读出来的，CAS 仍落空说明读取与写入之间又有人提交了。
                //这里不再重放：重放要重读快照，而本方法跑在调用方的事务里，MySQL 可重复读下重读拿到的
                //还是旧快照，会退化成原地打转。直接引导用户刷新，锁保证刷新后拿到的一定是最新状态。
                log.warn("业务数据写入基准版本已失效: modelId={}, dataId={}, 基准版本={}", model.getId(), dataId, writeVersion);
                throw new ConcurrentModifyException("你的改动尚未保存，请重新加载表单后再处理");
            }
        }
        subTableService.saveAllSubRows(subModels, subData, model, dataId);
        if (!batchLogs.isEmpty()) {
            //逐批日志：同一次 apply 的各批同版本（version=写入后的数据行版本），归属本实例；
            //变更人/时间/ip 已在暂存期按各批实际编辑人填好，写库经 IGNORE_AUDIT 跳过审计列强制填充
            var logVersion = writeVersion == null ? 0L : writeVersion + 1;
            for (var batchLog : batchLogs) {
                batchLog.setVersion(logVersion);
                batchLog.setInstanceId(instanceId);
            }
            changeLogStore.insertBatch(batchLogs, rowCreateTime);
        } else {
            if (changeLog != null) {
                //无版本列模型固定 0（年表 version 列 NOT NULL）：该值不进不相交合并检索，仅作审计留痕
                changeLog.setVersion(writeVersion == null ? 0L : writeVersion + 1);
                changeLog.setInstanceId(instanceId);
            }
            changeLogStore.insert(changeLog, rowCreateTime);
        }
        //附件清理：写入已成功，登记提交后删除（回读新行复核仍被引用则跳过）
        pendingService.scheduleFileCleanup(removedFileIds, model.getId(), dataId);
        //无版本列模型未推进版本：返回 null 表示无新版号，调用方按「未写库」口径一致处理（不再携带基线）
        return writeVersion == null ? null : writeVersion + 1;
    
    }

    void deleteDataRow(Long modelId, Long dataId) {

        AssertUtils.notNull(modelId, "数据模型ID不能为空");
        AssertUtils.notNull(dataId, "数据ID不能为空");
        var meta = modelMetaService.getMeta(modelId);
        AssertUtils.notNull(meta, "数据模型ID[" + modelId + "]不存在");
        var model = meta.getModel();
        BizDataSchemaSupport.assertModelWritable(model, "删除数据");
        var client = DbUtils.getEasyQueryClientNotNull();
        if (rowSupport.readRawRow(model, dataId, client) == null) {
            return;
        }
        var now = LocalDateTime.now();
        var loginId = AuthSupport.getLoginId();
        var ip = ContextUtils.getIp();
        //子表先删除：主行删除后无法再按 master_id 定位明细
        for (var sub : meta.getSubModels()) {
            var subBuiltins = BizDataSchemaSupport.builtinColumnsOf(sub.getModelType(), schemaSupport.getModelFields(sub.getId()));
            var subTable = schemaSupport.getTableName(sub);
            for (var subRow : rowSupport.querySubRows(sub, dataId, client)) {
                var rowId = Convert.toLong(subRow.get(Entity.Fields.id));
                if (rowId != null) {
                    rowSupport.removeSubRow(client, subTable, dataId, rowId, subBuiltins, now, loginId, ip);
                }
            }
        }
        var builtins = BizDataSchemaSupport.builtinColumnsOf(meta.getModel().getModelType(), meta.getFields());
        var tableName = schemaSupport.getTableName(model);
        if (builtins.contains(Entity.Fields.deleted)) {
            var updateData = new LinkedHashMap<String, Object>();
            updateData.put(Entity.Fields.deleted, true);
            if (builtins.contains(columnName(Entity.Fields.updateTime))) {
                updateData.put(columnName(Entity.Fields.updateTime), now);
            }
            if (builtins.contains(columnName(Entity.Fields.updateBy))) {
                updateData.put(columnName(Entity.Fields.updateBy), loginId);
            }
            if (builtins.contains(columnName(Entity.Fields.updateIp))) {
                updateData.put(columnName(Entity.Fields.updateIp), ip);
            }
            updateData.put(Entity.Fields.id, dataId);
            client.mapUpdatable(updateData).whereColumns(Entity.Fields.id).asTable(tableName).executeRows();
        } else {
            //无逻辑删除列：物理删除（外部只读模型已在 assertModelWritable 拦截）
            //标识符必须随方言加引用：Oracle/达梦把未加引号的标识符转大写，与平台建表的小写物理名失配
            var database = DynamicDatabase.from(DbUtils.getDbType(client));
            client.sqlExecute(BizDataRowSupport.deleteByIdSql(database, tableName, Entity.Fields.id), List.of(dataId));
        }
        //业务流程关联记录随业务行删除，避免列表按关联记录取到已删数据
        db.deletable(SysBizFlowRelEntity.class)
                .where(r -> r.dataId().eq(dataId))
                .executeRows();
    
    }

    /**
         * 流程编辑提交（对已有数据发起编辑流程，由 flowEdit 权限位放行）：审批通过后生效——
         * 提交只创建暂存行（业务行零写入、零变更日志、零版本推进），实例到达 APPROVED 时由
         * {@link #applyInstanceFormData} 把载荷写回业务行；拒绝/作废/强制结束/异常终止一律不生效。
         * <p>提交时以只读口径解析生效期 CAS 基准 baseVersion（与 {@link #updateDataRow} 的不相交自动
         * 合并判定同源，无写副作用）；活跃实例互斥口径与直改一致：存在办理中/已退回待重提交实例时拒绝。</p>
         *
         * @param dto 提交流（modelId/dataId/workflowId/data/version）
         * @return 保存结果（数据ID/流程关联记录ID/流程实例ID）
         * @throws NotAllowedException 数据行存在活跃流程实例（办理中/已退回待重提交）时抛出
         */
    BizDataSaveResult editSubmit(BizDataEditSubmitDTO dto) {

        var meta = modelMetaService.getMeta(dto.getModelId());
        AssertUtils.notNull(meta, "数据模型ID[" + dto.getModelId() + "]不存在");
        var model = meta.getModel();
        BizDataSchemaSupport.assertModelWritable(model, "修改数据");
        var business = bizModelService.getBusinessById(model.getBusinessId());
        AssertUtils.isTrue(business != null && Boolean.TRUE.equals(business.getEnable()),
                "业务不存在或已停用，无法修改数据");
        //活跃实例互斥（口径与直改一致）：任一办理中/已退回待重提交实例存在时，不允许对同一数据再发起编辑流程
        if (flowQueryService.hasAliveInstanceByData(dto.getModelId(), dto.getDataId())) {
            throw new NotAllowedException("该数据正在流程办理中，请通过流程任务修改");
        }
        var subModels = meta.getSubModels();
        var subCodes = rowSupport.getSubCodes(subModels);
        var fields = meta.getFields();
        var fieldByColumn = BizDataSchemaSupport.mainFieldColumns(fields);
        //与写入同口径的预演过滤：内置列/租户列/子表键/流程标题剔除，未知字段拒绝；
        //暂存创建与 apply 写回共用该口径，校验与落库同源
        var subData = subTableService.splitSubData(subModels, dto.getData());
        var mainData = auditService.filterMainData(dto.getData(), subCodes, fieldByColumn);
        //开始节点字段权限强校验（与发起场景同口径：以当前业务行为基准做 diff，必填始终校验）
        draftSubmitService.assertStartFieldPerm(model.getBusinessId(), dto.getWorkflowId(), model.getId(), dto.getDataId(),
                mainData, subData);
        //模型必填校验：编辑提交即反馈，不等审批通过才发现缺项
        modelRequiredValidator.validate(model.getId(), mainData, subData,
                draftSubmitService.startUneditableFields(model.getBusinessId(), dto.getWorkflowId(), model.getId(), dto.getDataId(),
                        mainData, subData));
        //只读基线校验：解析生效期写入基准（复用 updateDataRow 同源的不相交合并判定，无写副作用）——
        //审批期间业务行仍可被直改，apply 写回时按此基准再做一次 CAS/合并判定
        var baseVersion = pendingService.resolveWriteBaseline(model, dto.getDataId(), dto.getVersion(), mainData, subData,
                fieldByColumn);
        //预生成实例ID：暂存行、流程实例与 apply 变更留痕三处归属必须同ID，故先建暂存、再按同一ID发起
        var insId = IdUtils.getId();
        pendingService.createPending(model, dto.getDataId(), insId, baseVersion, mainData, subData, subModels, fieldByColumn,
                dto.getRemovedFileIds());
        //发起编辑流程：同事务落关联记录并启动，回填 rel.instanceId（编排对齐 save）
        var flowTitle = dto.getData().get(BizDesignFieldConstants.FLOW_TITLE_FIELD_KEY);
        var startFlow = new BizDataStartFlow();
        startFlow.setWorkflowId(dto.getWorkflowId());
        startFlow.setTitle(draftSubmitService.resolveFlowTitle(null, flowTitle == null ? null : String.valueOf(flowTitle), business,
                dto.getWorkflowId()));
        var relId = billSupport.insertFlowRel(model, startFlow, dto.getDataId());
        flowEngineService.startFlow(dto.getWorkflowId(), model.getBusinessId(), model.getId(), dto.getDataId(),
                startFlow.getTitle(), insId, dto.getNextAssignees());
        db.updatable(SysBizFlowRelEntity.class).setColumns(r -> r.instanceId().set(insId))
                .where(r -> r.id().eq(relId)).executeRows();
        var result = new BizDataSaveResult();
        result.setId(dto.getDataId());
        result.setFlowRelId(relId);
        result.setInstanceId(insId);
        return result;
    
    }

    BizDataSaveResult deleteSubmit(BizDataDeleteSubmitDTO dto) {

        var meta = modelMetaService.getMeta(dto.getModelId());
        AssertUtils.notNull(meta, "数据模型ID[" + dto.getModelId() + "]不存在");
        var model = meta.getModel();
        BizDataSchemaSupport.assertModelWritable(model, "删除数据");
        var business = bizModelService.getBusinessById(model.getBusinessId());
        AssertUtils.isTrue(business != null && Boolean.TRUE.equals(business.getEnable()),
                "业务不存在或已停用，无法删除数据");
        var workflow = bizDesignService.getWorkflowById(dto.getWorkflowId());
        AssertUtils.isTrue(workflow != null && model.getBusinessId().equals(workflow.getBusinessId()),
                "工作流不存在或不属于该业务");
        AssertUtils.isTrue(Boolean.TRUE.equals(workflow.getPublished()), "工作流未发布，不能发起流程");
        AssertUtils.isFalse(Boolean.FALSE.equals(workflow.getEnable()), "工作流已停用，不能发起流程");
        //数据行必须存在且未删除（服务端为准，不信任前端展示态）
        AssertUtils.notNull(queryService.readDataRow(model.getId(), dto.getDataId()), "数据不存在或已删除");
        //活跃实例互斥（与编辑流程发起同口径）：任一办理中/已退回待重提交实例存在时，不允许再发起删除流程；
        //发起草稿不阻塞（业务行尚未建立），草稿提交建行时再做闭环校验
        if (flowQueryService.hasAliveInstanceByData(dto.getModelId(), dto.getDataId())) {
            throw new NotAllowedException("该数据正在流程办理中，请先处理在途流程后再发起删除");
        }
        var flowTitle = draftSubmitService.resolveFlowTitle(dto.getTitle(), null, business, dto.getWorkflowId());
        //预生成实例ID：删除申请行、流程实例与附件归属必须同 ID，故先建申请、再按同一 ID 发起
        var insId = IdUtils.getId();
        createDelete(model, dto.getDataId(), insId, flowTitle, dto.getReason());
        var startFlow = new BizDataStartFlow();
        startFlow.setWorkflowId(dto.getWorkflowId());
        startFlow.setTitle(flowTitle);
        var relId = billSupport.insertFlowRel(model, startFlow, dto.getDataId());
        flowEngineService.startFlow(dto.getWorkflowId(), model.getBusinessId(), model.getId(), dto.getDataId(),
                flowTitle, insId, dto.getNextAssignees());
        db.updatable(SysBizFlowRelEntity.class).setColumns(r -> r.instanceId().set(insId))
                .where(r -> r.id().eq(relId)).executeRows();
        var result = new BizDataSaveResult();
        result.setId(dto.getDataId());
        result.setFlowRelId(relId);
        result.setInstanceId(insId);
        return result;
    
    }

    /**
         * 创建删除流程申请行（业务行零变更）：审批通过前仅以此行标识删除渠道并留档删除原因
         *
         * @param model      主表模型
         * @param dataId     业务数据ID
         * @param instanceId 预生成的流程实例ID
         * @param title      流程标题
         * @param reason     删除原因（可为空）
         */
    void createDelete(SysBizDataModelEntity model, Long dataId, Long instanceId, String title, String reason) {

        var entity = new SysBizDataDeleteEntity();
        entity.setInstanceId(instanceId);
        entity.setModelId(model.getId());
        entity.setDataId(dataId);
        entity.setStatus(FlowConst.DELETE_PENDING);
        entity.setTitle(title);
        entity.setReason(reason);
        db.insertable(entity).executeRows();
    
    }

    /**
         * 查询数据模型所属业务ID（动态权限码校验用）
         *
         * @param modelId 数据模型ID
         * @return 业务ID
         */
    Long getBusinessIdByModel(Long modelId) {

        return schemaSupport.getModel(modelId).getBusinessId();
    
    }

    BizDataSaveResult save(BizDataSaveDTO dto) {

        var meta = modelMetaService.getMeta(dto.getModelId());
        AssertUtils.notNull(meta, "数据模型ID[" + dto.getModelId() + "]不存在");
        var model = meta.getModel();
        BizDataSchemaSupport.assertModelWritable(model, "新增数据");
        var subModels = meta.getSubModels();
        var subCodes = rowSupport.getSubCodes(subModels);
        var subData = subTableService.splitSubData(subModels, dto.getData());
        var fields = meta.getFields();
        var fieldByColumn = BizDataSchemaSupport.mainFieldColumns(fields);
        var billNoField = fields.stream()
                .filter(f -> "BILL_NO".equals(f.getType()))
                .findFirst().orElse(null);
        //数据白名单过滤：内置审计列/租户列/单据号由服务端管理，未知字段拒绝；子表明细另行处理
        var data = new LinkedHashMap<String, Object>();
        String flowTitle = null;
        for (var entry : dto.getData().entrySet()) {
            var col = entry.getKey();
            if (BizDataSchemaSupport.builtinColumnKeys(model.getModelType()).contains(col) || subCodes.contains(col)) {
                continue;
            }
            if (billNoField != null && billNoField.getFieldKey().equals(col)) {
                continue;
            }
            if (BizDesignFieldConstants.FLOW_TITLE_FIELD_KEY.equals(col)) {
                //流程标题虚拟字段：捕获供发起流程使用，永不落表
                flowTitle = entry.getValue() == null ? null : String.valueOf(entry.getValue());
                continue;
            }
            if (!fieldByColumn.containsKey(col)) {
                //先给引用属性合成键定向语义，再落通用未知字段报错
                auditService.assertNotRefAttrKey(col, fieldByColumn);
                throw new ArgumentException("未知字段[" + col + "]");
            }
            data.put(col, BizDataRowSupport.arrayToJson(fieldByColumn.get(col).getType(), entry.getValue()));
        }
        var business = bizModelService.getBusinessById(model.getBusinessId());
        //仅支持新增：存量数据修改只能在工作流任务办理中完成
        AssertUtils.isTrue(business != null && Boolean.TRUE.equals(business.getEnable()),
                "业务不存在或已停用，无法新增数据");
        //平台不允许无流程直接新增：需要「直接生效」的场景配置无审批工作流（仅开始→结束）
        AssertUtils.notNull(dto.getStartFlow(), "必须选择工作流发起流程");
        AssertUtils.notNull(dto.getStartFlow().getWorkflowId(), "工作流ID不能为空");
        var workflow = bizDesignService.getWorkflowById(dto.getStartFlow().getWorkflowId());
        AssertUtils.isTrue(workflow != null && model.getBusinessId().equals(workflow.getBusinessId()),
                "工作流不存在或不属于该业务");
        AssertUtils.isTrue(Boolean.TRUE.equals(workflow.getPublished()), "工作流未发布，不能发起流程");
        AssertUtils.isFalse(Boolean.FALSE.equals(workflow.getEnable()), "工作流已停用，不能发起流程");
        var workflowId = dto.getStartFlow().getWorkflowId();
        var workflowVersion = workflow.getVersion();
        var resolvedTitle = draftSubmitService.resolveFlowTitle(dto.getStartFlow().getTitle(), flowTitle, business, workflowId);
        var nextAssignees = dto.getStartFlow().getNextAssignees();
        var id = IdUtils.getId();
        //instanceId 传空：由入库内核在同事务内落关联记录并发起流程
        var outcome = saveInternal(model, id, null, workflowId, workflowVersion, resolvedTitle, data, subData,
                business, nextAssignees, dto.getDraftId(), dto.getRemovedFileIds());
        var result = new BizDataSaveResult();
        result.setId(id);
        result.setBillNo(outcome.billNo());
        result.setFlowRelId(outcome.flowRelId());
        result.setInstanceId(outcome.instanceId());
        return result;
    
    }

    /**
         * 业务数据入库内核（新增发起、发起草稿提交即时入库共用）：必填/字段权限校验、单据号（已有则复用）、
         * 审计列、提交前/保存后脚本、主表与子表写入、流程关联记录、发起流程、草稿附件迁移与附件清理。
         * <p>写入必须挂流程：不存在无流程直插分支（平台不允许无流程新增）。</p>
         *
         * @param model           主表数据模型（调用方须已通过可写校验）
         * @param dataId          本次业务数据ID（草稿入库为预留ID，作主键）
         * @param instanceId      流程实例ID：为空表示由本方法发起新实例；非空表示实例已存在（草稿提交）只补关联记录
         * @param workflowId      工作流ID（必填）
         * @param workflowVersion 流程关联记录钉住的工作流版本（草稿提交取实例钉住的版本）
         * @param flowTitle       流程标题（同时作关联记录的当前节点名，与原新增路径一致），可为空
         * @param mainData        白名单过滤后的主表提交数据（原地补服务端列）
         * @param subData         子表明细（key=子表模型code）
         * @param business        业务（单据号规则来源），可为空
         * @param nextAssignees   下一人工节点预指定处理人，可为空
         * @param draftId         前端创建模式草稿容器ID（附件迁移来源），可为空
         * @param removedFileIds  本次移除的附件ID（入库后清理），可为空
         * @return 入库结果（实例ID/关联记录ID/单据号）
         * @throws InsertException 主表插入未生效时抛出
         */
    SaveOutcome saveInternal(SysBizDataModelEntity model, Long dataId, Long instanceId, Long workflowId,
                                     Integer workflowVersion, String flowTitle, Map<String, Object> mainData,
                                     Map<String, List<Map<String, Object>>> subData, SysBusinessDTO business,
                                     Map<String, List<Long>> nextAssignees, Long draftId,
                                     List<Long> removedFileIds) {

        AssertUtils.notNull(workflowId, "必须选择工作流发起流程");
        var fields = schemaSupport.getModelFields(model.getId());
        //开始节点字段权限强校验：草稿保存阶段只验可写性，必填在提交（入库）时校验
        draftSubmitService.assertStartFieldPerm(model.getBusinessId(), workflowId, model.getId(), null, mainData, subData);
        var tableName = schemaSupport.getTableName(model);
        boolean cross = schemaSupport.isCrossCompany(model);
        var builtins = BizDataSchemaSupport.builtinColumnsOf(model.getModelType(), fields);
        var fieldByColumn = BizDataSchemaSupport.mainFieldColumns(fields);
        var billNoField = fields.stream()
                .filter(f -> "BILL_NO".equals(f.getType()))
                .findFirst().orElse(null);
        String billNo = null;
        if (billNoField != null) {
            //单号仅系统生成：草稿提交链路带入的已取号复用，否则现场取号
            var existing = mainData.get(billNoField.getFieldKey());
            billNo = existing == null || String.valueOf(existing).isBlank()
                    ? billSupport.generateBillNo(business) : String.valueOf(existing);
            mainData.put(billNoField.getFieldKey(), billNo);
        }
        mainData.put(Entity.Fields.id, dataId);
        //内置列按字段行存在性写入（无该字段行 = 无物理列，写入会报列不存在）
        if (builtins.contains(columnName(Entity.Fields.createTime))) {
            mainData.put(columnName(Entity.Fields.createTime), LocalDateTime.now());
        }
        if (builtins.contains(columnName(Entity.Fields.createBy))) {
            mainData.put(columnName(Entity.Fields.createBy), AuthSupport.getLoginId());
        }
        if (builtins.contains(columnName(Entity.Fields.createIp))) {
            mainData.put(columnName(Entity.Fields.createIp), ContextUtils.getIp());
        }
        if (builtins.contains(Entity.Fields.deleted)) {
            mainData.put(Entity.Fields.deleted, false);
        }
        //乐观锁版本号初始值：列跟随 version 字段行建列，无该字段行的模型不写
        if (builtins.contains(IBizDataService.VERSION_COLUMN)) {
            mainData.put(IBizDataService.VERSION_COLUMN, 0L);
        }
        if (cross && builtins.contains(COMPANY_COLUMN)) {
            mainData.put(COMPANY_COLUMN, AuthSupport.getCompIdNotNull());
        }
        //提交前脚本：data 可补全，随本次 insert 落库；新增路径尚无流程实例与节点，草稿提交带入实例
        scriptExecutor.runScripts(model.getBusinessId(), BizDesignFieldConstants.EVENT_BEFORE_SUBMIT,
                model.getId(), dataId, instanceId, null, mainData);
        //提交前脚本可能回填空串：落库前按字段类型归一（空串仅文本语义列保留）
        var client = DbUtils.getEasyQueryClientNotNull();
        var database = DynamicDatabase.from(DbUtils.getDbType(client));
        BizDataSubTableService.normalizeMainData(mainData, fieldByColumn, database);
        //写路径强制重算：新增同样以服务端计算值为准（含试算差异确认），发生在落库与净化之前
        billSupport.applyCalcOnWrite(model.getId(), dataId, BizQueryConstants.STAGE_SUBMIT, mainData, fieldByColumn, database);
        //写入净化须在提交前脚本之后：脚本可向 data 注入补全内容，净化早了会漏掉这部分值
        ContentSanitizer.sanitizeRow(fields, mainData);
        //模型必填校验：脚本与计算字段已补全，此时校验的就是真实落库值
        modelRequiredValidator.validate(model.getId(), mainData, subData,
                draftSubmitService.startUneditableFields(model.getBusinessId(), workflowId, model.getId(), dataId, mainData, subData));
        //加密列加密到写入副本：data 本体保持明文（保存后脚本按明文语义读取）
        var insertData = new LinkedHashMap<>(mainData);
        FieldEncryptor.encryptRow(fields, insertData);
        if (client.mapInsertable(insertData).asTable(tableName).executeRows() == 0) {
            throw new InsertException();
        }
        //子表明细保存：提交体含子表key即以整表内容为准对齐明细（空数组=清空），不含则不动
        subTableService.saveAllSubRows(rowSupport.getSubModels(model.getId()), subData, model, dataId);
        //发起工作流：同事务落关联记录并（首次发起时）启动流程，回填实例ID至关联记录
        var flowRelId = billSupport.insertFlowRel(model, workflowId, workflowVersion, dataId, flowTitle);
        var startedId = instanceId == null
                ? flowEngineService.startFlow(workflowId, model.getBusinessId(), model.getId(), dataId,
                flowTitle, null, nextAssignees)
                : instanceId;
        db.updatable(SysBizFlowRelEntity.class).setColumns(r -> r.instanceId().set(startedId))
                .where(r -> r.id().eq(flowRelId)).executeRows();
        //保存后脚本：传只读副本，脚本对 data 的修改不回存（下游写走 db）；发起流程时实例ID已回填
        scriptExecutor.runScripts(model.getBusinessId(), BizDesignFieldConstants.EVENT_AFTER_SAVE,
                model.getId(), dataId, startedId, null, new LinkedHashMap<>(mainData));
        //创建模式存在草稿ID时，将草稿中的文件上下文迁移到真实数据行
        bizDataDraftService.migrateToData(draftId, model.getId(), dataId);
        //附件清理：移除清单中的附件已在本次新增表单中删除，上下文此时已随草稿迁移到新数据行
        pendingService.scheduleFileCleanup(removedFileIds, model.getId(), dataId);
        return new SaveOutcome(startedId, flowRelId, billNo);
    
    }
}

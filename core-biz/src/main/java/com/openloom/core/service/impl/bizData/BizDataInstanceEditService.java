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
 * {@code BizDataService} 拆分协作类：InstanceEdit 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizDataInstanceEditService {

    @Inject
    private BizDataDraftSubmitService draftSubmitService;
    @Inject
    private BizDataPendingService pendingService;
    @Inject
    private BizDataQueryService queryService;
    @Inject
    private BizDataSchemaSupport schemaSupport;
    @Inject
    private BizDataSubTableService subTableService;
    @Inject
    private BizDataWriteService writeService;
    @Inject
    private IBizCalcService bizCalcService;
    @Inject
    private IFileCleanupService fileCleanupService;
    @Inject
    private IFlowDraftService flowDraftService;
    @Inject
    private EasyEntityQuery db;

    BizInstanceFormData readInstanceFormData(Long modelId, Long dataId, Long instanceId) {

        //发起草稿渠道：业务行尚不存在，工作副本=未生效数据（展示形态，与暂存行同口径归一）
        var draft = flowDraftService.findActiveByInstanceId(instanceId);
        if (draft != null) {
            var draftData = BizDataPendingService.parsePendingData(draft.getData());
            var draftFields = schemaSupport.getModelFields(modelId);
            BizDataRowSupport.normalizeRow(draftData);
            BizDataRowSupport.deserializeArrayRows(draftFields, List.of(draftData));
            subTableService.fillObjectRefs(draftFields, List.of(draftData));
            //读时计算（C3）：草稿态按草稿值展示求值
            bizCalcService.applyReadTime(modelId, List.of(draftData));
            //草稿是新增数据的未提交副本，不属于「对已有数据的修改在途」，pendingEdit 必须为 false
            return new BizInstanceFormData(draftData, draft.getVersion(), false);
        }
        var pending = pendingService.findPending(instanceId);
        if (pending == null) {
            var row = queryService.readDataRow(modelId, dataId);
            //读时计算（C3）：审批页展示值同样按当前值求值（不落库、不参与流程条件）
            if (row != null) {
                bizCalcService.applyReadTime(modelId, List.of(row));
            }
            return new BizInstanceFormData(row, IBizDataService.versionOf(row), false);
        }
        var data = BizDataPendingService.parsePendingData(pending.getData());
        //与 readDataRow 输出同形态：Clob/数组文本归一、对象引用合成键按当前引用数据实时回填
        var fields = schemaSupport.getModelFields(pending.getModelId());
        BizDataRowSupport.normalizeRow(data);
        BizDataRowSupport.deserializeArrayRows(fields, List.of(data));
        subTableService.fillObjectRefs(fields, List.of(data));
        bizCalcService.applyReadTime(pending.getModelId(), List.of(data));
        return new BizInstanceFormData(data, pending.getVersion(), true);
    
    }

    boolean hasPendingEdit(Long instanceId) {

        //只有编辑流程暂存行算「修改在途」；发起草稿业务行尚不存在，是新增数据的未提交副本
        return pendingService.findPending(instanceId) != null;
    
    }

    Long writeInstanceFormData(Long modelId, Long dataId, Long instanceId, Map<String, Object> data, Long version,
                                      List<Long> removedFileIds) {

        var emptyData = data == null || data.isEmpty();
        if (emptyData && ListUtils.isEmpty(removedFileIds)) {
            return version;
        }
        //流程表单写入与业务行写入同口径：外部只读模型一律拒绝（含发起草稿与编辑暂存）
        BizDataSchemaSupport.assertModelWritable(schemaSupport.getModel(modelId), "保存表单数据");
        //删除流程渠道：审批期间不允许修改业务数据（表单页只读）；恶意/历史提交一律丢弃，原版本返回
        if (pendingService.findPendingDelete(instanceId) != null) {
            log.warn("删除流程[{}]审批期间不允许修改业务数据，本次提交已忽略", instanceId);
            return version;
        }
        //发起草稿渠道：业务行零写入，修改只合并进未生效数据（审批通过后按预留 dataId 建行）
        var draft = flowDraftService.findActiveByInstanceId(instanceId);
        if (draft != null) {
            return flowDraftService.merge(instanceId, data == null ? new LinkedHashMap<>() : data, removedFileIds, version);
        }
        var pending = pendingService.findPending(instanceId);
        if (pending == null) {
            //非编辑渠道（建档/新增发起等）或暂存已终结：业务行直写，原语义不变；
            //没有字段落库时不单独执行附件清理（本次提交没有可保存的内容）
            if (emptyData) {
                return version;
            }
            return writeService.updateDataRow(modelId, dataId, data, version, instanceId, null, removedFileIds,
                    BizQueryConstants.STAGE_TASK_SAVE);
        }
        //编辑渠道：业务行零写入，修改只合并进暂存（审批通过后由 applyInstanceFormData 统一落库）
        AssertUtils.notNull(version, "版本号不能为空");
        AssertUtils.isTrue(Objects.equals(pending.getVersion(), version),
                "你的改动尚未保存，请重新加载表单后再处理");
        return pendingService.mergePending(pending, data == null ? new LinkedHashMap<>() : data, version, removedFileIds);
    
    }

    void applyInstanceFormData(Long instanceId) {

        //发起草稿渠道：仅「已提交待入库」状态建业务行；草稿（未提交）/已入库/已失效一律 no-op
        var draft = flowDraftService.findActiveByInstanceId(instanceId);
        if (draft != null) {
            BizDataSchemaSupport.assertModelWritable(schemaSupport.getModel(draft.getModelId()), "提交数据");
            if (FlowConst.DRAFT_STATUS_PENDING.equals(draft.getStatus())) {
                draftSubmitService.applyDraftData(draft);
            }
            return;
        }
        var pending = pendingService.findPending(instanceId);
        if (pending == null) {
            return;//无暂存行=非编辑渠道或已处理，幂等 no-op（普通流程零行为变化）
        }
        //编辑暂存落库同口径：模型若已切为外部只读，审批通过时不得写回业务行
        BizDataSchemaSupport.assertModelWritable(schemaSupport.getModel(pending.getModelId()), "提交数据");
        var display = BizDataPendingService.parsePendingData(pending.getData());
        var payload = BizDataPendingService.extractPendingPayload(display, BizDataPendingService.parseIntents(pending.getIntents()));
        var removedFileIds = BizDataService.parseRemovedFileIds(pending.getRemovedFileIds());
        if (!payload.isEmpty()) {
            //复用业务行写入通道：版本CAS（基准=发起时解析的写入基准，期间被直改且不相交自动重放、相交报冲突）、
            //子表按现有 upsert 链路对齐（新行自生成ID）；变更留痕改为逐批生成：
            //每个批次的变更人/时间归该批实际编辑人（暂存期采集），无批次记录（在途旧暂存行）时走原单条口径
            var edits = BizDataPendingService.parsePendingEdits(pending.getEdits());
            var pendingLogs = edits.isEmpty() ? null
                    : BizDataPendingService.buildPendingLogs(pending.getModelId(), pending.getDataId(), pending.getInstanceId(), edits);
            writeService.updateDataRow(pending.getModelId(), pending.getDataId(), payload, pending.getBaseVersion(), instanceId,
                    pendingLogs, removedFileIds, BizQueryConstants.STAGE_APPLY);
        } else if (!removedFileIds.isEmpty()) {
            //仅移除了附件、没有其他字段改动：业务行零写入，附件仍要在审批通过后清理
            pendingService.scheduleFileCleanup(removedFileIds, pending.getModelId(), pending.getDataId());
        }
        db.updatable(SysBizDataPendingEntity.class)
                .setColumns(p -> p.status().set(FlowConst.EDIT_APPLIED))
                .whereById(pending.getId()).executeRows();
    
    }

    void invalidateInstanceFormData(Long instanceId) {

        //发起草稿渠道：未提交（DRAFT）或已提交待入库（PENDING）的未生效数据置 INVALID 留档
        if (flowDraftService.findActiveByInstanceId(instanceId) != null) {
            flowDraftService.invalidate(instanceId);
            return;
        }
        db.updatable(SysBizDataPendingEntity.class)
                .setColumns(p -> p.status().set(FlowConst.EDIT_INVALID))
                .where(p -> p.instanceId().eq(instanceId))
                .where(p -> p.status().eq(FlowConst.EDIT_PENDING))
                .executeRows();
        //删除流程非通过终态：删除申请置 INVALID 留档，删除不再生效（业务行原样保留）
        db.updatable(SysBizDataDeleteEntity.class)
                .setColumns(d -> d.status().set(FlowConst.DELETE_INVALID))
                .where(d -> d.instanceId().eq(instanceId))
                .where(d -> d.status().eq(FlowConst.DELETE_PENDING))
                .executeRows();
    
    }

    IBizDataService.CancelChannel resolveCancelChannel(Long instanceId) {

        AssertUtils.notNull(instanceId, "流程实例ID不能为空");
        return BizDataInstanceEditService.resolveCancelChannel(flowDraftService.findActiveByInstanceId(instanceId) != null,
                pendingService.findPendingDelete(instanceId) != null, pendingService.findPending(instanceId) != null);
    
    }

    /**
         * 删除渠道判定的纯逻辑：草稿行优先（新增未入库），其次删除流程申请（业务行保留），
         * 再次编辑暂存行（业务行保留旧值），皆无则视为新增数据已入库。
         * 调用方必须先判定渠道再清理未生效数据，否则草稿行/删除行/暂存行删掉后无法区分。
         *
         * @param hasActiveDraft  存在活跃发起草稿行（DRAFT/PENDING）
         * @param hasPendingDelete 存在删除流程申请行（PENDING）
         * @param hasPendingEdit  存在编辑流程暂存行
         * @return 删除渠道
         */
    static IBizDataService.CancelChannel resolveCancelChannel(boolean hasActiveDraft, boolean hasPendingDelete, boolean hasPendingEdit) {

        if (hasActiveDraft) {
            return IBizDataService.CancelChannel.DRAFT;
        }
        if (hasPendingDelete) {
            return IBizDataService.CancelChannel.DELETE;
        }
        return hasPendingEdit ? IBizDataService.CancelChannel.EDIT : IBizDataService.CancelChannel.CREATED;
    
    }

    void discardInstanceFormData(Long instanceId) {

        AssertUtils.notNull(instanceId, "流程实例ID不能为空");
        flowDraftService.deleteByInstanceId(instanceId);
        //暂存行/删除申请行走框架逻辑删除：instanceId 每次发起都新生成、实例结束后不复用，
        //残留行不会阻塞后续插入；查询默认过滤已删行，不影响「存在性即渠道标识」的判定
        db.deletable(SysBizDataPendingEntity.class)
                .where(p -> p.instanceId().eq(instanceId))
                .executeRows();
        db.deletable(SysBizDataDeleteEntity.class)
                .where(d -> d.instanceId().eq(instanceId))
                .executeRows();
    
    }

    boolean isDeleteFlow(Long instanceId) {

        if (instanceId == null) {
            return false;
        }
        //任意状态：审批通过执行删除后申请行已 APPLIED，事件订阅仍需识别为删除渠道
        return db.queryable(SysBizDataDeleteEntity.class)
                .where(d -> d.instanceId().eq(instanceId))
                .any();
    
    }

    boolean applyDeleteFlow(Long instanceId) {

        AssertUtils.notNull(instanceId, "流程实例ID不能为空");
        var pending = pendingService.findPendingDelete(instanceId);
        if (pending == null) {
            return false;//非删除流程（或已处理）：幂等 no-op，按普通流程继续
        }
        //兜底校验：除当前实例外，该数据不得存在其他在途实例（RUNNING/REJECTED，草稿不阻塞）；
        //存在则抛异常回滚审批（数据保留、当前实例仍在途），避免产生悬空流程
        var alive = db.queryable(SysFlowInstanceEntity.class)
                .where(i -> i.modelId().eq(pending.getModelId()))
                .where(i -> i.dataId().eq(pending.getDataId()))
                .where(i -> i.id().ne(instanceId))
                .where(i -> i.state().in(FlowConst.INSTANCE_ALIVE_STATES))
                .any();
        AssertUtils.isFalse(alive, "该数据仍有在途流程，无法删除，请先处理在途流程");
        //附件清理：事务内完成归属登记校验；提交后回读业务行（已删除=null）全量清理
        var fileIds = pendingService.dataAttachmentIds(pending.getDataId());
        if (ListUtils.isNotEmpty(fileIds)) {
            fileCleanupService.scheduleCleanup(fileIds,
                    new FileContext(FileContextType.BIZ_DATA, pending.getDataId(), pending.getModelId()), null,
                    () -> queryService.readDataRow(pending.getModelId(), pending.getDataId()));
        }
        writeService.deleteDataRow(pending.getModelId(), pending.getDataId());
        db.updatable(SysBizDataDeleteEntity.class)
                .setColumns(d -> d.status().set(FlowConst.DELETE_APPLIED))
                .whereById(pending.getId()).executeRows();
        return true;
    
    }
}

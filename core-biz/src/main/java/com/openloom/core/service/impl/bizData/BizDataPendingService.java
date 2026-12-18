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
 * {@code BizDataService} 拆分协作类：Pending 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizDataPendingService {

    @Inject
    private BizDataAuditService auditService;
    @Inject
    private BizDataQueryService queryService;
    @Inject
    private BizDataRowSupport rowSupport;
    @Inject
    private BizDataSchemaSupport schemaSupport;
    @Inject
    private BizDataSubTableService subTableService;
    @Inject
    private IBizCalcService bizCalcService;
    @Inject
    private IFileCleanupService fileCleanupService;
    @Inject
    private EasyEntityQuery db;

    /**
         * 调度附件清理：归属校验在事务内完成，删除在事务提交后执行；
         * 回读写入后的数据行（含明细）用于删除前复核，仍被引用则跳过。
         *
         * @param removedFileIds 本次移除的附件ID（可为空）
         * @param modelId        业务模型ID
         * @param dataId         业务数据ID
         */
    void scheduleFileCleanup(List<Long> removedFileIds, Long modelId, Long dataId) {

        if (ListUtils.isEmpty(removedFileIds) || modelId == null || dataId == null) {
            return;
        }
        fileCleanupService.scheduleCleanup(removedFileIds,
                new FileContext(FileContextType.BIZ_DATA, dataId, modelId), null,
                () -> queryService.readDataRow(modelId, dataId));
    
    }

    /**
         * 查实例的编辑流程暂存行（PENDING）：每实例至多一行（唯一索引），命中即编辑渠道；
         * 无暂存行（建档流程等）走原业务行直写/直读语义
         *
         * @param instanceId 流程实例ID
         * @return 暂存行；无（非编辑渠道或已终结）时返回null
         */
    SysBizDataPendingEntity findPending(Long instanceId) {

        return db.queryable(SysBizDataPendingEntity.class)
                .where(p -> p.instanceId().eq(instanceId))
                .where(p -> p.status().eq(FlowConst.EDIT_PENDING))
                .firstOrNull();
    
    }

    /**
         * 查实例的删除流程申请行（PENDING）：每实例至多一行（唯一索引），命中即删除渠道
         *
         * @param instanceId 流程实例ID
         * @return 删除申请行；非删除流程（或已终结）时返回null
         */
    SysBizDataDeleteEntity findPendingDelete(Long instanceId) {

        return db.queryable(SysBizDataDeleteEntity.class)
                .where(d -> d.instanceId().eq(instanceId))
                .where(d -> d.status().eq(FlowConst.DELETE_PENDING))
                .firstOrNull();
    
    }

    /**
         * 查询业务数据ID下登记的附件ID（BIZ_DATA 上下文）：删除流程审批通过后随业务行一并清理
         *
         * @param dataId 业务数据ID
         * @return 附件ID列表（无登记时为空列表）
         */
    List<Long> dataAttachmentIds(Long dataId) {

        if (dataId == null) {
            return List.of();
        }
        return db.queryable(SysFileContextEntity.class)
                .where(fc -> fc.contextType().eq(FileContextType.BIZ_DATA.name()))
                .where(fc -> fc.contextId().eq(dataId))
                .select(fc -> fc.fileId())
                .toList();
    
    }

    /**
         * 创建编辑流程暂存行（业务行零写入）：data=业务行完整形态 merge 本次载荷（与流程表单读回形态一致），
         * intents=本次意图键（主表列名+子表code，apply 时按此子集提取载荷写回业务行），
         * edits=本批编辑记录（谁/何时/旧值→新值，apply 时逐批生成变更日志）
         *
         * @param model          主表模型
         * @param dataId         业务数据ID
         * @param instanceId     预生成的流程实例ID
         * @param baseVersion    生效期CAS基准（发起时业务行的写入基准版本；无版本列模型为null）
         * @param mainData       白名单过滤后的主表提交载荷
         * @param subData        提交的子表明细（key=子表模型code）
         * @param subModels      子表模型列表
         * @param fieldByColumn  主表字段白名单（本批 diff 用）
         * @param removedFileIds 本次从表单移除的附件ID（审批通过后清理）
         */
    void createPending(SysBizDataModelEntity model, Long dataId, Long instanceId, Long baseVersion,
                               Map<String, Object> mainData, Map<String, List<Map<String, Object>>> subData,
                               List<SysBizDataModelEntity> subModels, Map<String, SysBizDataModelFieldEntity> fieldByColumn,
                               List<Long> removedFileIds) {

        var display = queryService.readDataRow(model.getId(), dataId);
        AssertUtils.notNull(display, "数据不存在");
        //发起批次（A）采集须在合并覆盖之前：旧值=业务行快照的现行值，无实质变更（归一化同值）不采批次
        var edits = new ArrayList<BizDataPendingEdit>();
        var diff = BizDataRowSupport.collectPendingDiff(display, mainData, subData, BizDataSchemaSupport.subModelByCode(subModels),
                schemaSupport.subFieldColumnsByCode(subModels), fieldByColumn);
        if (diff != null) {
            edits.add(BizDataPendingService.newPendingEdit(diff));
        }
        display.putAll(mainData);
        //子表整表替换：提交行按提交形态入暂存（新行无ID、无内置列，apply 时由 upsert 链路补全）
        display.putAll(subData);
        var pending = new SysBizDataPendingEntity();
        pending.setInstanceId(instanceId);
        pending.setModelId(model.getId());
        pending.setDataId(dataId);
        pending.setStatus(FlowConst.EDIT_PENDING);
        pending.setBaseVersion(baseVersion);
        pending.setVersion(1L);
        pending.setData(JsonUtils.serialize(display));
        pending.setIntents(JsonUtils.serialize(new ArrayList<>(BizDataRowSupport.intentKeys(mainData, subData))));
        pending.setEdits(JsonUtils.serialize(edits));
        pending.setCompId(AuthSupport.getCompId());
        var removed = BizDataService.distinctFileIds(removedFileIds);
        if (!removed.isEmpty()) {
            pending.setRemovedFileIds(JsonUtils.serialize(removed));
        }
        if (db.insertable(pending).executeRows() == 0) {
            throw new InsertException();
        }
    
    }

    /**
         * 编辑渠道合并：本次提交载荷并入暂存展示形态——主表键归一化无变化跳过（不算意图、不推版本），
         * 子表code整体替换（提交即视为意图，空数组同样是「清空明细」的有效意图，不做无变化跳过：
         * 新行无ID、数值形态跨端不一致，行级判「未变」不可靠，保守按已变处理）；
         * 有实质变化时暂存版本 CAS 推进（version 同一列在 SET 取新值、在 WHERE 取基线）
         *
         * @param pending        暂存行（当前 status=PENDING）
         * @param data           本次任务提交的表单数据
         * @param version        提交携带的暂存基线版本
         * @param removedFileIds 本次从表单移除的附件ID（并入暂存，审批通过后清理）
         * @return 合并后的暂存版本；全部无变化时原样返回基线
         * @throws ConcurrentModifyException 暂存版本已失效（同一实例并发提交）
         */
    Long mergePending(SysBizDataPendingEntity pending, Map<String, Object> data, Long version,
                              List<Long> removedFileIds) {

        var model = schemaSupport.getModel(pending.getModelId());
        var subModels = rowSupport.getSubModels(model.getId());
        var subCodes = rowSupport.getSubCodes(subModels);
        var fieldByColumn = BizDataSchemaSupport.mainFieldColumns(schemaSupport.getModelFields(model.getId()));
        var subData = subTableService.splitSubData(subModels, data);
        //与写入同口径的提交体过滤：内置列/租户列/流程标题剔除，未知字段拒绝
        var updateData = auditService.filterMainData(data, subCodes, fieldByColumn);
        //附件移除累积为并集：多批编辑各自移除的附件都要在审批通过后清理
        var removed = BizDataService.parseRemovedFileIds(pending.getRemovedFileIds());
        var removedChanged = BizDataService.addAllDistinct(removed, removedFileIds);
        if (updateData.isEmpty() && subData.isEmpty() && !removedChanged) {
            return version;
        }
        var display = BizDataPendingService.parsePendingData(pending.getData());
        var intents = BizDataPendingService.parseIntents(pending.getIntents());
        var types = new LinkedHashMap<String, String>();
        fieldByColumn.forEach((column, field) -> types.put(column, field.getType()));
        //物化计算字段以服务端结果为准：入参=暂存展示形态叠加本批载荷（公式可能依赖本批未提交字段）；
        //试算差异确认在此抛出，暂存零写入
        var calcBase = new LinkedHashMap<>(display);
        calcBase.putAll(updateData);
        updateData.putAll(bizCalcService.applyOnWrite(pending.getModelId(), pending.getDataId(),
                BizQueryConstants.STAGE_TASK_SAVE, calcBase,
                BizDataBillSupport.calcToken(CALC_TRIAL_HEADER), BizDataBillSupport.calcToken(CALC_CONFIRM_HEADER)));
        //批次（B）采样须在合并覆盖之前：diff 的旧值=合并前展示形态（上一批的承接值）
        var before = new LinkedHashMap<>(display);
        var changed = BizDataPendingService.mergePendingRows(display, intents, updateData, subData, types);
        if (!changed && !removedChanged) {
            return version;
        }
        //有实质变化才采集本批编辑记录：无变化（归一化同值）的提交不产批次
        var edits = BizDataPendingService.parsePendingEdits(pending.getEdits());
        var diff = BizDataRowSupport.collectPendingDiff(before, updateData, subData, BizDataSchemaSupport.subModelByCode(subModels),
                schemaSupport.subFieldColumnsByCode(subModels), fieldByColumn);
        if (diff != null) {
            edits.add(BizDataPendingService.newPendingEdit(diff));
        }
        var nextVersion = version + 1;
        var rows = db.updatable(SysBizDataPendingEntity.class)
                .setColumns(p -> {
                    p.data().set(JsonUtils.serialize(display));
                    p.intents().set(JsonUtils.serialize(new ArrayList<>(intents)));
                    p.edits().set(JsonUtils.serialize(edits));
                    p.removedFileIds().set(JsonUtils.serialize(removed));
                    p.version().set(nextVersion);
                })
                .where(p -> p.id().eq(pending.getId()))
                .where(p -> p.version().eq(version))
                .executeRows();
        if (rows == 0) {
            log.warn("编辑流程暂存写入基准版本已失效: instanceId={}, 基准版本={}", pending.getInstanceId(), version);
            throw new ConcurrentModifyException("你的改动尚未保存，请重新加载表单后再处理");
        }
        return nextVersion;
    
    }

    /**
         * 合并暂存展示形态（不连库的纯语义）：主表键归一化后与展示形态同值则跳过（不算意图），
         * 有差异才覆盖并登记意图；子表code整体替换、无条件登记意图。就地修改入参，不改动不推版本。
         *
         * @param display    暂存展示形态（可变，就地合并）
         * @param intents    累计意图键（可变，就地追加，去重）
         * @param updateData 本次提交的主表载荷（已过白名单）
         * @param subData    本次提交的子表明细（key=子表模型code）
         * @param types      主表列类型表（值归一化用）
         * @return true=存在实质变化（调用方据此推进暂存版本）
         */
    static boolean mergePendingRows(Map<String, Object> display, List<String> intents,
                                    Map<String, Object> updateData, Map<String, List<Map<String, Object>>> subData,
                                    Map<String, String> types) {

        var changed = false;
        for (var entry : updateData.entrySet()) {
            var type = types.get(entry.getKey());
            var nextKey = FieldPermEvaluator.normalizeForCompare(type, entry.getValue());
            var oldKey = FieldPermEvaluator.normalizeForCompare(type, display.get(entry.getKey()));
            if (Objects.equals(nextKey, oldKey)) {
                continue;
            }
            display.put(entry.getKey(), entry.getValue());
            if (!intents.contains(entry.getKey())) {
                intents.add(entry.getKey());
            }
            changed = true;
        }
        for (var entry : subData.entrySet()) {
            display.put(entry.getKey(), entry.getValue());
            if (!intents.contains(entry.getKey())) {
                intents.add(entry.getKey());
            }
            changed = true;
        }
        return changed;
    
    }

    /**
         * 提取 apply 写回载荷（不连库的纯语义）：仅意图键在展示形态中的子集。
         * <p>暂存的展示形态含发起时的业务行快照，全量写回会覆盖审批期间他人对未提交字段的直改；
         * 意图键才是本实例真正动过的字段。意图键在展示形态中缺失时跳过（防御）。</p>
         *
         * @param display 暂存展示形态
         * @param intents 累计意图键
         * @return 写回载荷（按意图键顺序）；无命中时为空Map
         */
    static Map<String, Object> extractPendingPayload(Map<String, Object> display, List<String> intents) {

        var payload = new LinkedHashMap<String, Object>();
        for (var key : intents) {
            if (display.containsKey(key)) {
                payload.put(key, display.get(key));
            }
        }
        return payload;
    
    }

    /**
         * 只读解析生效期写入基准版本（编辑流程提交用）：读业务行当前版本后走 {@link #resolveWriteVersion}
         * （基线一致直接用；基线落后且与他人改动不相交自动重放到当前版本；相交报冲突），全程无写副作用。
         * <p>提交体过滤后无可落库内容时不校验基线（与 updateDataRow 的空提交体分支同口径，只提交流程标题不受影响）。</p>
         *
         * @param model           主表模型
         * @param dataId          业务数据ID
         * @param expectedVersion 提交携带的基线版本
         * @param mainData        白名单过滤后的主表提交载荷
         * @param subData         提交的子表明细（key=子表模型code）
         * @param fieldByColumn   主表字段白名单
         * @return 生效期CAS基准版本；无版本列模型返回null（apply 时跳过乐观锁）
         * @throws UpdateException 数据行不存在或已删除
         */
    Long resolveWriteBaseline(SysBizDataModelEntity model, Long dataId, Long expectedVersion,
                                      Map<String, Object> mainData, Map<String, List<Map<String, Object>>> subData,
                                      Map<String, SysBizDataModelFieldEntity> fieldByColumn) {

        var oldRow = rowSupport.readRawRow(model, dataId, DbUtils.getEasyQueryClientNotNull());
        if (oldRow == null) {
            throw new UpdateException();
        }
        var currentVersion = IBizDataService.versionOf(oldRow);
        if (currentVersion == null || (mainData.isEmpty() && subData.isEmpty())) {
            return currentVersion;
        }
        AssertUtils.notNull(expectedVersion, "版本号不能为空");
        var rowCreateTime = BizChangeLogStore.shardKeyOf(oldRow);
        AssertUtils.notNull(rowCreateTime, "数据行缺少创建时间列，请在业务建模中重新保存该数据模型以同步表结构");
        return auditService.resolveWriteVersion(model.getId(), dataId, rowCreateTime, expectedVersion, currentVersion,
                BizDataRowSupport.intentKeys(mainData, subData), BizDataRowSupport.derivedKeys(fieldByColumn));
    
    }

    /**
         * 解析暂存行的展示形态 JSON
         *
         * @param json 暂存data列JSON文本
         * @return 数据Map（保持插入顺序）；内容为空时返回空Map
         */
    static Map<String, Object> parsePendingData(String json) {

        if (StringUtils.isEmpty(json)) {
            return new LinkedHashMap<>();
        }
        Map<String, Object> parsed = JsonUtils.deserialize(json, Map.class);
        return parsed == null ? new LinkedHashMap<>() : new LinkedHashMap<>(parsed);
    
    }

    /**
         * 解析暂存行的意图键 JSON
         *
         * @param json 暂存intents列JSON文本
         * @return 意图键列表（主表列名+子表code）；内容为空时返回空列表
         */
    static List<String> parseIntents(String json) {

        if (StringUtils.isEmpty(json)) {
            return new ArrayList<>();
        }
        //显式声明 List<?>（不能用 var：deserialize 的 T 无目标类型会推断为 Object）
        List<?> parsed = JsonUtils.deserialize(json, List.class);
        if (parsed == null) {
            return new ArrayList<>();
        }
        var keys = new ArrayList<String>();
        for (var item : parsed) {
            if (item != null) {
                keys.add(String.valueOf(item));
            }
        }
        return keys;
    
    }

    /**
         * 解析暂存行的编辑批次 JSON
         *
         * @param json 暂存edits列JSON文本
         * @return 编辑批次列表；内容为空或损坏时返回空列表（按无批次处理，走原单条日志口径）
         */
    static List<BizDataPendingEdit> parsePendingEdits(String json) {

        if (StringUtils.isEmpty(json)) {
            return new ArrayList<>();
        }
        try {
            var type = new TypeReference<List<BizDataPendingEdit>>() {
            }.getType();
            List<BizDataPendingEdit> parsed = JsonUtils.deserialize(json, type);
            return parsed == null ? new ArrayList<>() : parsed;
        } catch (Exception e) {
            log.warn("编辑流程暂存批次解析失败，按无批次处理: {}", e.getMessage());
            return new ArrayList<>();
        }
    
    }

    /**
         * 采集本批编辑记录：编辑人/时刻/IP=当前登录上下文（批次时刻=实际编辑时间，非审批通过时间）
         *
         * @param diff 本批差量
         * @return 编辑批次记录
         */
    static BizDataPendingEdit newPendingEdit(BizDataChangeDiff diff) {

        var edit = new BizDataPendingEdit();
        edit.setEditorId(AuthSupport.getLoginId());
        edit.setTime(LocalDateTime.now());
        edit.setIp(ContextUtils.getIp());
        edit.setDiff(diff);
        return edit;
    
    }

    /**
         * 把暂存期采集的编辑批次逐批重建为变更日志（apply 生效时调用）：每批一条日志，
         * 变更人/变更时间/变更IP=该批实际编辑人与其编辑时刻；id/version/instanceId 由写入通道统一补齐（id 由插入拦截器生成），
         * 审计列由 IGNORE_AUDIT 跳过强制填充（BizChangeLogStore.insertBatch）
         *
         * @param modelId    数据模型ID
         * @param dataId     业务数据ID
         * @param instanceId 流程实例ID
         * @param edits      编辑批次列表
         * @return 变更日志列表（按批次先后）
         */
    static List<SysBizDataChangeLogEntity> buildPendingLogs(Long modelId, Long dataId, Long instanceId,
                                                            List<BizDataPendingEdit> edits) {

        var logs = new ArrayList<SysBizDataChangeLogEntity>(edits.size());
        for (var edit : edits) {
            if (edit == null || edit.getDiff() == null) {
                continue;
            }
            var log = new SysBizDataChangeLogEntity();
            log.setModelId(modelId);
            log.setDataId(dataId);
            log.setInstanceId(instanceId);
            log.setDiff(JsonUtils.serialize(edit.getDiff()));
            log.setCreateBy(edit.getEditorId());
            log.setCreateTime(edit.getTime());
            log.setCreateIp(edit.getIp());
            logs.add(log);
        }
        return logs;
    
    }
}

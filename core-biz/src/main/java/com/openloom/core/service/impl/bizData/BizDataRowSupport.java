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
import static com.openloom.core.service.impl.bizData.BizDataBillSupport.*;
import static com.openloom.core.service.impl.bizData.BizDataTypes.*;

/**
 * {@code BizDataService} 拆分协作类：RowSupport 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizDataRowSupport {

    /** 物理删除明细行时单条 IN 语句的主键个数上限 */
    private static final int DELETE_BATCH_SIZE = 500;

    @Inject
    private BizDataSchemaSupport schemaSupport;
    @Inject
    private BizModelMetaService modelMetaService;

    static void normalizeRow(Map<String, Object> row) {

        row.replaceAll((_, v) -> v instanceof Clob ? BizDataSchemaSupport.clobToString((Clob) v) : v);
    
    }

    /**
         * 数组类型列反序列化：库内 JSON 数组文本按模型字段类型原地替换为元素列表（前端直接拿到数组），
         * 非数组形态文本原样保留；内部 diff/合并读路径（readRawRow/querySubRows）不调用本方法
         *
         * @param fields 模型字段列表（按类型筛出数组列）
         * @param rows   数据行列表，原地替换
         */
    static void deserializeArrayRows(List<SysBizDataModelFieldEntity> fields, List<Map<String, Object>> rows) {

        var arrayColumns = fields.stream()
                .filter(f -> BizDesignFieldConstants.isArrayType(f.getType()))
                .map(SysBizDataModelFieldEntity::getFieldKey)
                .toList();
        if (arrayColumns.isEmpty() || ListUtils.isEmpty(rows)) {
            return;
        }
        for (var row : rows) {
            for (var column : arrayColumns) {
                if (row.get(column) instanceof String text) {
                    var parsed = BizValueKeys.parseJsonArray(text);
                    if (parsed != null) {
                        row.put(column, parsed);
                    }
                }
            }
        }
    
    }

    /**
         * 变更日志与提交意图求交集，得出真正的冲突字段（纯函数，不碰数据库）。
         *
         * <p>这是并发丢更新的最后一道闸门：判成不相交就会用当前版本重放本次写入，
         * 漏判一个字段等于把别人刚改的值静默覆盖掉，因此宁可保守。</p>
         *
         * @param logs        基线版本之后的变更日志（按版本升序）
         * @param nameById    用户ID→姓名
         * @param intentKeys  本次提交的意图字段
         * @param derivedKeys 派生字段列名（不计入冲突）
         * @return 冲突字段列表；不相交时为空
         */
    static List<ConflictField> intersect(List<SysBizDataChangeLogEntity> logs, Map<Long, String> nameById,
                                         Set<String> intentKeys, Set<String> derivedKeys) {

        //同一字段可能被改多次，按版本升序覆盖后留下的就是最近一次（消息里要报的是谁最后动过它）
        var lastTouch = new LinkedHashMap<String, ConflictField>();
        for (var item : logs) {
            var diff = BizDataRowSupport.parseDiff(item.getDiff());
            if (diff == null) {
                //日志读不出内容就无法证明不相交，保守地把本次提交意图全算成冲突
                log.warn("业务数据变更日志解析失败，按冲突处理: logId={}", item.getId());
                for (var key : intentKeys) {
                    BizDataRowSupport.touch(lastTouch, key, key, item, nameById);
                }
                continue;
            }
            if (diff.getFields() != null) {
                for (var f : diff.getFields()) {
                    BizDataRowSupport.touch(lastTouch, f.getFieldKey(), f.getFieldName(), item, nameById);
                }
            }
            if (diff.getSubs() != null) {
                for (var s : diff.getSubs()) {
                    BizDataRowSupport.touch(lastTouch, s.getSubModelCode(), s.getSubModelName(), item, nameById);
                }
            }
        }
        return lastTouch.values().stream()
                .filter(c -> intentKeys.contains(c.fieldKey()) && !derivedKeys.contains(c.fieldKey()))
                .toList();
    
    }

    /**
         * 记录字段最近一次被谁改动
         *
         * @param lastTouch 字段key→冲突信息（原地写入）
         * @param key       字段key（主表列名或子表模型code）
         * @param name      字段展示名
         * @param item      变更日志条目
         * @param nameById  用户ID→姓名
         */
    static void touch(Map<String, ConflictField> lastTouch, String key, String name,
                              SysBizDataChangeLogEntity item, Map<Long, String> nameById) {

        if (StringUtils.isEmpty(key)) {
            return;
        }
        //脚本节点无登录态时 create_by 为空，与变更记录列表口径一致显示"系统"
        var operator = item.getCreateBy() == null ? "系统" : nameById.getOrDefault(item.getCreateBy(), "他人");
        lastTouch.put(key, new ConflictField(key, StringUtils.isEmpty(name) ? key : name, operator, item.getCreateTime()));
    
    }

    /**
         * 冲突提示文案（纯函数，供单测钉住格式）
         *
         * @param conflicts 冲突字段列表
         * @return 形如「字段[金额、折扣]已被 张三 于 2026-09-05 10:32 修改，请刷新后重新提交」
         */
    static String conflictMessage(List<ConflictField> conflicts) {

        var names = conflicts.stream().map(ConflictField::name).distinct().collect(Collectors.joining("、"));
        //多个字段可能由不同人在不同时间改动，取最近一次作为消息里的变更人与时间
        var latest = conflicts.getFirst();
        for (var c : conflicts) {
            if (c.time() != null && (latest.time() == null || c.time().isAfter(latest.time()))) {
                latest = c;
            }
        }
        var time = latest.time() == null ? "" : " 于 " + latest.time().format(CONFLICT_TIME_FORMAT);
        return "字段[" + names + "]已被 " + latest.operator() + time + " 修改，请刷新后重新提交";
    
    }

    /**
         * 解析变更日志的 diff JSON
         *
         * @param diff diff JSON
         * @return 变更明细；空或解析失败返回 null
         */
    static BizDataChangeDiff parseDiff(String diff) {

        if (StringUtils.isEmpty(diff)) {
            return null;
        }
        try {
            return JsonUtils.deserialize(diff, BizDataChangeDiff.class);
        } catch (Exception e) {
            return null;
        }
    
    }

    /**
         * 本次提交的意图字段集合：主表列名 + 子表模型code。
         * <p>dirty-only 载荷下 key 集合就是用户的修改意图，这正是 Level 2 能成立的前提。
         * 必须在 updateData 被塞入 id/update_time/version 之前取，否则内置列会混进意图集合。</p>
         *
         * @param updateData 白名单过滤后的主表提交数据
         * @param subData    提交的子表明细（key=子表模型code）
         * @return 意图字段集合
         */
    static Set<String> intentKeys(Map<String, Object> updateData, Map<String, List<Map<String, Object>>> subData) {

        var keys = new LinkedHashSet<>(updateData.keySet());
        keys.addAll(subData.keySet());
        return keys;
    
    }

    /**
         * 派生字段列名集合（值由前端联动脚本算出，冲突检测时排除）
         *
         * @param fieldByColumn 主表字段白名单
         * @return 派生字段列名
         */
    static Set<String> derivedKeys(Map<String, SysBizDataModelFieldEntity> fieldByColumn) {

        return fieldByColumn.values().stream()
                .filter(f -> Boolean.TRUE.equals(f.getDerived()) || BizDataRowSupport.isCalcField(f))
                .map(SysBizDataModelFieldEntity::getFieldKey)
                .collect(Collectors.toSet());
    
    }

    /**
         * 是否为启用的字段计算（值由服务端写入路径算出，不参与用户意图与冲突判定）
         *
         * @param field 字段行
         * @return true=计算字段
         */
    static boolean isCalcField(SysBizDataModelFieldEntity field) {

        return Boolean.TRUE.equals(field.getCalcEnabled()) && StringUtils.isNotEmpty(field.getCalcType());
    
    }

    /**
         * 读取主表旧快照：直接按雪花ID定位（脚本节点/流程提交链路无租户上下文，不走 scopedQueryable），Clob 已归一化
         *
         * @param model  主表数据模型
         * @param dataId 业务数据ID
         * @param client 查询客户端
         * @return 数据行；不存在时返回 null
         */
    Map<String, Object> readRawRow(SysBizDataModelEntity model, Long dataId, EasyQueryClient client) {

        var row = client.mapQueryable().asTable(schemaSupport.getTableName(model))
                .where(w -> w.getWherePredicate(0).eq(Entity.Fields.id, dataId))
                .limit(0, 1).firstOrNull();
        if (row != null) {
            BizDataRowSupport.normalizeRow(row);
        }
        return row;
    
    }

    SysBizDataChangeLogEntity buildDataChangeLog(SysBizDataModelEntity model,
                                                         List<SysBizDataModelEntity> subModels,
                                                         Map<String, List<Map<String, Object>>> subData,
                                                         Map<String, SysBizDataModelFieldEntity> fieldByColumn,
                                                         Map<String, Object> updateData,
                                                         Map<String, Object> oldRow,
                                                         Long dataId) {

        var client = DbUtils.getEasyQueryClientNotNull();
        var fieldDiffs = BizDataRowSupport.diffFields(fieldByColumn, updateData, oldRow);
        if (!subData.isEmpty()) {
            var subModelByCode = BizDataSchemaSupport.subModelByCode(subModels);
            var subDiffs = BizDataRowSupport.diffSubs(subData, subModelByCode, schemaSupport.subFieldColumnsByCode(subModels),
                    code -> querySubRows(subModelByCode.get(code), dataId, client));
            if (fieldDiffs.isEmpty() && subDiffs.isEmpty()) {
                return null;
            }
            return BizDataRowSupport.newDataChangeLog(model.getId(), dataId, fieldDiffs, subDiffs);
        }
        if (fieldDiffs.isEmpty()) {
            return null;
        }
        return BizDataRowSupport.newDataChangeLog(model.getId(), dataId, fieldDiffs, List.of());
    
    }

    /**
         * 构造变更日志实体（diff 已序列化）
         *
         * @param modelId    数据模型ID
         * @param dataId     业务数据ID
         * @param fieldDiffs 主表字段级变更列表
         * @param subDiffs   子表整体变更列表
         * @return 变更日志实体（version/instanceId 由写入通道统一补齐）
         */
    static SysBizDataChangeLogEntity newDataChangeLog(Long modelId, Long dataId,
                                                              List<BizDataChangeDiff.FieldDiff> fieldDiffs,
                                                              List<BizDataChangeDiff.SubDiff> subDiffs) {

        var log = new SysBizDataChangeLogEntity();
        log.setId(IdUtils.getId());
        log.setModelId(modelId);
        log.setDataId(dataId);
        var diff = new BizDataChangeDiff();
        diff.setFields(fieldDiffs);
        diff.setSubs(subDiffs);
        log.setDiff(JsonUtils.serialize(diff));
        return log;
    
    }

    /**
         * 主表字段级 diff：逐提交列按类型归一化对比，同值跳过；字段名与展示值口径与变更记录一致
         *
         * @param fieldByColumn 主表字段白名单（fieldKey→字段元数据）
         * @param updateData    白名单过滤后的主表提交数据
         * @param oldRow        旧快照（业务行或批次合并前的展示形态）
         * @return 字段级变更列表（按提交顺序）；无实质变更时为空列表
         */
    static List<BizDataChangeDiff.FieldDiff> diffFields(Map<String, SysBizDataModelFieldEntity> fieldByColumn,
                                                        Map<String, Object> updateData,
                                                        Map<String, Object> oldRow) {

        var fieldDiffs = new ArrayList<BizDataChangeDiff.FieldDiff>();
        for (var entry : updateData.entrySet()) {
            var field = fieldByColumn.get(entry.getKey());
            var type = field == null ? null : field.getType();
            var oldValue = oldRow.get(entry.getKey());
            if (Objects.equals(BizValueKeys.normalizedKey(type, oldValue), BizValueKeys.normalizedKey(type, entry.getValue()))) {
                continue;
            }
            var item = new BizDataChangeDiff.FieldDiff();
            item.setFieldKey(entry.getKey());
            item.setFieldName(field == null ? entry.getKey() : field.getName());
            item.setOldValue(BizValueKeys.displayValue(type, oldValue));
            item.setNewValue(BizValueKeys.displayValue(type, entry.getValue()));
            fieldDiffs.add(item);
        }
        return fieldDiffs;
    
    }

    /**
         * 子表明细整体 diff（不做行级拆分）：逐子表按字段白名单归一化对比，无变化的子表不出现在结果里
         *
         * @param subData         提交的子表明细（key=子表模型code）
         * @param subModelByCode  子表模型映射（code→模型）
         * @param subFieldsByCode 子表字段白名单映射（code→字段白名单）
         * @param oldRowsOf       取子表现行明细行的函数（参数=子表模型code）
         * @return 子表整体变更列表；全部无变化时为空列表
         */
    static List<BizDataChangeDiff.SubDiff> diffSubs(Map<String, List<Map<String, Object>>> subData,
                                                    Map<String, SysBizDataModelEntity> subModelByCode,
                                                    Map<String, Map<String, SysBizDataModelFieldEntity>> subFieldsByCode,
                                                    Function<String, List<Map<String, Object>>> oldRowsOf) {

        var subDiffs = new ArrayList<BizDataChangeDiff.SubDiff>();
        for (var entry : subData.entrySet()) {
            var sub = subModelByCode.get(entry.getKey());
            var subFields = subFieldsByCode.get(entry.getKey());
            var oldRows = oldRowsOf.apply(entry.getKey());
            if (BizDataSchemaSupport.subRowsKey(subFields, oldRows).equals(BizDataSchemaSupport.subRowsKey(subFields, entry.getValue()))) {
                continue;
            }
            var item = new BizDataChangeDiff.SubDiff();
            item.setSubModelCode(sub.getCode());
            item.setSubModelName(sub.getName());
            item.setOldValue(BizDataSchemaSupport.trimmedSubRows(subFields, oldRows));
            item.setNewValue(BizDataSchemaSupport.trimmedSubRows(subFields, entry.getValue()));
            subDiffs.add(item);
        }
        return subDiffs;
    
    }

    /**
         * 采集单批编辑记录（不连库的纯语义）：主表逐列 diff + 子表整体 diff，均无实质变更时返回 null；
         * 旧值取自批次合并前的展示形态（发起批=业务行快照，办理批=上一批的承接值）
         *
         * @param before          合并前的展示形态
         * @param updateData      本批白名单过滤后的主表提交载荷
         * @param subData         本批提交的子表明细（key=子表模型code）
         * @param subModelByCode  子表模型映射（code→模型）
         * @param subFieldsByCode 子表字段白名单映射（code→字段白名单）
         * @param fieldByColumn   主表字段白名单
         * @return 本批差量；无实质变更时返回 null（不产生批次）
         */
    static BizDataChangeDiff collectPendingDiff(Map<String, Object> before, Map<String, Object> updateData,
                                                Map<String, List<Map<String, Object>>> subData,
                                                Map<String, SysBizDataModelEntity> subModelByCode,
                                                Map<String, Map<String, SysBizDataModelFieldEntity>> subFieldsByCode,
                                                Map<String, SysBizDataModelFieldEntity> fieldByColumn) {

        var fields = BizDataRowSupport.diffFields(fieldByColumn, updateData, before);
        var subs = BizDataRowSupport.diffSubs(subData, subModelByCode, subFieldsByCode, code -> BizDataAuditService.snapshotRows(before.get(code)));
        if (fields.isEmpty() && subs.isEmpty()) {
            return null;
        }
        var diff = new BizDataChangeDiff();
        diff.setFields(fields);
        diff.setSubs(subs);
        return diff;
    
    }

    /**
         * 查询子表在指定主数据下的现行明细行（有 sort_no 列时按其升序、同序按 id 升序，Clob 归一化；
         * master_id 全局定位，不加租户过滤）
         *
         * @param sub        子表模型
         * @param mainDataId 主表数据ID
         * @param client     查询客户端（与主表快照同一数据源）
         * @return 明细行列表
         */
    List<Map<String, Object>> querySubRows(SysBizDataModelEntity sub, Long mainDataId, EasyQueryClient client) {

        var subFields = schemaSupport.getModelFields(sub.getId());
        var builtins = BizDataSchemaSupport.builtinColumnsOf(sub.getModelType(), subFields);
        var queryable = client.mapQueryable().asTable(schemaSupport.getTableName(sub)).where(w -> {
            WherePredicate<?> p = w.getWherePredicate(0);
            p.eq(SUB_MASTER_COLUMN, mainDataId);
            if (builtins.contains(Entity.Fields.deleted)) {
                p.eq(Entity.Fields.deleted, false);
            }
        });
        if (builtins.contains(SUB_SORT_COLUMN)) {
            queryable = queryable.orderBy(o -> o.getOrderBy(0).column(SUB_SORT_COLUMN), true);
        }
        var rows = queryable.orderBy(o -> o.getOrderBy(0).column(Entity.Fields.id), true).toList();
        rows.forEach(BizDataRowSupport::normalizeRow);
        FieldEncryptor.decryptRows(subFields, rows);
        return rows;
    
    }

    List<SysBizDataModelEntity> getSubModels(Long mainModelId) {

        var meta = modelMetaService.getMeta(mainModelId);
        return meta == null ? List.of() : meta.getSubModels();
    
    }

    /**
         * 子表模型code集合（提交数据中的子表key跳过主表白名单校验）
         *
         * @param subModels 子表模型列表
         * @return 子表模型code集合
         */
    Set<String> getSubCodes(List<SysBizDataModelEntity> subModels) {

        return subModels.stream().map(SysBizDataModelEntity::getCode).collect(Collectors.toSet());
    
    }

    /**
         * 更新一条命中的明细行：只写变化的列，整行没动就不发 UPDATE（免刷新 update_time，也少占一次行锁）
         *
         * @param client        查询客户端
         * @param database      目标数据源方言（时间类物理列形态随方言不同）
         * @param tableName     子表物理表名
         * @param old           库里的现行行
         * @param input         提交的行
         * @param fieldByColumn 子表字段白名单（fieldKey→字段类型）
         * @param encryptTypes  子表加密列字典（fieldKey→方式，落库前按方式加密）
         * @param builtins      子表模型实际拥有的内置列集合（字段行∩平台内置列，含 comp_id）
         * @param order         本行在提交数组中的下标
         * @param now           本次写入时间
         * @param loginId       操作人
         * @param ip            操作人IP
         */
    void updateSubRow(EasyQueryClient client, DynamicDatabase database, String tableName, Map<String, Object> old,
                              Map<String, Object> input, Map<String, String> fieldByColumn,
                              Map<String, EncryptType> encryptTypes, Set<String> builtins,
                              int order,
                              LocalDateTime now, Long loginId, String ip) {

        var updateData = buildSubRowUpdate(database, old, input, fieldByColumn, encryptTypes, builtins, order,
                now, loginId, ip);
        if (updateData != null) {
            client.mapUpdatable(updateData).whereColumns(Entity.Fields.id).asTable(tableName).executeRows();
        }
    }

    /**
         * 构建一行明细的更新数据（含 id 定位列）：整行无变化返回 null。
         * 批量保存时按行构建、集合一次下发，同一 SET 列集合的行由 easy-query 聚合为 JDBC batch
         *
         * @param database      目标数据源方言（时间类物理列形态随方言不同）
         * @param old           库里的现行行
         * @param input         提交的行
         * @param fieldByColumn 子表字段白名单（fieldKey→字段类型）
         * @param encryptTypes  子表加密列字典（fieldKey→方式，落库前按方式加密）
         * @param builtins      子表模型实际拥有的内置列集合（字段行∩平台内置列，含 comp_id）
         * @param order         本行在提交数组中的下标
         * @param now           本次写入时间
         * @param loginId       操作人
         * @param ip            操作人IP
         * @return 更新数据（含 id 定位列）；无变化返回 null
         */
    Map<String, Object> buildSubRowUpdate(DynamicDatabase database, Map<String, Object> old,
                              Map<String, Object> input, Map<String, String> fieldByColumn,
                              Map<String, EncryptType> encryptTypes, Set<String> builtins,
                              int order,
                              LocalDateTime now, Long loginId, String ip) {

        var updateData = BizDataSubTableService.subRowChanges(old, input, fieldByColumn);
        //diff 按展示形态比较后，落库值统一转成与物理列匹配的类型（文本存储的时间列输出规范串）
        updateData.replaceAll((col, value) -> {
            var type = fieldByColumn.get(col);
            return type == null ? value : BizFieldValueConverter.toColumnValue(
                    BizFieldValueConverter.bindingOf(type, database), value, col);
        });
        boolean orderChanged;
        if (builtins.contains(SUB_SORT_COLUMN)) {
            var oldOrder = Convert.toLong(old.get(SUB_SORT_COLUMN));
            orderChanged = oldOrder == null || oldOrder != order;
        } else {
            //无 sort_no 字段行 = 无物理列，不参与顺序维护
            orderChanged = false;
        }
        if (updateData.isEmpty() && !orderChanged) {
            return null;
        }
        if (orderChanged) {
            updateData.put(SUB_SORT_COLUMN, order);
        }
        //审计列按字段行存在性写入（无该字段行 = 无物理列，写入会报列不存在）
        if (builtins.contains(columnName(Entity.Fields.updateTime))) {
            updateData.put(columnName(Entity.Fields.updateTime), now);
        }
        if (builtins.contains(columnName(Entity.Fields.updateBy))) {
            updateData.put(columnName(Entity.Fields.updateBy), loginId);
        }
        if (builtins.contains(columnName(Entity.Fields.updateIp))) {
            updateData.put(columnName(Entity.Fields.updateIp), ip);
        }
        updateData.put(Entity.Fields.id, old.get(Entity.Fields.id));
        //加密列在落库前按方式加密：subRowChanges 的 diff 已按明文完成（old 与 input 均为明文）
        FieldEncryptor.encryptColumns(encryptTypes, updateData);
        return updateData;
    }

    /**
         * 插入一条新明细行（提交行没有可用 ID：前端新增行、复制行第二次出现、或 ID 不属于本主数据）
         *
         * @param client        查询客户端
         * @param database      目标数据源方言（时间类物理列形态随方言不同）
         * @param tableName     子表物理表名
         * @param input         提交的行
         * @param fieldByColumn 子表字段白名单（fieldKey→字段类型）
         * @param encryptTypes  子表加密列字典（fieldKey→方式，落库前按方式加密）
         * @param builtins      子表模型实际拥有的内置列集合（字段行∩平台内置列，含 comp_id）
         * @param mainDataId    主表数据ID
         * @param order         本行在提交数组中的下标
         * @param cross         是否租户/公司隔离业务
         * @param compId        租户列取值（调用方解析传入，为空不写；系统链路不依赖登录态）
         * @param now           本次写入时间
         * @param loginId       操作人
         * @param ip            操作人IP
         * @throws InsertException 插入未生效时抛出
         */
    void insertSubRow(EasyQueryClient client, DynamicDatabase database, String tableName,
                              Map<String, Object> input,
                              Map<String, String> fieldByColumn, Map<String, EncryptType> encryptTypes,
                              Set<String> builtins, Long mainDataId, int order,
                              boolean cross, Long compId, LocalDateTime now, Long loginId, String ip) {

        var row = buildSubRowInsert(database, input, fieldByColumn, encryptTypes, builtins, mainDataId, order,
                cross, compId, now, loginId, ip);
        if (client.mapInsertable(row).asTable(tableName).executeRows() == 0) {
            throw new InsertException();
        }
    }

    /**
         * 构建一条新明细行的插入数据（已按方言转换、按方式加密）：批量保存时按行构建、集合一次下发
         *
         * @param database      目标数据源方言（时间类物理列形态随方言不同）
         * @param input         提交的行
         * @param fieldByColumn 子表字段白名单（fieldKey→字段类型）
         * @param encryptTypes  子表加密列字典（fieldKey→方式，落库前按方式加密）
         * @param builtins      子表模型实际拥有的内置列集合（字段行∩平台内置列，含 comp_id）
         * @param mainDataId    主表数据ID
         * @param order         本行在提交数组中的下标
         * @param cross         是否租户/公司隔离业务
         * @param compId        租户列取值（调用方解析传入，为空不写；系统链路不依赖登录态）
         * @param now           本次写入时间
         * @param loginId       操作人
         * @param ip            操作人IP
         * @return 插入数据（含新生成的行 ID）
         */
    Map<String, Object> buildSubRowInsert(DynamicDatabase database, Map<String, Object> input,
                              Map<String, String> fieldByColumn, Map<String, EncryptType> encryptTypes,
                              Set<String> builtins, Long mainDataId, int order,
                              boolean cross, Long compId, LocalDateTime now, Long loginId, String ip) {

        var row = new LinkedHashMap<String, Object>();
        for (var entry : input.entrySet()) {
            var col = entry.getKey();
            if (!fieldByColumn.containsKey(col)) {
                continue;
            }
            var type = fieldByColumn.get(col);
            var value = BizFieldValueConverter.toColumnValue(BizFieldValueConverter.bindingOf(type, database),
                    BizDataRowSupport.normalizeSubValue(type, entry.getValue()), col);
            if (value != null) {
                row.put(col, value);
            }
        }
        row.put(Entity.Fields.id, IdUtils.getId());
        row.put(SUB_MASTER_COLUMN, mainDataId);
        //内置列按字段行存在性写入（无该字段行 = 无物理列，写入会报列不存在）
        if (builtins.contains(SUB_SORT_COLUMN)) {
            row.put(SUB_SORT_COLUMN, order);
        }
        if (builtins.contains(columnName(Entity.Fields.createTime))) {
            row.put(columnName(Entity.Fields.createTime), now);
        }
        if (builtins.contains(columnName(Entity.Fields.createBy))) {
            row.put(columnName(Entity.Fields.createBy), loginId);
        }
        if (builtins.contains(columnName(Entity.Fields.createIp))) {
            row.put(columnName(Entity.Fields.createIp), ip);
        }
        if (builtins.contains(Entity.Fields.deleted)) {
            row.put(Entity.Fields.deleted, false);
        }
        if (cross && builtins.contains(COMPANY_COLUMN) && compId != null) {
            row.put(COMPANY_COLUMN, compId);
        }
        //加密列在落库前按方式加密：row 为方法内新建的写入数据，input 明文不受影响
        FieldEncryptor.encryptColumns(encryptTypes, row);
        return row;
    }

    /**
         * 物理按主键删除语句（标识符按方言引用，值以 ? 占位）
         *
         * @param database 数据库方言
         * @param table    物理表名
         * @param idColumn 主键列
         * @return 删除语句
         */
    static String deleteByIdSql(DynamicDatabase database, String table, String idColumn) {

        return "DELETE FROM " + database.quote(table) + " WHERE " + database.quote(idColumn) + " = ?";
    
    }

    /**
         * 物理按主键 + 主表列双条件删除语句（标识符按方言引用，值以 ? 占位）
         *
         * @param database   数据库方言
         * @param table      物理表名
         * @param idColumn   主键列
         * @param mainColumn 主表关联列
         * @return 删除语句
         */
    static String deleteSubRowSql(DynamicDatabase database, String table, String idColumn, String mainColumn) {

        return "DELETE FROM " + database.quote(table) + " WHERE " + database.quote(idColumn) + " = ? AND "
                + database.quote(mainColumn) + " = ?";
    
    }

    /**
         * 物理按主键集合删除语句（同一主表内）：标识符按方言引用，值以 ? 占位，最后一个参数为主表列
         *
         * @param database   数据库方言
         * @param table      物理表名
         * @param idColumn   主键列
         * @param mainColumn 主表关联列
         * @param size       本批主键个数
         * @return 删除语句
         */
    static String deleteSubRowsSql(DynamicDatabase database, String table, String idColumn, String mainColumn, int size) {

        var placeholders = new StringBuilder(size * 2);
        for (int i = 0; i < size; i++) {
            if (i > 0) {
                placeholders.append(',');
            }
            placeholders.append('?');
        }
        return "DELETE FROM " + database.quote(table) + " WHERE " + database.quote(idColumn) + " IN ("
                + placeholders + ") AND " + database.quote(mainColumn) + " = ?";
    
    }

    /**
         * 删除一条不再出现在提交数组里的明细行，两种口径按子表是否有 deleted 字段行自动判定：
         * <ul>
         *     <li>有 deleted 字段行 → 逻辑删除（ deleted=true + 审计列，今天口径不变）；</li>
         *     <li>无 deleted 字段行（导入/视图类子表没有该列）→ 物理删除，这是全仓业务数据唯一引入的
         *     物理 DELETE 入口：逻辑删除无从落地，物理删除是唯一选择。按 id + master_id 双条件删，
         *     防止越界删到其他主数据的明细。物理删除不进变更审计、误删无回滚，仅出现在此类子表上。</li>
         * </ul>
         *
         * @param client     查询客户端
         * @param tableName  子表物理表名
         * @param mainDataId 主表数据ID（物理删除时与 rowId 组成双条件）
         * @param rowId      明细行ID
         * @param builtins   子表模型实际拥有的内置列集合（字段行∩平台内置列，含 comp_id）
         * @param now        本次写入时间
         * @param loginId    操作人
         * @param ip         操作人IP
         */
    void removeSubRow(EasyQueryClient client, String tableName, Long mainDataId, Long rowId,
                              Set<String> builtins, LocalDateTime now, Long loginId, String ip) {

        if (!builtins.contains(Entity.Fields.deleted)) {
            //标识符随方言加引用，避免 Oracle/达梦把未加引号的名字转大写导致表/列不存在
            var database = DynamicDatabase.from(DbUtils.getDbType(client));
            client.sqlExecute(BizDataRowSupport.deleteSubRowSql(database, tableName, Entity.Fields.id, SUB_MASTER_COLUMN),
                    List.of(rowId, mainDataId));
            return;
        }
        client.mapUpdatable(buildSubRowRemoval(builtins, rowId, now, loginId, ip))
                .whereColumns(Entity.Fields.id).asTable(tableName).executeRows();
    }

    /**
         * 批量删除不再出现在提交数组里的明细行，口径与 {@link #removeSubRow} 一致：
         * 有 deleted 列则逻辑删除（同一 SET 列集合合并为一次集合更新），否则物理删除（id IN 分批下发）
         */
    void removeSubRows(EasyQueryClient client, String tableName, Long mainDataId, List<Long> rowIds,
                              Set<String> builtins, LocalDateTime now, Long loginId, String ip) {

        if (rowIds == null || rowIds.isEmpty()) {
            return;
        }
        if (!builtins.contains(Entity.Fields.deleted)) {
            var database = DynamicDatabase.from(DbUtils.getDbType(client));
            for (int from = 0; from < rowIds.size(); from += DELETE_BATCH_SIZE) {
                var chunk = rowIds.subList(from, Math.min(from + DELETE_BATCH_SIZE, rowIds.size()));
                var params = new ArrayList<Object>(chunk);
                params.add(mainDataId);
                client.sqlExecute(BizDataRowSupport.deleteSubRowsSql(database, tableName, Entity.Fields.id,
                        SUB_MASTER_COLUMN, chunk.size()), params);
            }
            return;
        }
        var updates = new ArrayList<Map<String, Object>>(rowIds.size());
        for (var rowId : rowIds) {
            updates.add(buildSubRowRemoval(builtins, rowId, now, loginId, ip));
        }
        client.mapUpdatable(updates).whereColumns(Entity.Fields.id).asTable(tableName).executeRows();
    }

    /** 逻辑删除一行的更新数据（deleted=true + 审计列 + id 定位列） */
    private Map<String, Object> buildSubRowRemoval(Set<String> builtins, Long rowId,
                              LocalDateTime now, Long loginId, String ip) {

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
        updateData.put(Entity.Fields.id, rowId);
        return updateData;
    }

    /** 批量写入明细行：更新与插入各集合一次下发（更新按 id 定位；不同 SET 列集合由 easy-query 按 SQL 分组） */
    void saveSubRowBatch(EasyQueryClient client, String tableName,
                              List<Map<String, Object>> updates, List<Map<String, Object>> inserts) {

        if (!updates.isEmpty()) {
            client.mapUpdatable(updates).whereColumns(Entity.Fields.id).asTable(tableName).executeRows();
        }
        if (!inserts.isEmpty() && client.mapInsertable(inserts).asTable(tableName).executeRows() == 0) {
            throw new InsertException();
        }
    }

    /**
         * 数组类型值序列化为 JSON 数组文本落库（null 与非数组类型原值返回；已是文本的原样 trim，空文本归 null）
         *
         * @param type  字段类型
         * @param value 原始值
         * @return 落库值；数组类型为 JSON 数组文本
         */
    static Object arrayToJson(String type, Object value) {

        if (value == null || !BizDesignFieldConstants.isArrayType(type)) {
            return value;
        }
        if (value instanceof String text) {
            return text.trim().isEmpty() ? null : text.trim();
        }
        return JsonUtils.serialize(value);
    
    }

    /**
         * 明细行单元格值清洗：null/嵌套结构跳过（数组类型值序列化为 JSON 数组文本），空串仅字符串类列保留
         *
         * @param type  字段类型
         * @param value 原始值
         * @return 清洗后的值；null 表示跳过该单元格
         */
    static Object normalizeSubValue(String type, Object value) {

        if (value == null) {
            return null;
        }
        if (BizDesignFieldConstants.isArrayType(type)) {
            return BizDataRowSupport.arrayToJson(type, value);
        }
        if (BizDataSchemaSupport.isNestedValue(value)) {
            return null;
        }
        if ("".equals(value) && !BizDataSchemaSupport.isTextSemanticType(type)) {
            return null;
        }
        return value;
    
    }

    /**
         * 主表单元格值清洗：数组类型序列化为 JSON 数组文本；空串仅文本语义列保留，其余类型归 null。
         * 与子表 {@link #normalizeSubValue} 同一空串口径，但不丢弃嵌套结构（主表 OBJECT 等既有写入形态保持不变）。
         *
         * @param type  字段类型
         * @param value 原始值
         * @return 清洗后的值
         */
    static Object normalizeMainValue(String type, Object value) {

        Object normalized = BizDataRowSupport.arrayToJson(type, value);
        if ("".equals(normalized) && !BizDataSchemaSupport.isTextSemanticType(type)) {
            return null;
        }
        return normalized;
    
    }

    /**
         * 读取数据包：主表行（ID直查口径）+ 指定子表的现行明细行（数组列反序列化为数组）
         *
         * @param model    主表模型
         * @param dataId   数据行ID
         * @param subCodes 需要读取的子表模型code集合
         * @return 数据包；主表行不存在时 mainRow 为 null
         */
    DataBag readDataBag(SysBizDataModelEntity model, Long dataId, Set<String> subCodes) {

        var client = DbUtils.getEasyQueryClientNotNull();
        var mainRow = readRawRow(model, dataId, client);
        var meta = modelMetaService.getMeta(model.getId());
        List<SysBizDataModelEntity> subList = meta == null ? List.of() : meta.getSubModels();
        var subRows = new LinkedHashMap<String, List<Map<String, Object>>>();
        for (var sub : subList) {
            if (subCodes.contains(sub.getCode())) {
                var rows = querySubRows(sub, dataId, client);
                BizDataRowSupport.deserializeArrayRows(schemaSupport.getModelFields(sub.getId()), rows);
                subRows.put(sub.getCode(), rows);
            }
        }
        if (mainRow != null) {
            var mainFields = meta == null ? List.<SysBizDataModelFieldEntity>of() : meta.getFields();
            FieldEncryptor.decryptRows(mainFields, List.of(mainRow));
            BizDataRowSupport.deserializeArrayRows(mainFields, List.of(mainRow));
        }
        return new DataBag(model, mainRow, subList, subRows);
    
    }

    /**
         * 从寻址键集合解析涉及的子表模型code集合（无 $ 的纯主表列不计入）
         *
         * @param addresses 寻址键集合
         * @return 子表模型code集合
         */
    static Set<String> subCodesOf(Collection<String> addresses) {

        var codes = new LinkedHashSet<String>();
        for (var address : addresses) {
            var addr = FlowNodeProps.Subprocess.parseAddress(address);
            if (addr != null && addr.isSubColumn()) {
                codes.add(addr.subModelCode());
            }
        }
        return codes;
    
    }
}

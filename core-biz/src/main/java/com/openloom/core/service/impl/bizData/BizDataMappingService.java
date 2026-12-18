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
 * {@code BizDataService} 拆分协作类：Mapping 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizDataMappingService {

    @Inject
    private BizDataRowSupport rowSupport;
    @Inject
    private BizDataSchemaSupport schemaSupport;
    @Inject
    private EasyEntityQuery db;

    /**
         * 子流程数据输入重同步（父再次推进到子流程节点：按输入映射覆盖既有子数据的映射列，
         * 子表行以父行数为准增/减）；目标数据版本冲突时抛出，由触发链路翻译为触发失败回退
         *
         * @param dto 同步参数（目标=子数据 / 源=父数据 / 映射=inputMapping）
         */
    void resyncChildData(BizChildDataSyncDTO dto) {

        syncMappedData(dto, true);
    
    }

    /**
         * 子流程输出回写父数据（完成时点按输出映射把子数据值写回父数据映射列，
         * 父表行以子行数为准增/减）；版本冲突自动重试，仍冲突告警不阻断流程推进
         *
         * @param dto 同步参数（目标=父数据 / 源=子数据 / 映射=outputMapping）
         */
    void writeBackData(BizChildDataSyncDTO dto) {

        syncMappedData(dto, false);
    
    }

    /**
         * 回填业务数据-流程关联记录的实例ID（子实例启动后调用）
         *
         * @param relId      流程关联记录ID（可为空，空操作）
         * @param instanceId 流程实例ID（可为空，空操作）
         */
    void bindFlowRelInstance(Long relId, Long instanceId) {

        if (relId == null || instanceId == null) {
            return;
        }
        db.updatable(SysBizFlowRelEntity.class).setColumns(r -> r.instanceId().set(instanceId))
                .whereById(relId).executeRows();
    
    }

    /**
         * 组装映射同步上下文：目标/源模型加载、映射白名单过滤、源数据包读取
         *
         * @param dto 同步参数
         * @return 同步上下文；映射过滤后为空时返回 null（无可同步内容）
         */
    MappingSyncCtx mappingSyncCtx(BizChildDataSyncDTO dto) {

        var targetModel = schemaSupport.getModel(dto.getTargetModelId());
        BizDataSchemaSupport.assertModelWritable(targetModel, "同步子流程数据");
        var sourceModel = schemaSupport.getModel(dto.getSourceModelId());
        var targetSubModels = rowSupport.getSubModels(targetModel.getId());
        var mapping = checkMapping(dto.getMapping(), targetModel, targetSubModels, sourceModel, rowSupport.getSubModels(sourceModel.getId()));
        if (mapping.isEmpty()) {
            return null;
        }
        var source = rowSupport.readDataBag(sourceModel, dto.getSourceDataId(), BizDataRowSupport.subCodesOf(mapping.values()));
        AssertUtils.notNull(source.mainRow(), "源数据不存在，无法同步子流程映射");
        var targetFields = schemaSupport.getModelFields(targetModel.getId());
        var client = DbUtils.getEasyQueryClientNotNull();
        return new MappingSyncCtx(targetModel, BizDataSchemaSupport.mainFieldColumns(targetFields), BizDataSchemaSupport.builtinColumnsOf(targetModel.getModelType(), targetFields), client,
                DynamicDatabase.from(DbUtils.getDbType(client)), source,
                mappedTypes(targetSubModels, mapping), schemaSupport.getTableName(targetModel), ContextUtils.getIp(), mapping);
    
    }

    /**
         * 按映射把源数据同步到目标数据的映射列：主表映射列更新（有版本列时 CAS 更新与版本推进，无版本列时按 id 直写），
         * 子表映射列按行序对齐 upsert+删尾（以源行数为准）。
         * <p>版本冲突重读重算重试 {@link #MAPPING_CONFLICT_RETRY} 次：failOnConflict=true（重同步）仍冲突时
         * 抛出，由触发链路翻译为触发失败回退；false（回写）则告警返回，不阻断流程推进。无版本列模型不冲突、单轮即终。</p>
         *
         * @param dto            同步参数（目标/源定位与映射）
         * @param failOnConflict 冲突重试仍失败时是否抛出
         */
    void syncMappedData(BizChildDataSyncDTO dto, boolean failOnConflict) {

        var ctx = mappingSyncCtx(dto);
        if (ctx == null) {
            return;
        }
        for (int attempt = 0; attempt < MAPPING_CONFLICT_RETRY; attempt++) {
            if (syncMappedOnce(dto, ctx)) {
                return;
            }
        }
        if (failOnConflict) {
            throw new ConcurrentModifyException("子流程映射同步时目标数据已被他人改动，请重新操作");
        }
        log.warn("子流程映射回写版本冲突重试未成: modelId={}, dataId={}", ctx.targetModel().getId(), dto.getTargetDataId());
    
    }

    /**
         * 应用映射到目标包并算出主表需要更新的映射列（归一化后等值的列不写，空表示主表无变化）
         *
         * @param ctx    同步上下文
         * @param target 目标数据包
         * @return 需要 SET 的列（key=列名）
         */
    Map<String, Object> mappedMainUpdates(MappingSyncCtx ctx, DataBag target) {

        var originalMain = new LinkedHashMap<>(target.mainRow());
        applyMapping(ctx.source(), target, ctx.mapping());
        var updates = new LinkedHashMap<String, Object>();
        for (var key : ctx.mapping().keySet()) {
            var addr = FlowNodeProps.Subprocess.parseAddress(key);
            if (addr == null || addr.isSubColumn()) {
                continue;
            }
            var field = ctx.fieldByColumn().get(addr.fieldKey());
            var type = field.getType();
            if (Objects.equals(BizValueKeys.normalizedKey(type, originalMain.get(addr.fieldKey())),
                    BizValueKeys.normalizedKey(type, target.mainRow().get(addr.fieldKey())))) {
                continue;
            }
            //映射搬运的存量内容可能未净化（来源是库中旧数据），落盘前按字段标记统一收口
            var value = ContentSanitizer.sanitizeField(field, BizDataRowSupport.arrayToJson(type, target.mainRow().get(addr.fieldKey())));
            updates.put(addr.fieldKey(), BizFieldValueConverter.toColumnValue(
                    BizFieldValueConverter.bindingOf(type, ctx.database()), value, field.getName()));
        }
        return updates;
    
    }

    /**
         * 映射同步一轮：读目标包→应用映射→主表映射列更新→落子表行；
         * 主表映射列无变化时不动版本直接落子表，CAS 落空返回 false 由调用方重读重算；无版本列模型直写不返回 false
         *
         * @param dto 同步参数（目标数据ID/操作人）
         * @param ctx 同步上下文
         * @return true=本轮已应用；false=目标版本冲突需重试
         */
    boolean syncMappedOnce(BizChildDataSyncDTO dto, MappingSyncCtx ctx) {

        var target = rowSupport.readDataBag(ctx.targetModel(), dto.getTargetDataId(), BizDataRowSupport.subCodesOf(ctx.mapping().keySet()));
        AssertUtils.notNull(target.mainRow(), "目标数据不存在，无法同步子流程映射");
        //无版本列模型 version 为 null：casUpdateMain 按 id 直写，外层重试循环首轮即终
        var version = IBizDataService.versionOf(target.mainRow());
        var updates = mappedMainUpdates(ctx, target);
        if (!updates.isEmpty() && !casUpdateMain(dto, ctx, updates, version)) {
            return false;
        }
        persistMappedSubRows(ctx.client(), target, ctx.typeBySub(), dto.getOperatorId(), ctx.ip());
        return true;
    
    }

    /**
         * 主表映射列更新（审计列按字段行存在性写入；有版本列时 CAS 更新并推进到基准+1，无版本列时按 id 直写）
         *
         * @param dto     同步参数
         * @param ctx     同步上下文
         * @param updates 需要 SET 的映射列（调用方保证非空，原地追加审计列与版本）
         * @param version 读取到的基准版本；无版本列模型为 null
         * @return true=更新生效；false=有版本列且版本被其他链路推进（无版本列不会返回 false）
         */
    boolean casUpdateMain(BizChildDataSyncDTO dto, MappingSyncCtx ctx,
                                  Map<String, Object> updates, Long version) {

        updates.put(Entity.Fields.id, dto.getTargetDataId());
        if (ctx.builtins().contains(columnName(Entity.Fields.updateTime))) {
            updates.put(columnName(Entity.Fields.updateTime), LocalDateTime.now());
        }
        if (ctx.builtins().contains(columnName(Entity.Fields.updateBy))) {
            updates.put(columnName(Entity.Fields.updateBy), dto.getOperatorId());
        }
        if (ctx.builtins().contains(columnName(Entity.Fields.updateIp))) {
            updates.put(columnName(Entity.Fields.updateIp), ctx.ip());
        }
        //加密列在落库前加密：mappedMainUpdates 的等值判定已按明文完成
        FieldEncryptor.encryptRow(ctx.fieldByColumn().values(), updates);
        if (version == null) {
            //无版本列：不加版本条件按 id 直写（executeRows()==0 只可能是行被删除，由下一轮读取报「目标数据不存在」）
            return ctx.client().mapUpdatable(updates).whereColumns(Entity.Fields.id)
                    .asTable(ctx.tableName()).executeRows() > 0;
        }
        //MapValue(写入值, 条件值)：version 同一列在 SET 取新版本、在 WHERE 取基准版本
        updates.put(IBizDataService.VERSION_COLUMN, new MapValue(version + 1, version));
        return ctx.client().mapUpdatable(updates).whereColumns(Entity.Fields.id, IBizDataService.VERSION_COLUMN)
                .asTable(ctx.tableName()).executeRows() > 0;
    
    }

    /**
         * 按寻址键解析字段元数据（跨主表/子表白名单），解析失败或字段不在白名单时返回 null
         *
         * @param mainFields 主表字段白名单（fieldKey→字段元数据）
         * @param subs       子表模型列表
         * @param address    寻址键（裸 fieldKey 或 子模型code$fieldKey）
         * @return 字段元数据；越界/不存在时 null
         */
    SysBizDataModelFieldEntity mappingFieldOf(Map<String, SysBizDataModelFieldEntity> mainFields,
                                                      List<SysBizDataModelEntity> subs, String address) {

        var addr = FlowNodeProps.Subprocess.parseAddress(address);
        if (addr == null) {
            return null;
        }
        if (!addr.isSubColumn()) {
            return mainFields.get(addr.fieldKey());
        }
        for (var sub : subs) {
            if (sub.getCode().equals(addr.subModelCode())) {
                return schemaSupport.subFieldColumns(sub).get(addr.fieldKey());
            }
        }
        return null;
    
    }

    /**
         * 跨级映射项方向合法性：源为一对多明细列、目标为单值容器（主表列或一对一子表列）时，
         * 目标字段必须是数组类型（聚合写入）；其余方向恒合法（一对一子表列=单值容器，单值直传）
         *
         * @param targetKey   目标侧寻址键
         * @param sourceKey   源侧寻址键
         * @param targetField 目标字段元数据
         * @param targetSubs  目标侧子表模型列表
         * @param sourceSubs  源侧子表模型列表
         * @return true=方向合法；false=聚合目标不是数组类型
         */
    static boolean aggregateTargetValid(String targetKey, String sourceKey,
                                                SysBizDataModelFieldEntity targetField,
                                                List<SysBizDataModelEntity> targetSubs,
                                                List<SysBizDataModelEntity> sourceSubs) {

        var targetAddr = FlowNodeProps.Subprocess.parseAddress(targetKey);
        var sourceAddr = FlowNodeProps.Subprocess.parseAddress(sourceKey);
        if (!BizDataMappingService.isOneToManySubColumn(sourceSubs, sourceAddr) || !BizDataMappingService.isSingleValueTarget(targetSubs, targetAddr)) {
            return true;
        }
        return BizDesignFieldConstants.isArrayType(targetField.getType());
    
    }

    /**
         * 寻址键是否指向一对多明细列（子表列且子表关系非一对一）
         *
         * @param subs 候选子表模型列表
         * @param addr 寻址键（可为 null）
         * @return true=一对多明细列
         */
    static boolean isOneToManySubColumn(List<SysBizDataModelEntity> subs,
                                                FlowNodeProps.MappingAddress addr) {

        if (addr == null || !addr.isSubColumn()) {
            return false;
        }
        var sub = BizDataSchemaSupport.subModelOf(subs, addr.subModelCode());
        return sub != null && !BizDesignFieldConstants.MODEL_RELATION_ONE_TO_ONE.equals(sub.getRelation());
    
    }

    /**
         * 寻址键是否为单值容器（主表列，或一对一子表列）
         *
         * @param subs 候选子表模型列表
         * @param addr 寻址键（可为 null）
         * @return true=单值容器
         */
    static boolean isSingleValueTarget(List<SysBizDataModelEntity> subs,
                                               FlowNodeProps.MappingAddress addr) {

        if (addr == null) {
            return false;
        }
        if (!addr.isSubColumn()) {
            return true;
        }
        var sub = BizDataSchemaSupport.subModelOf(subs, addr.subModelCode());
        return sub != null && BizDesignFieldConstants.MODEL_RELATION_ONE_TO_ONE.equals(sub.getRelation());
    
    }

    /**
         * 校验单个映射项：两侧字段必须在白名单内且方向合法，合法写入收集器，非法告警忽略
         *
         * @param valid      合法映射收集器（原地写入）
         * @param targetKey  目标侧寻址键
         * @param sourceKey  源侧寻址键
         * @param targetMain 目标主表字段白名单
         * @param targetSubs 目标子表模型列表
         * @param sourceMain 源主表字段白名单
         * @param sourceSubs 源子表模型列表
         */
    void collectValidMapping(Map<String, String> valid, String targetKey, String sourceKey,
                                     Map<String, SysBizDataModelFieldEntity> targetMain,
                                     List<SysBizDataModelEntity> targetSubs,
                                     Map<String, SysBizDataModelFieldEntity> sourceMain,
                                     List<SysBizDataModelEntity> sourceSubs) {

        var targetField = mappingFieldOf(targetMain, targetSubs, targetKey);
        var sourceField = mappingFieldOf(sourceMain, sourceSubs, sourceKey);
        if (targetField == null || sourceField == null) {
            log.warn("[bizData][子流程]映射字段不存在被忽略: target={}, source={}", targetKey, sourceKey);
            return;
        }
        if (!BizDataMappingService.aggregateTargetValid(targetKey, sourceKey, targetField, targetSubs, sourceSubs)) {
            log.warn("[bizData][子流程]聚合目标不是数组类型被忽略: field={}", targetKey);
            return;
        }
        valid.put(targetKey, sourceKey);
    
    }

    /**
         * 映射校验：目标/源寻址键必须在双方模型白名单内、方向合法，非法项忽略并告警；
         * 整表条目（子模型code$*）延后展开为同名交集列映射，不覆盖显式列条目（同目标列冲突时显式优先）
         *
         * @param mapping     映射（目标侧寻址键→源侧寻址键）
         * @param targetModel 目标主表模型
         * @param targetSubs  目标子表模型列表
         * @param sourceModel 源主表模型
         * @param sourceSubs  源子表模型列表
         * @return 校验通过的映射项（整表条目已展开为列级形态）
         */
    Map<String, String> checkMapping(Map<String, String> mapping,
                                             SysBizDataModelEntity targetModel, List<SysBizDataModelEntity> targetSubs,
                                             SysBizDataModelEntity sourceModel, List<SysBizDataModelEntity> sourceSubs) {

        if (mapping == null || mapping.isEmpty()) {
            return Map.of();
        }
        var targetMain = BizDataSchemaSupport.mainFieldColumns(schemaSupport.getModelFields(targetModel.getId()));
        var sourceMain = BizDataSchemaSupport.mainFieldColumns(schemaSupport.getModelFields(sourceModel.getId()));
        var valid = new LinkedHashMap<String, String>();
        //整表条目延后处理：显式列条目先入表，整表展开遇同目标列时不覆盖
        var wholeTables = new ArrayList<Map.Entry<String, String>>();
        for (var entry : mapping.entrySet()) {
            if (BizDataMappingService.isWholeTableAddress(entry.getKey()) || BizDataMappingService.isWholeTableAddress(entry.getValue())) {
                wholeTables.add(entry);
                continue;
            }
            collectValidMapping(valid, entry.getKey(), entry.getValue(), targetMain, targetSubs, sourceMain, sourceSubs);
        }
        for (var entry : wholeTables) {
            expandWholeTableMapping(valid, entry.getKey(), entry.getValue(), targetSubs, sourceSubs);
        }
        return valid;
    
    }

    /**
         * 整表映射展开：两端必须同为子表整表、子表存在且与主表关系一致（否则告警忽略），
         * 合法时按两侧子表同名（fieldKey 相同）列交集展开为列映射，已存在显式条目的目标列不覆盖
         *
         * @param valid      合法映射收集器（原地写入）
         * @param targetKey  目标侧寻址键（子模型code$*）
         * @param sourceKey  源侧寻址键（子模型code$*）
         * @param targetSubs 目标子表模型列表
         * @param sourceSubs 源子表模型列表
         */
    void expandWholeTableMapping(Map<String, String> valid, String targetKey, String sourceKey,
                                         List<SysBizDataModelEntity> targetSubs, List<SysBizDataModelEntity> sourceSubs) {

        var targetAddr = FlowNodeProps.Subprocess.parseAddress(targetKey);
        var sourceAddr = FlowNodeProps.Subprocess.parseAddress(sourceKey);
        if (targetAddr == null || sourceAddr == null || !targetAddr.isWholeTable() || !sourceAddr.isWholeTable()) {
            log.warn("[bizData][子流程]整表映射两端必须都是子表整表被忽略: target={}, source={}", targetKey, sourceKey);
            return;
        }
        var targetSub = BizDataSchemaSupport.subModelOf(targetSubs, targetAddr.subModelCode());
        var sourceSub = BizDataSchemaSupport.subModelOf(sourceSubs, sourceAddr.subModelCode());
        if (targetSub == null || sourceSub == null) {
            log.warn("[bizData][子流程]整表映射的子表不存在被忽略: target={}, source={}", targetKey, sourceKey);
            return;
        }
        if (!Objects.equals(targetSub.getRelation(), sourceSub.getRelation())) {
            log.warn("[bizData][子流程]整表映射两侧子表与主表关系不一致被忽略: target={}, source={}", targetKey, sourceKey);
            return;
        }
        var separator = BizDesignFieldConstants.REF_ATTR_SEPARATOR;
        var sourceColumns = schemaSupport.subFieldColumns(sourceSub);
        for (var column : schemaSupport.subFieldColumns(targetSub).keySet()) {
            if (!sourceColumns.containsKey(column)) {
                continue;
            }
            valid.putIfAbsent(targetAddr.subModelCode() + separator + column,
                    sourceAddr.subModelCode() + separator + column);
        }
    
    }

    /**
         * 寻址键是否子表整表形态（含 $ 且列位为整表标记）
         *
         * @param address 寻址键（可为null）
         * @return true=子表整表寻址
         */
    static boolean isWholeTableAddress(String address) {

        var addr = FlowNodeProps.Subprocess.parseAddress(address);
        return addr != null && addr.isWholeTable();
    
    }

    /**
         * 目标子表映射列类型表（子模型code→(字段key→字段类型)），只收映射寻址键涉及的列
         *
         * @param subModels 子表模型列表
         * @param mapping   映射（目标侧寻址键→源侧寻址键）
         * @return 子模型code→映射列类型表；无子表列映射时为空 map
         */
    Map<String, Map<String, String>> mappedTypes(List<SysBizDataModelEntity> subModels,
                                                         Map<String, String> mapping) {

        var types = new LinkedHashMap<String, Map<String, String>>();
        for (var address : mapping.keySet()) {
            var addr = FlowNodeProps.Subprocess.parseAddress(address);
            if (addr == null || !addr.isSubColumn()) {
                continue;
            }
            var sub = BizDataSchemaSupport.subModelOf(subModels, addr.subModelCode());
            var field = sub == null ? null : schemaSupport.subFieldColumns(sub).get(addr.fieldKey());
            if (field != null) {
                types.computeIfAbsent(addr.subModelCode(), _ -> new LinkedHashMap<>())
                        .put(addr.fieldKey(), field.getType());
            }
        }
        return types;
    
    }

    /**
         * 主表目标列的映射值：主表源直传；一对一子表源取首行单值；一对多明细源聚合成一维数组
         *
         * @param source     源数据包
         * @param sourceAddr 源侧寻址键
         * @return 目标值
         */
    static Object mappedMainValue(DataBag source, FlowNodeProps.MappingAddress sourceAddr) {

        if (!sourceAddr.isSubColumn()) {
            return source.mainRow().get(sourceAddr.fieldKey());
        }
        if (BizDataMappingService.isOneToManySubColumn(source.subModels(), sourceAddr)) {
            return BizDataMappingService.aggregateColumn(source, sourceAddr);
        }
        return BizDataMappingService.firstSubValue(source, sourceAddr);
    
    }

    /**
         * 子表列首行值（一对一子表列=单值容器直传；无行时 null）
         *
         * @param source 源数据包
         * @param addr   源侧寻址键（子表列）
         * @return 首行值；子表无行时 null
         */
    static Object firstSubValue(DataBag source, FlowNodeProps.MappingAddress addr) {

        var rows = source.subRows().getOrDefault(addr.subModelCode(), List.of());
        return rows.isEmpty() ? null : rows.getFirst().get(addr.fieldKey());
    
    }

    /**
         * 聚合源子表列为一维数组（按行序取每行值，null 跳过）
         *
         * @param source 源数据包
         * @param addr   源侧寻址键（子表列）
         * @return 值列表；子表行缺失时为空列表
         */
    static List<Object> aggregateColumn(DataBag source, FlowNodeProps.MappingAddress addr) {

        var rows = source.subRows().getOrDefault(addr.subModelCode(), List.of());
        var values = new ArrayList<>(rows.size());
        for (var row : rows) {
            var value = row.get(addr.fieldKey());
            if (value != null) {
                values.add(value);
            }
        }
        return values;
    
    }

    /**
         * 驱动行集：第一条源侧寻址键为一对多明细列的映射对应的源子表行；
         * 一对一子表列是单值容器、不参与行序对齐，全为主表/一对一源时返回 null
         *
         * @param source        源数据包
         * @param columnMapping 列映射（目标字段key→源侧寻址键）
         * @return 驱动行列表；无一对多源时 null
         */
    static List<Map<String, Object>> driverRows(DataBag source, Map<String, String> columnMapping) {

        for (var sourceKey : columnMapping.values()) {
            var addr = FlowNodeProps.Subprocess.parseAddress(sourceKey);
            if (BizDataMappingService.isOneToManySubColumn(source.subModels(), addr)) {
                return source.subRows().getOrDefault(addr.subModelCode(), List.of());
            }
        }
        return null;
    
    }

    /**
         * 取第 i 行的填充值：源主表列与一对一子表列广播（每行重复首行值）；一对多明细列按行序取值（越界为 null）
         *
         * @param source    源数据包
         * @param driver    驱动行集（源含一对多明细列映射时非 null）
         * @param sourceKey 源侧寻址键
         * @param index     行下标
         * @return 填充值
         */
    static Object sourceValue(DataBag source, List<Map<String, Object>> driver,
                                      String sourceKey, int index) {

        var addr = FlowNodeProps.Subprocess.parseAddress(sourceKey);
        if (addr == null) {
            return null;
        }
        if (!addr.isSubColumn()) {
            return source.mainRow().get(addr.fieldKey());
        }
        if (!BizDataMappingService.isOneToManySubColumn(source.subModels(), addr)) {
            return BizDataMappingService.firstSubValue(source, addr);
        }
        if (driver == null || index >= driver.size()) {
            return null;
        }
        return driver.get(index).get(addr.fieldKey());
    
    }

    /**
         * 映射任一源值非空（一对一子表在无现行行时决定是否新增一行的判据）
         *
         * @param source        源数据包
         * @param columnMapping 列映射（目标字段key→源侧寻址键）
         * @return true=存在非空源值
         */
    static boolean anySourceValue(DataBag source, Map<String, String> columnMapping) {

        for (var sourceKey : columnMapping.values()) {
            if (BizDataMappingService.sourceValue(source, null, sourceKey, 0) != null) {
                return true;
            }
        }
        return false;
    
    }

    /**
         * 应用映射：主表目标列直传（一对一子表源取首行单值；一对多明细源聚合成一维数组），
         * 子表目标列按目标子表分组后逐行填充
         *
         * @param source  源数据包
         * @param target  目标数据包（原地更新主表行与子表行）
         * @param mapping 映射（目标侧寻址键→源侧寻址键）
         */
    void applyMapping(DataBag source, DataBag target, Map<String, String> mapping) {

        var subTargets = new LinkedHashMap<String, Map<String, String>>();
        for (var entry : mapping.entrySet()) {
            var targetAddr = FlowNodeProps.Subprocess.parseAddress(entry.getKey());
            var sourceAddr = FlowNodeProps.Subprocess.parseAddress(entry.getValue());
            if (targetAddr == null || sourceAddr == null) {
                continue;
            }
            if (targetAddr.isSubColumn()) {
                subTargets.computeIfAbsent(targetAddr.subModelCode(), _ -> new LinkedHashMap<>())
                        .put(targetAddr.fieldKey(), entry.getValue());
                continue;
            }
            target.mainRow().put(targetAddr.fieldKey(), BizDataMappingService.mappedMainValue(source, sourceAddr));
        }
        for (var entry : subTargets.entrySet()) {
            fillTargetSubRows(source, target, entry.getKey(), entry.getValue());
        }
    
    }

    /**
         * 对齐行数：一对一目标（单值容器）恒保留一行承载映射值，无现行行时仅可写（一对多聚合或单值源非空）才建一行；
         * 一对多目标按驱动行序对齐（有驱动行集=以源行数为准，无=保持现有行数不增删）
         *
         * @param source        源数据包
         * @param targetSub     目标子表模型
         * @param driver        驱动行集（无一对多源时 null）
         * @param existingRows  现有行数
         * @param columnMapping 列映射（目标字段key→源侧寻址键）
         * @return 对齐后的目标行数
         */
    static int alignedRowCount(DataBag source, SysBizDataModelEntity targetSub,
                                       List<Map<String, Object>> driver, int existingRows,
                                       Map<String, String> columnMapping) {

        var oneToOne = BizDesignFieldConstants.MODEL_RELATION_ONE_TO_ONE.equals(targetSub.getRelation());
        if (oneToOne) {
            if (existingRows > 0) {
                return 1;
            }
            return driver != null ? (driver.isEmpty() ? 0 : 1)
                    : (BizDataMappingService.anySourceValue(source, columnMapping) ? 1 : 0);
        }
        return driver != null ? driver.size() : existingRows;
    
    }

    /**
         * 按行序填充目标子表行：现有行按位拷贝保留（含行ID），第 i 行填第 i 行、主表/一对一源广播每行重复，
         * 一对多源写入单值容器（一对一目标子表列）时聚合成数组，尾部增/减至对齐行数（新增行只填映射列）
         *
         * @param source        源数据包
         * @param target        目标数据包（原地替换目标子表行列表）
         * @param targetSubCode 目标子表模型code
         * @param columnMapping 目标子表列映射（目标字段key→源侧寻址键）
         */
    void fillTargetSubRows(DataBag source, DataBag target, String targetSubCode,
                                   Map<String, String> columnMapping) {

        var targetSub = BizDataSchemaSupport.subModelOf(target.subModels(), targetSubCode);
        if (targetSub == null) {
            return;
        }
        var driver = BizDataMappingService.driverRows(source, columnMapping);
        var existing = target.subRows().getOrDefault(targetSubCode, List.of());
        var size = BizDataMappingService.alignedRowCount(source, targetSub, driver, existing.size(), columnMapping);
        var aligned = new ArrayList<Map<String, Object>>(size);
        for (int i = 0; i < size; i++) {
            var row = new LinkedHashMap<String, Object>();
            if (i < existing.size()) {
                row.putAll(existing.get(i));
            }
            for (var entry : columnMapping.entrySet()) {
                row.put(entry.getKey(), BizDataMappingService.subCellValue(source, targetSub, driver, entry.getValue(), i));
            }
            aligned.add(row);
        }
        target.subRows().put(targetSubCode, aligned);
    
    }

    /**
         * 目标子表单元格的映射值：一对多明细源写入单值容器（一对一目标子表列）时聚合成一维数组；
         * 其余按行序取值/单值直传
         *
         * @param source    源数据包
         * @param targetSub 目标子表模型
         * @param driver    驱动行集（无一对多源时 null）
         * @param sourceKey 源侧寻址键
         * @param index     行下标
         * @return 填充值
         */
    static Object subCellValue(DataBag source, SysBizDataModelEntity targetSub,
                                       List<Map<String, Object>> driver, String sourceKey, int index) {

        var addr = FlowNodeProps.Subprocess.parseAddress(sourceKey);
        if (BizDataMappingService.isOneToManySubColumn(source.subModels(), addr)
                && BizDesignFieldConstants.MODEL_RELATION_ONE_TO_ONE.equals(targetSub.getRelation())) {
            return BizDataMappingService.aggregateColumn(source, addr);
        }
        return BizDataMappingService.sourceValue(source, driver, sourceKey, index);
    
    }

    /**
         * 库中现行子表行按行ID索引
         *
         * @param dbRows 现行行列表
         * @return 行ID→行
         */
    static Map<Long, Map<String, Object>> subRowsById(List<Map<String, Object>> dbRows) {

        var byId = new LinkedHashMap<Long, Map<String, Object>>();
        for (var row : dbRows) {
            byId.put(Convert.toLong(row.get(Entity.Fields.id)), row);
        }
        return byId;
    
    }

    /**
         * 删除库中未被对齐行保留的目标子表行
         *
         * @param client     查询客户端
         * @param sub        目标子表模型
         * @param mainDataId 主表数据ID
         * @param dbById     库中现行行（行ID→行）
         * @param kept       对齐后保留的行ID集合
         * @param operatorId 操作人
         * @param ip         操作人IP
         */
    void removeUnkeptRows(EasyQueryClient client, SysBizDataModelEntity sub, Long mainDataId,
                                  Map<Long, Map<String, Object>> dbById, Set<Long> kept,
                                  Long operatorId, String ip) {

        var builtins = BizDataSchemaSupport.builtinColumnsOf(sub.getModelType(), schemaSupport.getModelFields(sub.getId()));
        var now = LocalDateTime.now();
        for (var dbRowId : dbById.keySet()) {
            if (!kept.contains(dbRowId)) {
                rowSupport.removeSubRow(client, schemaSupport.getTableName(sub), mainDataId, dbRowId, builtins, now, operatorId, ip);
            }
        }
    
    }

    /**
         * 落盘一行对齐后的目标子表行：命中现行行→只写映射列（含顺序）；新行→插入（只填映射列）
         *
         * @param client     查询客户端
         * @param database   目标数据源方言（时间类物理列形态随方言不同）
         * @param target     目标数据包
         * @param sub        目标子表模型
         * @param columns    子表映射列类型表（字段key→字段类型）
         * @param dbById     库中现行行（行ID→行）
         * @param row        对齐后的行
         * @param index      行下标（写入 sort_no）
         * @param operatorId 操作人
         * @param ip         操作人IP
         * @return 命中的现行行ID；新插入行返回 null
         */
    Long persistAlignedRow(EasyQueryClient client, DynamicDatabase database, DataBag target,
                                   SysBizDataModelEntity sub,
                                   Map<String, String> columns, Map<Long, Map<String, Object>> dbById,
                                   Map<String, Object> row, int index, Long operatorId, String ip) {

        var table = schemaSupport.getTableName(sub);
        var subFields = schemaSupport.getModelFields(sub.getId());
        var builtins = BizDataSchemaSupport.builtinColumnsOf(sub.getModelType(), subFields);
        var encryptTypes = FieldEncryptor.encryptTypes(subFields);
        var rowId = Convert.toLong(row.get(Entity.Fields.id));
        var dbRow = rowId == null ? null : dbById.get(rowId);
        if (dbRow != null) {
            rowSupport.updateSubRow(client, database, table, dbRow, row, columns, encryptTypes, builtins, index,
                    LocalDateTime.now(), operatorId, ip);
            return rowId;
        }
        var mainDataId = Convert.toLong(target.mainRow().get(Entity.Fields.id));
        rowSupport.insertSubRow(client, database, table, row, columns, encryptTypes, builtins, mainDataId, index,
                schemaSupport.isCrossCompany(target.model()),
                Convert.toLong(target.mainRow().get(COMPANY_COLUMN)), LocalDateTime.now(), operatorId, ip);
        return null;
    
    }

    /**
         * 单个目标子表的映射行落盘：行ID命中现行行→只写映射列；新行→插入；库里未保留的行→删除
         *
         * @param client     查询客户端
         * @param target     目标数据包
         * @param subCode    子表模型code
         * @param columns    子表映射列类型表（字段key→字段类型）
         * @param operatorId 操作人
         * @param ip         操作人IP
         */
    void persistSubRows(EasyQueryClient client, DataBag target, String subCode,
                                Map<String, String> columns, Long operatorId, String ip) {

        var sub = BizDataSchemaSupport.subModelOf(target.subModels(), subCode);
        if (sub == null) {
            return;
        }
        var database = DynamicDatabase.from(DbUtils.getDbType(client));
        var mainDataId = Convert.toLong(target.mainRow().get(Entity.Fields.id));
        var dbById = BizDataMappingService.subRowsById(rowSupport.querySubRows(sub, mainDataId, client));
        var aligned = target.subRows().getOrDefault(subCode, List.of());
        //映射搬运的存量内容可能未净化（来源是库中旧数据），落盘前按子表字段标记统一收口
        var subFields = schemaSupport.getModelFields(sub.getId());
        var kept = new LinkedHashSet<Long>();
        for (int i = 0; i < aligned.size(); i++) {
            var row = aligned.get(i);
            ContentSanitizer.sanitizeRow(subFields, row);
            var rowId = persistAlignedRow(client, database, target, sub, columns, dbById, row, i, operatorId, ip);
            if (rowId != null) {
                kept.add(rowId);
            }
        }
        removeUnkeptRows(client, sub, mainDataId, dbById, kept, operatorId, ip);
    
    }

    /**
         * 落盘映射后的目标子表行（遍历映射涉及的子表；调用方保证子表行已对齐）
         *
         * @param client     查询客户端
         * @param target     目标数据包（子表行已对齐）
         * @param typeBySub  目标子表映射列类型表（子模型code→字段key→字段类型）
         * @param operatorId 操作人（系统链路显式传入）
         * @param ip         操作人IP
         */
    void persistMappedSubRows(EasyQueryClient client, DataBag target,
                                      Map<String, Map<String, String>> typeBySub, Long operatorId, String ip) {

        for (var entry : typeBySub.entrySet()) {
            persistSubRows(client, target, entry.getKey(), entry.getValue(), operatorId, ip);
        }
    
    }
}

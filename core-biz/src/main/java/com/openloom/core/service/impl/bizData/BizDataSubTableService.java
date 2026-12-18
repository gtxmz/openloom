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
 * {@code BizDataService} 拆分协作类：SubTable 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizDataSubTableService {

    @Inject
    private BizDataBillSupport billSupport;
    @Inject
    private BizDataFilterSupport filterSupport;
    @Inject
    private BizDataFormInitService formInitService;
    @Inject
    private BizDataMappingService mappingService;
    @Inject
    private BizDataRowSupport rowSupport;
    @Inject
    private BizDataSchemaSupport schemaSupport;
    @Inject
    private IBizModelService bizModelService;
    @Inject
    private BizModelMetaService modelMetaService;
    @Inject
    private EasyEntityQuery db;

    List<String> getSubModelKeys(Long mainModelId) {

        AssertUtils.notNull(mainModelId, "主表数据模型ID不能为空");
        return rowSupport.getSubModels(mainModelId).stream().map(SysBizDataModelEntity::getCode).toList();
    
    }

    /**
         * 分离提交数据中的子表明细（key=子表模型code），并按子表字段标记对行做写入净化
         *
         * @param subModels 子表模型列表
         * @param data      前端提交的数据
         * @return 子表明细；未提交明细的子表不出现
         */
    Map<String, List<Map<String, Object>>> splitSubData(List<SysBizDataModelEntity> subModels,
                                                                Map<String, Object> data) {

        var subData = new LinkedHashMap<String, List<Map<String, Object>>>();
        if (subModels.isEmpty() || data == null) {
            return subData;
        }
        var subCodes = rowSupport.getSubCodes(subModels);
        for (var entry : data.entrySet()) {
            if (!subCodes.contains(entry.getKey())) {
                continue;
            }
            var rows = asRowList(entry.getKey(), entry.getValue());
            if (rows != null) {
                subData.put(entry.getKey(), rows);
            }
        }
        //写入净化：按子表字段标记对提交行做白名单净化（与主表 filterMainData 同点，审计 diff 与落库同源）
        for (var sub : subModels) {
            var subRows = subData.get(sub.getCode());
            if (ListUtils.isEmpty(subRows)) {
                continue;
            }
            var subFields = schemaSupport.getModelFields(sub.getId());
            subRows.forEach(row -> ContentSanitizer.sanitizeRow(subFields, row));
        }
        return subData;
    
    }

    /**
         * 子表明细值转换为行列表
         *
         * @param subCode 子表模型code
         * @param value   前端提交的明细值（空串/空Map视同未提交）
         * @return 行列表；null 表示未提交明细（该子表不动）
         * @throws ArgumentException 值不是数组或行不是对象时抛出
         */
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> asRowList(String subCode, Object value) {

        if (value == null) {
            return null;
        }
        //空串/空Map：前端未填明细时可能落成默认空值而非[]，视同未提交
        if (value instanceof String s && s.isBlank() || value instanceof Map<?, ?> m && m.isEmpty()) {
            return null;
        }
        AssertUtils.isTrue(value instanceof List, "明细[" + subCode + "]的数据应为数组");
        var rows = new ArrayList<Map<String, Object>>(((List<?>) value).size());
        for (var item : (List<?>) value) {
            AssertUtils.isTrue(item instanceof Map, "明细[" + subCode + "]的行数据应为对象");
            rows.add((Map<String, Object>) item);
        }
        return rows;
    
    }

    /**
         * 逐个保存提交的子表明细（与主表写入同事务）
         *
         * @param subModels  子表模型列表
         * @param subData    子表明细（key=子表模型code）
         * @param mainModel  主表模型
         * @param mainDataId 主表数据ID
         */
    void saveAllSubRows(List<SysBizDataModelEntity> subModels, Map<String, List<Map<String, Object>>> subData,
                                SysBizDataModelEntity mainModel, Long mainDataId) {

        if (subData.isEmpty()) {
            return;
        }
        var subByCode = subModels.stream()
                .collect(Collectors.toMap(SysBizDataModelEntity::getCode, s -> s, (a, _) -> a));
        for (var entry : subData.entrySet()) {
            var sub = subByCode.get(entry.getKey());
            //子模型归属复核：getSubModels 只按 mainModelId 反查，运行期写入自身须确认子表确属本业务，防经子表 key 写他业务的表
            AssertUtils.isTrue(mainModel.getBusinessId() != null && mainModel.getBusinessId().equals(sub.getBusinessId())
                            && BizDesignFieldConstants.MODEL_TYPE_SUB.equals(sub.getModelType()),
                    "子表模型[" + sub.getName() + "]不属于本业务，禁止写入");
            //子模型不可为视图模型（视图模型只允许主表，此处兜底）：updateSubRow/insertSubRow/removeSubRow 均经本方法下发
            BizDataSchemaSupport.assertModelWritable(sub, "保存明细");
            saveSubRows(sub, mainModel, mainDataId, entry.getValue());
        }
    
    }

    /**
         * 保存一个子表的全量明细行：保留行 ID 的 upsert（命中现行行则改、未命中则插、库里多出来的逻辑删除）
         *
         * <p>此前是「整表逻辑删除 + 全量插入新 ID」，每次保存都换一批行 ID：行级字段权限没有稳定的授权对象，
         * 子表并发合并也没有可比的行标识，变更审计里没动过的行每次都显示为「删一行加一行」。
         * 前端本来就是整表提交，服务端按 id 对齐即可，这是解开上述能力的共同前提。</p>
         *
         * <p>库里多出来的行按子表是否有 deleted 字段行决定删除口径：有则逻辑删除（今天口径），
         * 无则物理删除（见 {@link #removeSubRow}）。</p>
         *
         * @param sub        子表模型
         * @param mainModel  主表模型
         * @param mainDataId 主表数据ID
         * @param rows       提交的全量明细行（数组下标即显示顺序）
         * @throws ArgumentException 一对一子表明细超过一行时抛出
         */
    void saveSubRows(SysBizDataModelEntity sub, SysBizDataModelEntity mainModel, Long mainDataId,
                             List<Map<String, Object>> rows) {

        saveSubRows(sub, mainModel, mainDataId, rows, LocalDateTime.now(), AuthSupport.getLoginId(), ContextUtils.getIp());
    
    }

    /**
         * 保存一个子表的全量明细行（审计列取值由调用方给定）：发起草稿审批通过建行时，
         * 新行的创建人/时间/IP 归属发起人与其草稿审计，而非当前审批人
         *
         * @param sub        子表模型
         * @param mainModel  主表模型
         * @param mainDataId 主表数据ID
         * @param rows       提交的全量明细行（数组下标即显示顺序）
         * @param now        新行创建时间
         * @param loginId    新行创建人
         * @param ip         新行创建人IP
         */
    void saveSubRows(SysBizDataModelEntity sub, SysBizDataModelEntity mainModel, Long mainDataId,
                             List<Map<String, Object>> rows, LocalDateTime now, Long loginId, String ip) {

        if (BizDesignFieldConstants.MODEL_RELATION_ONE_TO_ONE.equals(sub.getRelation())) {
            AssertUtils.isTrue(rows.size() <= 1, "子表[" + sub.getName() + "]为一对一关系，最多保留一行明细");
        }
        var client = DbUtils.getEasyQueryClientNotNull();
        var database = DynamicDatabase.from(DbUtils.getDbType(client));
        var existing = rowSupport.querySubRows(sub, mainDataId, client);
        if (rows.isEmpty() && existing.isEmpty()) {
            return;
        }
        //行数据白名单：内置列/关联列/租户列由服务端管理，未知列忽略（明细行数据来自前端组件，可能携带内部字段）
        var fieldByColumn = new LinkedHashMap<String, String>();
        var subFields = schemaSupport.getModelFields(sub.getId());
        for (var f : subFields) {
            if (!BizDataSchemaSupport.builtinColumnKeys(sub.getModelType()).contains(f.getFieldKey())) {
                fieldByColumn.put(f.getFieldKey(), f.getType());
            }
        }
        var builtins = BizDataSchemaSupport.builtinColumnsOf(sub.getModelType(), subFields);
        var encryptTypes = FieldEncryptor.encryptTypes(subFields);
        var tableName = schemaSupport.getTableName(sub);
        boolean cross = schemaSupport.isCrossCompany(mainModel);
        var alignment = BizDataSubTableService.alignSubRows(existing, rows);
        var updates = new ArrayList<Map<String, Object>>(rows.size());
        var inserts = new ArrayList<Map<String, Object>>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            var input = rows.get(i);
            var old = alignment.matchedRows().get(i);
            if (old != null) {
                var updateData = rowSupport.buildSubRowUpdate(database, old, input, fieldByColumn, encryptTypes, builtins, i,
                        now, loginId, ip);
                if (updateData != null) {
                    updates.add(updateData);
                }
            } else {
                inserts.add(rowSupport.buildSubRowInsert(database, input, fieldByColumn, encryptTypes, builtins, mainDataId, i, cross,
                        cross && builtins.contains(COMPANY_COLUMN) ? AuthSupport.getCompIdNotNull() : null, now, loginId, ip));
            }
        }
        //逐行单条 SQL 改为集合下发：同 SET 列集合的更新行合并为 JDBC batch，插入同 SQL 行合并
        rowSupport.saveSubRowBatch(client, tableName, updates, inserts);
        rowSupport.removeSubRows(client, tableName, mainDataId, alignment.removalIds(), builtins, now, loginId, ip);
    
    }

    /**
         * 把提交的整表明细与库里的现行行按行 ID 对齐。
         *
         * <p>行 ID 走 {@link Convert#toLong} 而不是只认 Number：longAsString 让前端拿到的 ID 是字符串，
         * 原样提交回来，只按 Number 判定会把所有现行行都当成新行再插一遍。
         * 同一 ID 只认第一次出现：前端的「复制行」直接浅拷贝行对象，副本带着源行的 ID，
         * 不去重的话两次 UPDATE 打到同一行，复制出来的那行凭空消失。</p>
         *
         * @param existing  库里的现行明细行
         * @param submitted 提交的整表明细行
         * @return 对齐结果
         */
    static SubRowAlignment alignSubRows(List<Map<String, Object>> existing, List<Map<String, Object>> submitted) {

        var existingById = new LinkedHashMap<Long, Map<String, Object>>(existing.size());
        for (var old : existing) {
            var oldId = Convert.toLong(old.get(Entity.Fields.id));
            if (oldId != null) {
                existingById.put(oldId, old);
            }
        }
        var matchedRows = new ArrayList<Map<String, Object>>(submitted.size());
        var hit = new HashSet<Long>();
        for (var input : submitted) {
            var rowId = Convert.toLong(input.get(Entity.Fields.id));
            var old = rowId == null ? null : existingById.get(rowId);
            matchedRows.add(old != null && hit.add(rowId) ? old : null);
        }
        var removalIds = existingById.keySet().stream().filter(id -> !hit.contains(id)).toList();
        return new SubRowAlignment(matchedRows, removalIds);
    
    }

    /**
         * 算出一条明细行相对库里现行行需要 SET 的列（空 map 表示整行没动，调用方不发 UPDATE）。
         *
         * <p>三条规则都是从「整表删插」迁到 upsert 时才需要明确的语义：
         * 嵌套结构（OBJECT 字段的 {id,label} 形态）不落库，此时不能顺手把列冲成 NULL；
         * 空值必须显式写，因为 upsert 下「缺列」等于不动该列，不写用户就清不掉已填的单元格；
         * 归一化后等值的列不写，省掉无谓的 update_time 刷新与行锁。</p>
         *
         * @param old           库里的现行行
         * @param input         提交的行
         * @param fieldByColumn 子表字段白名单（fieldKey→字段类型）
         * @return 需要 SET 的列（key=列名，value 可为 null 表示清空）
         */
    static Map<String, Object> subRowChanges(Map<String, Object> old, Map<String, Object> input,
                                             Map<String, String> fieldByColumn) {

        var changes = new LinkedHashMap<String, Object>();
        for (var entry : fieldByColumn.entrySet()) {
            var col = entry.getKey();
            var type = entry.getValue();
            var raw = input.get(col);
            if (BizDataSchemaSupport.isNestedValue(raw) && !BizDesignFieldConstants.isArrayType(type)) {
                continue;
            }
            var value = BizDataRowSupport.normalizeSubValue(type, raw);
            if (Objects.equals(BizValueKeys.normalizedKey(type, old.get(col)), BizValueKeys.normalizedKey(type, value))) {
                continue;
            }
            changes.put(col, value);
        }
        return changes;
    
    }

    /**
         * 主表提交数据按字段类型归一：仅处理字段白名单内的列（服务端列不在白名单）；
         * 调用点置于提交前脚本之后，使脚本回填的空串同样归 null；
         * 归一后按字段类型与方言物理列类型转换成匹配的 Java 值（日期串/数字串/布尔串不再原样交给驱动）。
         *
         * @param data          待落库数据（原地修改）
         * @param fieldByColumn 主表字段白名单（fieldKey→字段元数据）
         * @param database      目标数据源方言（时间类物理列形态随方言不同）
         */
    static void normalizeMainData(Map<String, Object> data,
                                          Map<String, SysBizDataModelFieldEntity> fieldByColumn,
                                          DynamicDatabase database) {

        for (var entry : fieldByColumn.entrySet()) {
            if (data.containsKey(entry.getKey())) {
                var field = entry.getValue();
                var normalized = BizDataRowSupport.normalizeMainValue(field.getType(), data.get(entry.getKey()));
                data.put(entry.getKey(), BizFieldValueConverter.toColumnValue(
                        BizFieldValueConverter.bindingOf(field.getType(), database), normalized, field.getName()));
            }
        }
    
    }

    /**
         * 回填主表行的子表明细（key=子表模型code；有 sort_no 列时按其升序、同序按 id 升序）
         *
         * @param mainModel 主表模型
         * @param row       主表数据行，原地回填
         */
    void fillSubRows(SysBizDataModelEntity mainModel, Map<String, Object> row) {

        var subModels = rowSupport.getSubModels(mainModel.getId());
        if (subModels.isEmpty()) {
            return;
        }
        boolean cross = schemaSupport.isCrossCompany(mainModel);
        var mainDataId = schemaSupport.toLong(row.get(Entity.Fields.id));
        var client = DbUtils.getEasyQueryClientNotNull();
        for (var sub : subModels) {
            var subFields = schemaSupport.getModelFields(sub.getId());
            var builtins = BizDataSchemaSupport.builtinColumnsOf(sub.getModelType(), subFields);
            var queryable = client.mapQueryable().asTable(schemaSupport.getTableName(sub)).where(w -> {
                WherePredicate<?> p = w.getWherePredicate(0);
                p.eq(SUB_MASTER_COLUMN, mainDataId);
                if (builtins.contains(Entity.Fields.deleted)) {
                    p.eq(Entity.Fields.deleted, false);
                }
                filterSupport.appendCompFilter(p, sub, cross, builtins);
            });
            if (builtins.contains(SUB_SORT_COLUMN)) {
                queryable = queryable.orderBy(o -> o.getOrderBy(0).column(SUB_SORT_COLUMN), true);
            }
            var rows = queryable.orderBy(o -> o.getOrderBy(0).column(Entity.Fields.id), true).toList();
            rows.forEach(BizDataRowSupport::normalizeRow);
            FieldEncryptor.decryptRows(subFields, rows);
            BizDataRowSupport.deserializeArrayRows(subFields, rows);
            row.put(sub.getCode(), rows);
        }
    
    }

    /**
         * 回填 OBJECT(other_module) 引用行的属性到主表行：对每个引用字段把行内非空 id 去重后
         * 按引用模型一次 in 查询（每引用字段 1 次，非每行 1 次），再以
         * {@code <OBJECT字段fieldKey>$<引用模型字段fieldKey>} 合成键写入引用行的属性值。
         * 只展开一层（不递归引用模型自己的 OBJECT 字段，防环、防载荷膨胀）；
         * hidden 字段跳过（与设计器字段树口径一致，兼作敏感属性屏蔽开关）；
         * 解析不到引用行不写键（前端显示空，不做兜底）；
         * 悬空引用（refModelId 指向的模型已删除）跳过并 warn，不让一个配错的字段炸掉整页读取。
         *
         * @param fields 模型字段列表（用于筛出 OBJECT other_module 引用字段）
         * @param rows   主表数据行列表，原地回填（详情单行与列表整页共用）
         */
    void fillObjectRefs(List<SysBizDataModelFieldEntity> fields, List<Map<String, Object>> rows) {

        if (ListUtils.isEmpty(rows)) {
            return;
        }
        var refFields = fields.stream()
                .filter(f -> BizDesignFieldConstants.FIELD_TYPE_OBJECT.equals(f.getType()))
                .filter(f -> BizDesignFieldConstants.OBJECT_SOURCE_OTHER_MODULE.equals(f.getObjectSource()))
                .filter(f -> f.getRefModelId() != null)
                .toList();
        if (refFields.isEmpty()) {
            return;
        }
        var client = DbUtils.getEasyQueryClientNotNull();
        for (var refField : refFields) {
            var refIds = rows.stream().map(row -> schemaSupport.toLong(row.get(refField.getFieldKey())))
                    .filter(Objects::nonNull).distinct().toList();
            if (refIds.isEmpty()) {
                continue;
            }
            var refModel = db.queryable(SysBizDataModelEntity.class).whereById(refField.getRefModelId()).firstOrNull();
            if (refModel == null) {
                log.warn("[bizData][悬空引用]字段[{}]引用模型[{}]不存在，跳过引用属性回填", refField.getFieldKey(), refField.getRefModelId());
                continue;
            }
            var refModelFields = schemaSupport.getModelFields(refModel.getId());
            var expandable = refModelFields.stream()
                    .filter(f -> !BizDesignFieldConstants.FIELD_TYPE_OBJECT.equals(f.getType()))
                    .filter(f -> !Boolean.TRUE.equals(f.getHidden()))
                    .toList();
            if (expandable.isEmpty()) {
                continue;
            }
            var refRows = filterSupport.scopedQueryable(refModel, BizDataSchemaSupport.builtinColumnsOf(refModel.getModelType(), refModelFields), client)
                    .where(w -> w.getWherePredicate(0).in(Entity.Fields.id, refIds))
                    .toList();
            var refRowById = new HashMap<Long, Map<String, Object>>(refRows.size());
            for (var refRow : refRows) {
                BizDataRowSupport.normalizeRow(refRow);
                var refId = schemaSupport.toLong(refRow.get(Entity.Fields.id));
                if (refId != null) {
                    refRowById.put(refId, refRow);
                }
            }
            FieldEncryptor.decryptRows(refModelFields, refRows);
            BizDataRowSupport.deserializeArrayRows(refModelFields, refRows);
            if (refRowById.isEmpty()) {
                continue;
            }
            for (var row : rows) {
                var refRow = refRowById.get(schemaSupport.toLong(row.get(refField.getFieldKey())));
                if (refRow == null) {
                    continue;
                }
                for (var attr : expandable) {
                    row.put(refField.getFieldKey() + BizDesignFieldConstants.REF_ATTR_SEPARATOR + attr.getFieldKey(),
                            refRow.get(attr.getFieldKey()));
                }
            }
        }
    
    }

    Long mainModelIdOf(Long businessId) {

        var model = formInitService.getMainModel(businessId);
        return model == null ? null : model.getId();
    
    }

    /**
         * 系统代创建子流程业务数据：子流程数据独立，仅在触发时点按输入映射从父数据取值落库。
         * <p>不跑业务脚本、不走字段权限（系统代创建属平台旁路）；单据号/审计/版本/租户列按 save 管线
         * 同一口径写入，审计创建人取子实例发起人而非登录态（系统线程触发时无登录上下文）。</p>
         *
         * @param dto 创建参数（子模型/工作流/标题/发起人/父侧定位/输入映射）
         * @return 保存结果（数据ID/单据号/流程关联记录ID）
         */
    BizDataSaveResult createChildData(BizChildDataCreateDTO dto) {

        var meta = modelMetaService.getMeta(dto.getChildModelId());
        AssertUtils.notNull(meta, "数据模型ID[" + dto.getChildModelId() + "]不存在");
        var model = meta.getModel();
        BizDataSchemaSupport.assertModelWritable(model, "创建子流程数据");
        AssertUtils.isTrue(BizDesignFieldConstants.MODEL_TYPE_MAIN.equals(model.getModelType()),
                "子流程数据模型必须为主表模型");
        var business = bizModelService.getBusinessById(model.getBusinessId());
        AssertUtils.isTrue(business != null && Boolean.TRUE.equals(business.getEnable()),
                "业务不存在或已停用，无法创建子流程数据");
        var sourceMeta = modelMetaService.getMeta(dto.getSourceModelId());
        AssertUtils.notNull(sourceMeta, "数据模型ID[" + dto.getSourceModelId() + "]不存在");
        var sourceModel = sourceMeta.getModel();
        var subModels = meta.getSubModels();
        var mapping = mappingService.checkMapping(dto.getInputMapping(), model, subModels, sourceModel, sourceMeta.getSubModels());
        //读父数据包：父行 + 输入映射涉及的父侧子表行
        var source = rowSupport.readDataBag(sourceModel, dto.getSourceDataId(), BizDataRowSupport.subCodesOf(mapping.values()));
        AssertUtils.notNull(source.mainRow(), "父流程业务数据不存在，无法创建子流程数据");
        var fields = meta.getFields();
        var builtins = BizDataSchemaSupport.builtinColumnsOf(model.getModelType(), fields);
        var row = new LinkedHashMap<String, Object>();
        var dataId = IdUtils.getId();
        row.put(Entity.Fields.id, dataId);
        var billNoField = fields.stream().filter(f -> "BILL_NO".equals(f.getType())).findFirst().orElse(null);
        String billNo = null;
        if (billNoField != null) {
            billNo = billSupport.generateBillNo(business);
            row.put(billNoField.getFieldKey(), billNo);
        }
        //内置列按字段行存在性写入（无该字段行 = 无物理列，写入会报列不存在）
        if (builtins.contains(columnName(Entity.Fields.createTime))) {
            row.put(columnName(Entity.Fields.createTime), LocalDateTime.now());
        }
        if (builtins.contains(columnName(Entity.Fields.createBy))) {
            row.put(columnName(Entity.Fields.createBy), dto.getInitiatorId());
        }
        if (builtins.contains(columnName(Entity.Fields.createIp))) {
            row.put(columnName(Entity.Fields.createIp), ContextUtils.getIp());
        }
        if (builtins.contains(Entity.Fields.deleted)) {
            row.put(Entity.Fields.deleted, false);
        }
        if (builtins.contains(IBizDataService.VERSION_COLUMN)) {
            row.put(IBizDataService.VERSION_COLUMN, 0L);
        }
        if (dto.getCompId() != null && builtins.contains(COMPANY_COLUMN)) {
            row.put(COMPANY_COLUMN, dto.getCompId());
        } else if (schemaSupport.isCrossCompany(model) && builtins.contains(COMPANY_COLUMN)) {
            log.warn("[bizData][子流程]租户/公司隔离子数据创建缺少租户取值: modelId={}, sourceDataId={}",
                    model.getId(), dto.getSourceDataId());
        }
        var target = new DataBag(model, row, subModels, new LinkedHashMap<>());
        mappingService.applyMapping(source, target, mapping);
        var client = DbUtils.getEasyQueryClientNotNull();
        var database = DynamicDatabase.from(DbUtils.getDbType(client));
        var targetColumns = BizDataSchemaSupport.mainFieldColumns(fields);
        //映射值是源库原样值：落盘前按目标字段类型与方言转换（数组先序列化，时间串转时间对象/规范串）
        BizDataSubTableService.normalizeMainData(row, targetColumns, database);
        //系统代创建：物化计算字段按服务端规则重算（无试算差异确认）
        billSupport.applyCalcOnWrite(model.getId(), dataId, BizQueryConstants.STAGE_IMPORT, row, targetColumns, database,
                null, null);
        //映射搬运的存量内容可能未净化（来源是库中旧数据），落盘前按字段标记统一收口
        ContentSanitizer.sanitizeRow(fields, row);
        //加密列在落库前加密就地覆盖：系统代创建不跑保存后脚本，无明文副本需求
        FieldEncryptor.encryptRow(fields, row);
        if (client.mapInsertable(row).asTable(schemaSupport.getTableName(model)).executeRows() == 0) {
            throw new InsertException();
        }
        mappingService.persistMappedSubRows(client, target, mappingService.mappedTypes(subModels, mapping), dto.getInitiatorId(), ContextUtils.getIp());
        var startFlow = new BizDataStartFlow();
        startFlow.setWorkflowId(dto.getChildWorkflowId());
        startFlow.setTitle(dto.getTitle());
        var relId = billSupport.insertFlowRel(model, startFlow, dataId);
        var result = new BizDataSaveResult();
        result.setId(dataId);
        result.setBillNo(billNo);
        result.setFlowRelId(relId);
        return result;
    
    }

    /**
         * 批量拆分：来源数据的子表明细行逐行拆为目标模型主数据（来源流程审批通过后的系统代创建）。
         * <p>单据号/审计/版本/租户列按系统口径写入（审计创建人取来源实例发起人，系统线程触发时无登录上下文），
         * 不跑业务脚本、不走字段权限；每行同事务落流程关联记录（instanceId=来源实例、state=来源实例终态值），
         * 供列表流程状态回填与来源溯源。同一实例对同一目标模型重复触发时按关联记录判定幂等跳过。</p>
         *
         * @param rule       拆分规则（来源模型/来源子表code/目标模型/字段映射JSON）
         * @param srcDataId  来源业务数据ID（申请单主数据）
         * @param instanceId 来源流程实例ID（关联记录回填与幂等判定用）
         * @return 新建目标数据ID列表；已拆分过或来源子表无行时返回空列表
         */
    List<Long> splitBatchData(SysBizBatchRuleEntity rule, Long srcDataId, Long instanceId) {

        var targetModel = schemaSupport.getModel(rule.getTargetModelId());
        BizDataSchemaSupport.assertModelWritable(targetModel, "批量拆分");
        AssertUtils.isTrue(BizDesignFieldConstants.MODEL_TYPE_MAIN.equals(targetModel.getModelType()),
                "批量拆分目标模型必须为主表模型");
        var business = bizModelService.getBusinessById(targetModel.getBusinessId());
        AssertUtils.isTrue(business != null && Boolean.TRUE.equals(business.getEnable()),
                "业务不存在或已停用，无法批量拆分");
        //幂等：同一来源实例对同一目标模型的拆分只执行一次（拆分发生于实例终态之后，关联行不会再有节点回写干扰判定）
        var exists = db.queryable(SysBizFlowRelEntity.class)
                .where(r -> r.instanceId().eq(instanceId))
                .where(r -> r.modelId().eq(targetModel.getId()))
                .firstOrNull();
        if (exists != null) {
            return List.of();
        }
        //来源实例：拆分行的关联记录引用来源流程（workflowId/版本/标题/发起人/租户）
        var instance = db.queryable(SysFlowInstanceEntity.class).whereById(instanceId).firstOrNull();
        AssertUtils.notNull(instance, "来源流程实例不存在，无法批量拆分");
        var srcModel = schemaSupport.getModel(rule.getSrcModelId());
        var sub = rowSupport.getSubModels(srcModel.getId()).stream()
                .filter(s -> s.getCode().equals(rule.getSrcSubCode()))
                .findFirst().orElse(null);
        AssertUtils.notNull(sub, "来源子表[" + rule.getSrcSubCode() + "]不存在或不属于来源模型");
        var client = DbUtils.getEasyQueryClientNotNull();
        var database = DynamicDatabase.from(DbUtils.getDbType(client));
        var srcRows = rowSupport.querySubRows(sub, srcDataId, client);
        if (srcRows.isEmpty()) {
            return List.of();
        }
        //映射校验：目标列须在目标主表字段白名单内（内置列/租户列由系统管理不接受映射），源列须在来源子表字段白名单内
        var mapping = BizDataSubTableService.parseBatchMapping(rule.getFieldMapping());
        var targetFieldByColumn = BizDataSchemaSupport.mainFieldColumns(schemaSupport.getModelFields(targetModel.getId()));
        var srcFieldByColumn = BizDataSchemaSupport.mainFieldColumns(schemaSupport.getModelFields(sub.getId()));
        for (var entry : mapping.entrySet()) {
            AssertUtils.isTrue(targetFieldByColumn.containsKey(entry.getKey()),
                    "字段映射目标列[" + entry.getKey() + "]不在目标模型字段内");
            AssertUtils.isTrue(srcFieldByColumn.containsKey(entry.getValue()),
                    "字段映射来源列[" + entry.getValue() + "]不在来源子表字段内");
        }
        var targetFields = schemaSupport.getModelFields(targetModel.getId());
        var builtins = BizDataSchemaSupport.builtinColumnsOf(targetModel.getModelType(), targetFields);
        var tableName = schemaSupport.getTableName(targetModel);
        var billNoField = targetFields.stream().filter(f -> "BILL_NO".equals(f.getType())).findFirst().orElse(null);
        boolean cross = schemaSupport.isCrossCompany(targetModel);
        var newIds = new ArrayList<Long>(srcRows.size());
        //单据号整段预取：一次读计数器 + 一次 CAS 预留，不再逐行一读一写
        var billNos = billNoField == null ? null : billSupport.generateBillNos(business, srcRows.size());
        var rows = new ArrayList<Map<String, Object>>(srcRows.size());
        var rels = new ArrayList<SysBizFlowRelEntity>(srcRows.size());
        var createTime = LocalDateTime.now();
        var createIp = ContextUtils.getIp();
        for (int index = 0; index < srcRows.size(); index++) {
            var srcRow = srcRows.get(index);
            var row = new LinkedHashMap<String, Object>();
            var dataId = IdUtils.getId();
            row.put(Entity.Fields.id, dataId);
            if (billNoField != null) {
                row.put(billNoField.getFieldKey(), billNos.get(index));
            }
            //内置列按字段行存在性写入（无该字段行 = 无物理列，写入会报列不存在）
            if (builtins.contains(columnName(Entity.Fields.createTime))) {
                row.put(columnName(Entity.Fields.createTime), createTime);
            }
            if (builtins.contains(columnName(Entity.Fields.createBy))) {
                row.put(columnName(Entity.Fields.createBy), instance.getInitiatorId());
            }
            if (builtins.contains(columnName(Entity.Fields.createIp))) {
                row.put(columnName(Entity.Fields.createIp), createIp);
            }
            if (builtins.contains(Entity.Fields.deleted)) {
                row.put(Entity.Fields.deleted, false);
            }
            if (builtins.contains(IBizDataService.VERSION_COLUMN)) {
                row.put(IBizDataService.VERSION_COLUMN, 0L);
            }
            if (cross && builtins.contains(COMPANY_COLUMN) && instance.getCompId() != null) {
                row.put(COMPANY_COLUMN, instance.getCompId());
            }
            for (var entry : mapping.entrySet()) {
                row.put(entry.getKey(), srcRow.get(entry.getValue()));
            }
            //映射值是源库原样值：落盘前按目标字段类型与方言转换
            BizDataSubTableService.normalizeMainData(row, targetFieldByColumn, database);
            //系统代创建：物化计算字段按目标模型规则重算（无试算差异确认）
            billSupport.applyCalcOnWrite(targetModel.getId(), dataId, BizQueryConstants.STAGE_IMPORT, row, targetFieldByColumn,
                    database, null, null);
            //映射搬运的存量内容可能未净化（来源是库中旧数据），落盘前按目标字段标记统一收口
            ContentSanitizer.sanitizeRow(targetFields, row);
            //加密列在落库前加密就地覆盖：系统代创建不跑保存后脚本，无明文副本需求
            FieldEncryptor.encryptRow(targetFields, row);
            rows.add(row);
            rels.add(buildBatchRel(targetModel, dataId, instance));
            newIds.add(dataId);
        }
        if (!rows.isEmpty()) {
            //主体行与关联行各一次集合插入（同构行由 easy-query 合并为 JDBC batch）
            if (client.mapInsertable(rows).asTable(tableName).executeRows() == 0) {
                throw new InsertException();
            }
            if (db.insertable(rels).executeRows() == 0) {
                throw new InsertException();
            }
        }
        log.info("[bizData][批量拆分]实例[{}]按规则[{}]生成[{}]条数据：modelId={}",
                instanceId, rule.getId(), newIds.size(), targetModel.getId());
        return newIds;
    
    }

    /**
         * 解析批量拆分字段映射（JSON对象：目标主表列名→来源子表列名），配置非法直接报错不静默丢映射
         *
         * @param json 映射JSON文本
         * @return 目标列名→来源列名（保持配置顺序）
         */
    static Map<String, String> parseBatchMapping(String json) {

        AssertUtils.isTrue(StringUtils.isNotEmpty(json), "批量拆分字段映射不能为空");
        AssertUtils.isTrue(JsonUtils.isEffective(json), "批量拆分字段映射不是合法的JSON");
        Map<String, Object> raw = JsonUtils.deserialize(json, Map.class);
        AssertUtils.notNull(raw, "批量拆分字段映射必须是JSON对象");
        var mapping = new LinkedHashMap<String, String>();
        raw.forEach((k, v) -> mapping.put(String.valueOf(k), String.valueOf(v)));
        return mapping;
    
    }

    /**
         * 落拆分数据的流程关联记录：workflowId/版本引用来源实例（供溯源与详情反查），
         * instanceId 指向来源实例、state 直接写实例当前值（拆分仅在终态后触发）——拆分行不在实例活跃集合，
         * 没有后续节点回写，必须一次写全避免状态滞留；标题写入 currentNodeName 列（列表反查回填流程标题用）
         *
         * @param model    目标主表模型
         * @param dataId   新建目标数据ID
         * @param instance 来源流程实例
         */
    SysBizFlowRelEntity buildBatchRel(SysBizDataModelEntity model, Long dataId, SysFlowInstanceEntity instance) {

        var rel = new SysBizFlowRelEntity();
        rel.setBusinessId(model.getBusinessId());
        rel.setModelId(model.getId());
        rel.setDataId(dataId);
        rel.setWorkflowId(instance.getWorkflowId());
        rel.setWorkflowVersion(instance.getWorkflowVersion());
        rel.setState(instance.getState());
        rel.setCurrentNodeName(instance.getTitle());
        rel.setInstanceId(instance.getId());
        return rel;
    
    }
}

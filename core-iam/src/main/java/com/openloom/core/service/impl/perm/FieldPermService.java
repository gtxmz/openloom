package com.openloom.core.service.impl.perm;

import com.openloom.common.exception.FieldPermException;
import com.openloom.common.utils.Convert;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizData.BizValueKeys;
import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldDTO;
import com.openloom.core.domain.flow.FieldPermEvaluator;
import com.openloom.core.domain.flow.definition.FlowNodeProps.FieldPerm;
import com.openloom.core.service.bizData.IBizDataService;
import com.openloom.core.service.bizDesign.IBizDesignService;
import com.openloom.core.service.perm.IFieldPermService;
import com.openloom.core.service.perm.IPermService;
import com.openloom.core.service.impl.auth.AuthSupport;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import com.openloom.core.service.bizDesign.IBizModelMetaService;

/**
 * 人工/开始节点字段权限运行时实现
 * <p>求值语义全部委托 {@link FieldPermEvaluator}（前端 evaluate.ts 有一份语义相同的实现，
 * 共用 field-perm-cases.json 用例集）；本类负责准备上下文、角色集合、主表与子表字段类型表，
 * 并在提交时执行「隐藏/只读/明细行增删改/列权限/必填」校验与落库前裁剪。</p>
 */
@Slf4j
@Component
public class FieldPermService implements IFieldPermService {
    /**
     * 服务端管理列：主表的内置/审计/租户/单据号列与子表的关联/顺序/审计列，不参与字段权限判定
     */
    private static final Set<String> SERVER_COLUMNS = Set.copyOf(BizDesignFieldConstants.BASIC_FIELD_KEYS);
    /**
     * 子表整表键与列键的分隔符（与前端孪生）
     */
    private static final String SEPARATOR = BizDesignFieldConstants.REF_ATTR_SEPARATOR;

    @Inject
    private IBizDataService bizDataService;
    @Inject
    private IBizDesignService bizDesignService;
    @Inject
    private IBizModelMetaService modelMetaService;
    @Inject
    private IPermService permService;

    @Override
    public List<String> resolveEditableFields(FieldPerm fieldPerm, Long modelId, Map<String, Object> ctx,
                                              Collection<String> fieldKeys, Collection<String> roleCodes) {
        return new ArrayList<>(FieldPermEvaluator.resolveEditable(fieldPerm, fieldKeys, ctx,
                loadMeta(modelId).main().types(), roleCodes));
    }

    @Override
    public Set<String> resolveUneditableFields(FieldPerm fieldPerm, Long modelId, Long dataId, Long instanceId,
                                               Map<String, Object> data) {
        if (fieldPerm == null) {
            return Set.of();
        }
        var meta = loadMeta(modelId);
        var baseline = loadBaseline(modelId, dataId, instanceId);
        //求值上下文与越权校验同口径：基准行 merge 本次提交，保证「前端判可写、后端判只读」不撕裂
        var ctx = new LinkedHashMap<String, Object>();
        if (baseline != null) {
            ctx.putAll(baseline);
        }
        if (data != null) {
            ctx.putAll(data);
        }
        var roleCodes = currentRoleCodes();
        var result = new HashSet<String>();
        for (var key : meta.main().types().keySet()) {
            if (isUneditable(FieldPermEvaluator.resolveField(fieldPerm, key, ctx, meta.main().types(), roleCodes))) {
                result.add(key);
            }
        }
        for (var sub : meta.subs().values()) {
            for (var key : sub.fields().types().keySet()) {
                var perm = FieldPermEvaluator.resolveColumnPerm(fieldPerm, sub.code(), key, ctx,
                        sub.fields().types(), roleCodes);
                if (isUneditable(perm)) {
                    result.add(sub.code() + SEPARATOR + key);
                }
            }
        }
        return result;
    }

    /**
     * 隐藏/只读视为「用户不可填写」
     *
     * @param perm 字段或列权限
     * @return true=不可填写
     */
    private static boolean isUneditable(String perm) {
        return FieldPermEvaluator.PERM_HIDDEN.equals(perm) || FieldPermEvaluator.PERM_READONLY.equals(perm);
    }

    @Override
    public void validate(FieldPerm fieldPerm, Long modelId, Long dataId, Long instanceId,
                         Map<String, Object> data, boolean validateRequired) {
        if (fieldPerm == null) {
            return;
        }
        var meta = loadMeta(modelId);
        var baseline = loadBaseline(modelId, dataId, instanceId);
        var violations = new ArrayList<String>();
        collectViolations(fieldPerm, meta, baseline, data, validateRequired, currentRoleCodes(), violations);
        throwIfAny(modelId, dataId, instanceId, violations);
    }

    @Override
    public Map<String, Object> validateAndFilter(FieldPerm fieldPerm, Long modelId, Long dataId, Long instanceId,
                                                 Map<String, Object> data, boolean validateRequired) {
        if (fieldPerm == null) {
            return data;
        }
        var meta = loadMeta(modelId);
        var baseline = loadBaseline(modelId, dataId, instanceId);
        var roleCodes = currentRoleCodes();
        var violations = new ArrayList<String>();
        collectViolations(fieldPerm, meta, baseline, data, validateRequired, roleCodes, violations);
        throwIfAny(modelId, dataId, instanceId, violations);
        if (data == null || data.isEmpty()) {
            return new LinkedHashMap<>();
        }
        return filter(fieldPerm, meta, baseline, data, roleCodes);
    }

    /**
     * 聚合当前提交的全部违规项（隐藏/只读/明细行增删改/列权限/必填）
     *
     * @param fieldPerm        节点字段权限配置（非 null）
     * @param meta             主表与子表字段元信息
     * @param baseline         校验基准行（可为 null：首次发起）
     * @param data             提交数据（可为 null：空载荷仍执行必填校验）
     * @param validateRequired 是否校验必填
     * @param roleCodes          当前用户角色编码集合
     * @param violations       违规文案收集器
     */
    private void collectViolations(FieldPerm fieldPerm, ModelContext meta, Map<String, Object> baseline,
                                   Map<String, Object> data, boolean validateRequired, Collection<String> roleCodes,
                                   List<String> violations) {
        var payload = data == null ? Map.<String, Object>of() : data;
        //求值上下文 = 基准行 merge 本次提交数据：与前端实时求值口径一致（前端看到的是首屏行叠加用户改动），
        //不 merge 会出现「前端按新值判可编辑、后端按旧值判只读」的撕裂
        var ctx = new LinkedHashMap<String, Object>();
        if (baseline != null) {
            ctx.putAll(baseline);
        }
        ctx.putAll(payload);
        validateMain(fieldPerm, meta.main(), baseline, payload, ctx, roleCodes, validateRequired, violations);
        for (var sub : meta.subs().values()) {
            validateSub(fieldPerm, sub, meta.main(), baseline, payload, ctx, roleCodes, validateRequired, violations);
        }
    }

    /**
     * 主表校验：隐藏字段出现即违规、只读字段值变化违规（首次发起无基准，出现即违规）、必填缺失
     *
     * @param fieldPerm        字段权限配置
     * @param main             主表字段元信息
     * @param baseline         基准行，可为 null
     * @param payload          提交数据
     * @param ctx              求值上下文
     * @param roleCodes          当前用户角色编码集合
     * @param validateRequired 是否校验必填
     * @param violations       违规文案收集器
     */
    private void validateMain(FieldPerm fieldPerm, FieldMeta main, Map<String, Object> baseline,
                              Map<String, Object> payload, Map<String, Object> ctx, Collection<String> roleCodes,
                              boolean validateRequired, List<String> violations) {
        var types = main.types();
        for (var entry : payload.entrySet()) {
            var key = entry.getKey();
            var type = types.get(key);
            if (type == null || SERVER_COLUMNS.contains(key) || main.derivedKeys().contains(key)) {
                continue;
            }
            var perm = FieldPermEvaluator.resolveField(fieldPerm, key, ctx, types, roleCodes);
            if (FieldPermEvaluator.PERM_HIDDEN.equals(perm)) {
                violations.add("字段[" + nameOf(main, key) + "]已隐藏，不能提交");
            } else if (FieldPermEvaluator.PERM_READONLY.equals(perm)) {
                //基准行存在且值未变放行；无基准（首次发起）时出现即越权
                var unchanged = baseline != null && baseline.containsKey(key)
                        && !changed(type, baseline.get(key), entry.getValue());
                if (!unchanged) {
                    violations.add("字段[" + nameOf(main, key) + "]为只读，不能修改");
                }
            }
        }
        if (!validateRequired) {
            return;
        }
        for (var entry : types.entrySet()) {
            var key = entry.getKey();
            if (SERVER_COLUMNS.contains(key) || main.derivedKeys().contains(key)) {
                continue;
            }
            if (!FieldPermEvaluator.PERM_REQUIRED.equals(
                    FieldPermEvaluator.resolveField(fieldPerm, key, ctx, types, roleCodes))) {
                continue;
            }
            var value = payload.containsKey(key) ? payload.get(key) : (baseline == null ? null : baseline.get(key));
            if (isEmptyValue(entry.getValue(), value)) {
                violations.add("字段[" + nameOf(main, key) + "]必填");
            }
        }
    }

    /**
     * 子表校验：整表隐藏、按行 ID 与基准行 diff 判定新增/编辑/删除越权，列隐藏/只读，整表与列必填
     *
     * @param fieldPerm        字段权限配置
     * @param sub              子表元信息
     * @param main             主表字段元信息（条件求值字段类型表）
     * @param baseline         基准行，可为 null
     * @param payload          提交数据
     * @param ctx              求值上下文
     * @param roleCodes          当前用户角色编码集合
     * @param validateRequired 是否校验必填
     * @param violations       违规文案收集器
     */
    private void validateSub(FieldPerm fieldPerm, SubMeta sub, FieldMeta main, Map<String, Object> baseline,
                             Map<String, Object> payload, Map<String, Object> ctx, Collection<String> roleCodes,
                             boolean validateRequired, List<String> violations) {
        var submitted = payload.containsKey(sub.code()) ? asRowList(payload.get(sub.code())) : null;
        var baseRows = asRowList(baseline == null ? null : baseline.get(sub.code()));
        var types = main.types();
        var tablePerm = FieldPermEvaluator.resolveField(fieldPerm, sub.code(), ctx, types, roleCodes);
        var tableLabel = "明细表[" + sub.name() + "]";
        var baseById = indexRows(baseRows);
        if (submitted != null) {
            if (FieldPermEvaluator.PERM_HIDDEN.equals(tablePerm)) {
                violations.add(tableLabel + "已隐藏，不能提交");
                return;
            }
            var rowPerm = FieldPermEvaluator.resolveRowPerm(fieldPerm, sub.code(), ctx, types, roleCodes);
            var seen = new HashSet<Long>();
            for (var row : submitted) {
                var rowId = Convert.toLong(row.get("id"));
                Map<String, Object> old = null;
                if (rowId != null && seen.add(rowId)) {
                    old = baseById.get(rowId);
                }
                var existing = old != null;
                if (existing) {
                    if (!rowPerm.update() && changedRow(sub.fields(), old, row)) {
                        violations.add(tableLabel + "不允许编辑已有行");
                    }
                } else if (!rowPerm.create()) {
                    violations.add(tableLabel + "不允许新增行");
                }
                validateSubColumns(fieldPerm, sub, main, ctx, roleCodes, row, old, existing, tableLabel, violations);
            }
            if (!rowPerm.delete()) {
                for (var oldId : baseById.keySet()) {
                    if (!seen.contains(oldId)) {
                        violations.add(tableLabel + "不允许删除行");
                        break;
                    }
                }
            }
        }
        if (!validateRequired || FieldPermEvaluator.PERM_HIDDEN.equals(tablePerm)) {
            return;
        }
        //未提交明细时以基准行为最终数据（未改动的子表也要满足节点必填口径）
        var finalRows = submitted != null ? submitted : (baseRows == null ? List.<Map<String, Object>>of() : baseRows);
        var rowPerm = FieldPermEvaluator.resolveRowPerm(fieldPerm, sub.code(), ctx, types, roleCodes);
        if (FieldPermEvaluator.PERM_REQUIRED.equals(tablePerm)
                && finalRows.stream().noneMatch(row -> !Boolean.TRUE.equals(row.get("deleted")))) {
            violations.add(tableLabel + "至少需要一行明细");
        }
        var finalBaseById = indexRows(baseRows);
        var seen = new HashSet<Long>();
        for (int i = 0; i < finalRows.size(); i++) {
            var row = finalRows.get(i);
            var rowId = Convert.toLong(row.get("id"));
            var existing = rowId != null && seen.add(rowId) && finalBaseById.containsKey(rowId);
            //锁定行无法填写，必填不生效（与前端「锁定行 REQUIRED 不标记」同口径，避免死锁提交）
            if (existing && !rowPerm.update()) {
                continue;
            }
            for (var entry : sub.fields().types().entrySet()) {
                var column = entry.getKey();
                if (SERVER_COLUMNS.contains(column) || sub.fields().derivedKeys().contains(column)) {
                    continue;
                }
                var columnPerm = FieldPermEvaluator.resolveColumnPerm(fieldPerm, sub.code(), column, ctx, types, roleCodes);
                if (!FieldPermEvaluator.PERM_REQUIRED.equals(columnPerm)) {
                    continue;
                }
                if (isEmptyValue(entry.getValue(), row.get(column))) {
                    violations.add(tableLabel + "第" + (i + 1) + "行[" + nameOf(sub.fields(), column) + "]必填");
                }
            }
        }
    }

    /**
     * 子表列校验：隐藏列出现即违规；只读列在已有行上值变化违规、在新行上带非空值违规
     *
     * @param fieldPerm  字段权限配置
     * @param sub        子表元信息
     * @param main       主表字段元信息
     * @param ctx        求值上下文
     * @param roleCodes    当前用户角色编码集合
     * @param row        提交行
     * @param old        命中的基准行（新行为 null）
     * @param existing   是否为已有行
     * @param tableLabel 明细表展示名
     * @param violations 违规文案收集器
     */
    private void validateSubColumns(FieldPerm fieldPerm, SubMeta sub, FieldMeta main, Map<String, Object> ctx,
                                    Collection<String> roleCodes, Map<String, Object> row, Map<String, Object> old,
                                    boolean existing, String tableLabel, List<String> violations) {
        var types = main.types();
        for (var entry : row.entrySet()) {
            var column = entry.getKey();
            var type = sub.fields().types().get(column);
            if (type == null || SERVER_COLUMNS.contains(column)) {
                continue;
            }
            var columnPerm = FieldPermEvaluator.resolveColumnPerm(fieldPerm, sub.code(), column, ctx, types, roleCodes);
            var columnLabel = tableLabel + "列[" + nameOf(sub.fields(), column) + "]";
            if (FieldPermEvaluator.PERM_HIDDEN.equals(columnPerm)) {
                violations.add(columnLabel + "已隐藏，不能提交");
            } else if (FieldPermEvaluator.PERM_READONLY.equals(columnPerm)) {
                var allowed = existing
                        ? !changed(type, old.get(column), entry.getValue())
                        : isEmptyValue(type, entry.getValue());
                if (!allowed) {
                    violations.add(columnLabel + "为只读，不能修改");
                }
            }
        }
    }

    /**
     * 按权限裁剪提交数据：主表只保留可写与派生字段；子表已有行在 update=false 时只保留服务端列，
     * 其余行只保留可写列（缺列=不动）
     *
     * @param fieldPerm 字段权限配置
     * @param meta      主表与子表字段元信息
     * @param baseline  基准行，可为 null
     * @param data      提交数据（非空）
     * @param roleCodes   当前用户角色编码集合
     * @return 过滤后的落库数据
     */
    private Map<String, Object> filter(FieldPerm fieldPerm, ModelContext meta, Map<String, Object> baseline,
                                       Map<String, Object> data, Collection<String> roleCodes) {
        var ctx = new LinkedHashMap<String, Object>();
        if (baseline != null) {
            ctx.putAll(baseline);
        }
        ctx.putAll(data);
        var filtered = new LinkedHashMap<String, Object>();
        var types = meta.main().types();
        for (var entry : data.entrySet()) {
            var key = entry.getKey();
            var sub = meta.subs().get(key);
            if (sub != null) {
                filtered.put(key, filterSubRows(fieldPerm, sub, meta.main(), baseline, entry.getValue(), ctx, roleCodes));
                continue;
            }
            var type = types.get(key);
            if (type == null || meta.main().derivedKeys().contains(key)
                    || FieldPermEvaluator.isWritable(FieldPermEvaluator.resolveField(fieldPerm, key, ctx, types, roleCodes))) {
                filtered.put(key, entry.getValue());
            }
        }
        return filtered;
    }

    /**
     * 裁剪子表明细行：服务端列恒保留；已保存行 update=false 时只保留服务端列；
     * 其余行保留可写列与派生列（隐藏/只读列丢弃，缺列=不动）
     *
     * @param fieldPerm 字段权限配置
     * @param sub       子表元信息
     * @param main      主表字段元信息
     * @param baseline  基准行，可为 null
     * @param value     提交的明细值
     * @param ctx       求值上下文
     * @param roleCodes   当前用户角色编码集合
     * @return 裁剪后的明细（值不是行数组时原样返回，交由写入链路按自身口径处理）
     */
    private Object filterSubRows(FieldPerm fieldPerm, SubMeta sub, FieldMeta main, Map<String, Object> baseline,
                                 Object value, Map<String, Object> ctx, Collection<String> roleCodes) {
        var rows = asRowList(value);
        if (rows == null) {
            return value;
        }
        var types = main.types();
        var tablePerm = FieldPermEvaluator.resolveField(fieldPerm, sub.code(), ctx, types, roleCodes);
        if (FieldPermEvaluator.PERM_HIDDEN.equals(tablePerm)) {
            return List.of();
        }
        var rowPerm = FieldPermEvaluator.resolveRowPerm(fieldPerm, sub.code(), ctx, types, roleCodes);
        var baseById = indexRows(asRowList(baseline == null ? null : baseline.get(sub.code())));
        var filteredRows = new ArrayList<Map<String, Object>>(rows.size());
        var seen = new HashSet<Long>();
        for (var row : rows) {
            var rowId = Convert.toLong(row.get("id"));
            //同一 ID 第二次出现按复制出的新行处理（与写入链路 alignSubRows 口径一致）
            var old = rowId != null && seen.add(rowId) ? baseById.get(rowId) : null;
            var result = new LinkedHashMap<String, Object>();
            for (var entry : row.entrySet()) {
                if (SERVER_COLUMNS.contains(entry.getKey())) {
                    result.put(entry.getKey(), entry.getValue());
                }
            }
            //已保存行整行锁定：除服务端列外一律不写
            if (old != null && !rowPerm.update()) {
                filteredRows.add(result);
                continue;
            }
            for (var entry : row.entrySet()) {
                var column = entry.getKey();
                if (SERVER_COLUMNS.contains(column)) {
                    continue;
                }
                var type = sub.fields().types().get(column);
                if (type == null || sub.fields().derivedKeys().contains(column)
                        || FieldPermEvaluator.isWritable(FieldPermEvaluator.resolveColumnPerm(
                        fieldPerm, sub.code(), column, ctx, types, roleCodes))) {
                    result.put(column, entry.getValue());
                }
            }
            filteredRows.add(result);
        }
        return filteredRows;
    }

    /**
     * 记录并抛出聚合违规：整单拒绝，不做静默裁剪（静默过滤会让用户「提交成功但改动没生效」）
     *
     * @param modelId    数据模型ID
     * @param dataId     业务数据ID
     * @param instanceId 流程实例ID
     * @param violations 违规文案
     * @throws FieldPermException 存在违规时抛出
     */
    private void throwIfAny(Long modelId, Long dataId, Long instanceId, List<String> violations) {
        if (violations.isEmpty()) {
            return;
        }
        log.warn("流程节点字段权限越权：modelId={}, dataId={}, instanceId={}, 违规={}",
                modelId, dataId, instanceId, violations);
        throw new FieldPermException("提交数据不符合当前节点字段权限："
                + String.join("；", violations) + "。请刷新页面后重试");
    }

    /**
     * 解析当前登录用户的角色编码集合（与工作流角色条件同一口径）；无登录上下文（内部调用）返回空集合=仅按基线求值
     *
     * @return 角色编码集合（不会为 null）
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
     * 加载校验基准行：任务渠道（instanceId 非空）取实例表单数据（编辑流程=暂存值）；
     * 发起/流程编辑渠道（instanceId 为空）取业务行；首次发起（dataId 为空）无基准
     *
     * @param modelId    数据模型ID
     * @param dataId     业务数据ID，可为 null
     * @param instanceId 流程实例ID，可为 null
     * @return 基准行；无基准时返回 null
     */
    private Map<String, Object> loadBaseline(Long modelId, Long dataId, Long instanceId) {
        if (modelId == null || dataId == null) {
            return null;
        }
        if (instanceId != null) {
            return bizDataService.readInstanceFormData(modelId, dataId, instanceId).data();
        }
        return bizDataService.readDataRow(modelId, dataId);
    }

    /**
     * 加载主表与子表字段元信息（模型元数据与字段列表均有缓存）
     *
     * @param modelId 数据模型ID
     * @return 字段元信息；模型不存在时返回空结构
     */
    private ModelContext loadMeta(Long modelId) {
        if (modelId == null) {
            return ModelContext.EMPTY;
        }
        var main = toFieldMeta(bizDesignService.getModelFieldList(modelId));
        var meta = modelMetaService.getMeta(modelId);
        if (meta == null || meta.getSubModels() == null) {
            return new ModelContext(main, Map.of());
        }
        var subs = new LinkedHashMap<String, SubMeta>();
        for (var sub : meta.getSubModels()) {
            subs.put(sub.getCode(), new SubMeta(sub.getCode(), sub.getName(),
                    toFieldMeta(bizDesignService.getModelFieldList(sub.getId()))));
        }
        return new ModelContext(main, subs);
    }

    /**
     * 字段列表转元信息（类型表/派生字段集合/中文名表）
     *
     * @param fields 字段列表
     * @return 字段元信息
     */
    private static FieldMeta toFieldMeta(List<SysBizDataModelFieldDTO> fields) {
        var types = new HashMap<String, String>(fields.size());
        var derivedKeys = new HashSet<String>();
        var names = new HashMap<String, String>(fields.size());
        for (var field : fields) {
            types.put(field.getFieldKey(), field.getType());
            names.put(field.getFieldKey(), field.getName());
            if (Boolean.TRUE.equals(field.getDerived()) || isCalcField(field)) {
                derivedKeys.add(field.getFieldKey());
            }
        }
        return new FieldMeta(types, derivedKeys, names);
    }

    /**
     * 是否为启用的字段计算（计算字段恒只读，值由服务端写入路径算出，豁免读写校验）
     *
     * @param field 字段
     * @return true=计算字段
     */
    private static boolean isCalcField(SysBizDataModelFieldDTO field) {
        return Boolean.TRUE.equals(field.getCalcEnabled()) && StringUtils.isNotEmpty(field.getCalcType());
    }

    /**
     * 子表明细值转行列表：null/空串/空Map 表示未提交；非数组或行不是对象时返回 null（交由写入链路报错）
     *
     * @param value 提交值
     * @return 行列表；null 表示未提交/非法形态
     */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> asRowList(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof String text && text.isBlank() || value instanceof Map<?, ?> map && map.isEmpty()) {
            return null;
        }
        if (!(value instanceof List<?> list)) {
            return null;
        }
        var rows = new ArrayList<Map<String, Object>>(list.size());
        for (var item : list) {
            if (!(item instanceof Map)) {
                return null;
            }
            rows.add((Map<String, Object>) item);
        }
        return rows;
    }

    /**
     * 按行 ID 建索引（同一 ID 只认第一次出现，与写入链路 alignSubRows 的去重口径一致）
     *
     * @param rows 行列表，可为 null
     * @return 行ID→行
     */
    private static Map<Long, Map<String, Object>> indexRows(List<Map<String, Object>> rows) {
        var index = new LinkedHashMap<Long, Map<String, Object>>();
        if (rows != null) {
            for (var row : rows) {
                var id = Convert.toLong(row.get("id"));
                if (id != null) {
                    index.putIfAbsent(id, row);
                }
            }
        }
        return index;
    }

    /**
     * 行内容是否变化：只比较提交行实际出现的列（缺列=不动），服务端列与未知列不参与
     *
     * @param fields 子表字段元信息
     * @param old    基准行
     * @param row    提交行
     * @return true 表示存在值变化
     */
    private static boolean changedRow(FieldMeta fields, Map<String, Object> old, Map<String, Object> row) {
        for (var entry : row.entrySet()) {
            var column = entry.getKey();
            if (SERVER_COLUMNS.contains(column)) {
                continue;
            }
            var type = fields.types().get(column);
            if (type == null) {
                continue;
            }
            if (changed(type, old.get(column), entry.getValue())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 值是否变化（归一化后比较，覆盖数值精度/日期格式/1与true/集合顺序等差异）
     *
     * @param type     字段类型
     * @param oldValue 基准值
     * @param newValue 提交值
     * @return true 表示值已变化
     */
    private static boolean changed(String type, Object oldValue, Object newValue) {
        return !Objects.equals(FieldPermEvaluator.normalizeForCompare(type, oldValue),
                FieldPermEvaluator.normalizeForCompare(type, newValue));
    }

    /**
     * 值是否为空（null/空白串/空集合/空数组文本均视为空）
     *
     * @param type  字段类型
     * @param value 列值
     * @return true 表示空
     */
    private static boolean isEmptyValue(String type, Object value) {
        return BizValueKeys.normalizedKey(type, value) == null;
    }

    /**
     * 字段展示名（无中文名时回退列名）
     *
     * @param fields 字段元信息
     * @param key    列名
     * @return 展示名
     */
    private static String nameOf(FieldMeta fields, String key) {
        return fields.names().getOrDefault(key, key);
    }

    /**
     * 主表字段元信息
     *
     * @param types       字段类型表（fieldKey → 数据模型字段类型）
     * @param derivedKeys 派生字段集合（值由前端联动脚本算出，豁免读写校验）
     * @param names       字段名表（fieldKey → 中文名）
     */
    private record FieldMeta(Map<String, String> types, Set<String> derivedKeys, Map<String, String> names) {
        private static final FieldMeta EMPTY = new FieldMeta(Map.of(), Set.of(), Map.of());
    }

    /**
     * 子表字段元信息
     *
     * @param code   子表模型code（提交键/整表权限键）
     * @param name   子表名称（提示文案）
     * @param fields 子表字段元信息
     */
    private record SubMeta(String code, String name, FieldMeta fields) {
    }

    /**
     * 一次校验使用的模型字段元信息
     *
     * @param main 主表字段元信息
     * @param subs 子表code→子表元信息
     */
    private record ModelContext(FieldMeta main, Map<String, SubMeta> subs) {
        private static final ModelContext EMPTY = new ModelContext(FieldMeta.EMPTY, Map.of());
    }
}

package com.openloom.core.service.impl.bizData;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizData.BizValueKeys;
import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import com.openloom.core.domain.bizDesign.SysBizDataModelEntity;
import com.openloom.core.service.impl.bizDesign.BizModelMetaService;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 数据模型必填字段校验（用户写入通道）
 * <p>校验来源是模型字段行的 required 配置，与流程节点的字段权限 REQUIRED 是两套独立配置：
 * 前者是业务数据的硬约束（建表时落 NOT NULL），后者是节点级的填写要求。
 * 只在用户提交类通道调用（新增提交、编辑提交、审批通过落库、任务同意/重提），
 * 草稿保存/暂存与脚本、导入等系统代写通道不调用。</p>
 *
 * <p>排除系统列（{@link BizDesignFieldConstants#BASIC_FIELD_KEYS}，含单据号，由系统生成）；
 * 当前用户在节点字段权限下为隐藏/只读的字段由调用方传入 {@code uneditableFields} 跳过并告警：
 * 用户无法填写时强拦会造成流程死锁，物理 NOT NULL 仍是最后防线。</p>
 *
 * <p>空值口径复用 {@link BizValueKeys#normalizedKey(String, Object)}：null、空白串与空集合均视为未填，
 * 数值 0 与布尔 false 属于合法值。</p>
 */
@Slf4j
@Component
public class ModelRequiredValidator {
    @Inject
    private BizModelMetaService modelMetaService;

    /**
     * 校验主表与子表明细的模型必填字段
     *
     * @param modelId         主数据模型ID
     * @param mainData        主表数据（可为 null）
     * @param subData         子表明细（key=子模型 code），可为 null
     * @param uneditableFields 当前不可填写的字段键（主表 fieldKey 或 {@code 子模型code$列fieldKey}），可为 null
     * @throws ArgumentException 存在必填字段未填写时抛出（多条以「；」连接）
     */
    public void validate(Long modelId, Map<String, Object> mainData,
                         Map<String, List<Map<String, Object>>> subData,
                         Collection<String> uneditableFields) {
        if (modelId == null) {
            return;
        }
        var meta = modelMetaService.getMeta(modelId);
        if (meta == null) {
            return;
        }
        var violations = new ArrayList<String>();
        collectMain(meta.getFields(), mainData, uneditableFields, violations);
        collectSubs(meta, subData, uneditableFields, violations);
        if (!violations.isEmpty()) {
            throw new ArgumentException(String.join("；", violations));
        }
    }

    /**
     * 校验表单形态数据（主表字段与子表明细同在一个 Map，key=子模型 code 的值为明细行列表）
     * <p>供任务同意/重提使用：提交数据已与库行合并为整行，按子模型 code 自动拆分主表与子表。</p>
     *
     * @param modelId          主数据模型ID
     * @param formData         表单数据（含子表明细），可为 null
     * @param uneditableFields 当前不可填写的字段键，可为 null
     * @throws ArgumentException 存在必填字段未填写时抛出
     */
    public void validateFormData(Long modelId, Map<String, Object> formData,
                                 Collection<String> uneditableFields) {
        if (modelId == null || formData == null) {
            return;
        }
        var meta = modelMetaService.getMeta(modelId);
        if (meta == null) {
            return;
        }
        var subModels = meta.getSubModels() == null ? List.<SysBizDataModelEntity>of() : meta.getSubModels();
        var main = new LinkedHashMap<String, Object>();
        var subs = new LinkedHashMap<String, List<Map<String, Object>>>();
        for (var entry : formData.entrySet()) {
            var subModel = findSubModel(subModels, entry.getKey());
            if (subModel == null || !(entry.getValue() instanceof List<?> list)) {
                main.put(entry.getKey(), entry.getValue());
                continue;
            }
            var rows = new ArrayList<Map<String, Object>>(list.size());
            for (var item : list) {
                if (item instanceof Map<?, ?> map) {
                    var row = new LinkedHashMap<String, Object>(map.size());
                    map.forEach((k, v) -> row.put(String.valueOf(k), v));
                    rows.add(row);
                }
            }
            subs.put(subModel.getCode(), rows);
        }
        var violations = new ArrayList<String>();
        collectMain(meta.getFields(), main, uneditableFields, violations);
        collectSubs(meta, subs, uneditableFields, violations);
        if (!violations.isEmpty()) {
            throw new ArgumentException(String.join("；", violations));
        }
    }

    /**
     * 按 code 匹配子模型
     *
     * @param subModels 子模型行
     * @param code      键
     * @return 匹配的子模型；无匹配返回 null
     */
    private static SysBizDataModelEntity findSubModel(List<SysBizDataModelEntity> subModels, String code) {
        for (SysBizDataModelEntity sub : subModels) {
            if (sub.getCode() != null && sub.getCode().equals(code)) {
                return sub;
            }
        }
        return null;
    }

    /**
     * 主表必填校验
     *
     * @param fields           主表字段行
     * @param data             主表数据，可为 null
     * @param uneditableFields 不可填写字段键，可为 null
     * @param violations       违规文案收集器
     */
    static void collectMain(List<SysBizDataModelFieldEntity> fields, Map<String, Object> data,
                            Collection<String> uneditableFields, List<String> violations) {
        if (fields == null) {
            return;
        }
        for (var field : fields) {
            if (!isRequired(field)) {
                continue;
            }
            var key = field.getFieldKey();
            if (uneditableFields != null && uneditableFields.contains(key)) {
                log.warn("[modelRequired]主表字段[{}]必填但当前用户不可填写（隐藏/只读），跳过校验", key);
                continue;
            }
            if (isBlank(field, data == null ? null : data.get(key))) {
                violations.add("「" + labelOf(field) + "」不能为空");
            }
        }
    }

    /**
     * 子表明细必填校验（逐行）
     *
     * @param meta             主模型聚合元数据（含子模型行）
     * @param subData          子表明细（key=子模型 code），可为 null
     * @param uneditableFields 不可填写字段键，可为 null
     * @param violations       违规文案收集器
     */
    private void collectSubs(com.openloom.core.domain.bizDesign.ModelMeta meta,
                             Map<String, List<Map<String, Object>>> subData,
                             Collection<String> uneditableFields, List<String> violations) {
        var subModels = meta.getSubModels();
        if (subData == null || subData.isEmpty() || subModels == null) {
            return;
        }
        for (SysBizDataModelEntity sub : subModels) {
            var rows = subData.get(sub.getCode());
            if (rows == null) {
                continue;
            }
            var subMeta = modelMetaService.getMeta(sub.getId());
            if (subMeta == null || subMeta.getFields() == null) {
                continue;
            }
            collectSubRows(sub, subMeta.getFields(), rows, uneditableFields, violations);
        }
    }

    /**
     * 子表明细逐行必填校验
     *
     * @param sub              子模型行（取 code 与展示名）
     * @param fields           子表字段行
     * @param rows             提交的明细行
     * @param uneditableFields 不可填写字段键，可为 null
     * @param violations       违规文案收集器
     */
    static void collectSubRows(SysBizDataModelEntity sub, List<SysBizDataModelFieldEntity> fields,
                               List<Map<String, Object>> rows, Collection<String> uneditableFields,
                               List<String> violations) {
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            if (row == null) {
                continue;
            }
            for (var field : fields) {
                if (!isRequired(field)) {
                    continue;
                }
                var composite = sub.getCode() + BizDesignFieldConstants.REF_ATTR_SEPARATOR + field.getFieldKey();
                if (uneditableFields != null && uneditableFields.contains(composite)) {
                    log.warn("[modelRequired]明细表[{}]列[{}]必填但当前用户不可填写（隐藏/只读），跳过校验",
                            sub.getCode(), field.getFieldKey());
                    continue;
                }
                if (isBlank(field, row.get(field.getFieldKey()))) {
                    violations.add("明细表「" + sub.getName() + "」第 " + (i + 1) + " 行「"
                            + labelOf(field) + "」不能为空");
                }
            }
        }
    }

    /**
     * 字段是否参与模型必填校验
     *
     * @param field 模型字段行
     * @return true=必填且非系统列
     */
    private static boolean isRequired(SysBizDataModelFieldEntity field) {
        if (!Boolean.TRUE.equals(field.getRequired())) {
            return false;
        }
        return !BizDesignFieldConstants.BASIC_FIELD_KEYS.contains(field.getFieldKey());
    }

    /**
     * 按字段类型归一后判空
     *
     * @param field 模型字段行
     * @param value 字段值
     * @return true=未填写
     */
    private static boolean isBlank(SysBizDataModelFieldEntity field, Object value) {
        return BizValueKeys.normalizedKey(field.getType(), value) == null;
    }

    /**
     * 字段展示名（名称缺失时回退字段键）
     *
     * @param field 模型字段行
     * @return 展示名
     */
    private static String labelOf(SysBizDataModelFieldEntity field) {
        return StringUtils.isNotEmpty(field.getName()) ? field.getName() : field.getFieldKey();
    }
}

package com.openloom.core.service.impl.bizDesign;

import com.openloom.common.constant.CacheKey;
import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;
import com.openloom.core.domain.bizDesign.ModelMeta;
import com.openloom.core.domain.bizDesign.SysBizDataModelEntity;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldDTO;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import com.openloom.core.service.bizDesign.IBizModelMetaService;
import com.openloom.core.utils.DbUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import com.openloom.common.annotation.Cache;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 模型元数据缓存服务：按模型ID/业务ID把「模型行+字段行+子模型行」聚合成一次读取并整体缓存，
 * 供引擎数据链（BizDataService 的列表/保存/发起/办理等）替代逐项裸查。
 *
 * <p>失效依赖设计侧既有体系：模型行/字段行的写入者收敛在设计侧（BizDesignService 及其调用的
 * BizContentKindService），其写方法已挂 BIZ_MODEL_LIST_TAG / BIZ_MODEL_FIELD_LIST_TAG
 * （业务行变更挂 BUSINESS_TAG）的 @CacheRemove；本服务复用同一组 tag 借既有钩子失效，
 * 不新增 tag、不新增失效点。</p>
 *
 * <p>缓存值只放原始实体行（见 {@link ModelMeta}）；一切经 NameConversion/dialect 现场推导的
 * 产物不入缓存、由使用处现场计算（多数据源方言安全铁律）。</p>
 *
 * <p>注解边界：@Cache 依赖 Solon 对实现类生成代理，本类必须作为独立 Bean 被外部跨注入调用
 * （类内自调用不走代理，故装配逻辑收敛在无注解私有方法 buildMeta）。</p>
 */
@Component
@XSlf4j
public class BizModelMetaService implements IBizModelMetaService {
    /**
     * 按模型ID取聚合元数据（模型行+字段行+子模型行）。
     *
     * @param modelId 数据模型ID
     * @return 聚合元数据；模型不存在时为 null（Solon 仅缓存非 null 返回值，无需负缓存）
     */
    @Cache(key = CacheKey.BIZ_MODEL_META + "${modelId}", seconds = 3600,
            tags = CacheKey.BIZ_MODEL_LIST_TAG + "," + CacheKey.BIZ_MODEL_FIELD_LIST_TAG)
    @Override
    public ModelMeta getMeta(Long modelId) {
        var model = DbUtils.getEasyEntityQuery().queryable(SysBizDataModelEntity.class)
                .whereById(modelId).firstOrNull();
        if (model == null) {
            return null;
        }
        return buildMeta(model);
    }

    /**
     * 按业务ID取主模型聚合元数据（业务下 modelType=main 的模型，含其字段行与子模型行）。
     *
     * @param businessId 业务ID
     * @return 主模型聚合元数据；业务无主模型时为 null
     */
    @Cache(key = CacheKey.BIZ_MODEL_META_BY_BUSINESS + "${businessId}", seconds = 3600,
            tags = CacheKey.BIZ_MODEL_LIST_TAG + "," + CacheKey.BIZ_MODEL_FIELD_LIST_TAG + "," + CacheKey.BUSINESS_TAG)
    public ModelMeta getMainMeta(Long businessId) {
        var model = DbUtils.getEasyEntityQuery().queryable(SysBizDataModelEntity.class)
                .where(m -> m.businessId().eq(businessId))
                .where(m -> m.modelType().eq(BizDesignFieldConstants.MODEL_TYPE_MAIN))
                .firstOrNull();
        if (model == null) {
            return null;
        }
        return buildMeta(model);
    }

    /**
     * 按字段ID批量取「字段绑定的数据字典ID」，供动态页面/业务视图 schema 的字典来源实时回填使用
     * （绑定带字典的 CODE 字段即锁定数据来源为字段字典，运行时以字段当前字典为准，
     * 从而覆盖存量页面里的旧快照与模型事后更换字典的漂移）。
     *
     * <p>缓存键由注解按入参自动生成，而 List 的 toString 顺序敏感：调用方必须传<b>去重升序</b>的字段ID列表。
     * 键值统一为字符串——雪花ID超出 JS 安全整数范围，落成 JSON 数字会在前端解析时丢精度。
     * 失效复用字段行既有 tag（字段增删改已挂），不新增失效点。</p>
     *
     * @param fieldIds 字段ID列表（去重升序）
     * @return 字段ID字符串到字典ID字符串的映射；非 CODE 或未配字典的字段不出现在结果中
     */
    @Cache(seconds = 3600, tags = CacheKey.BIZ_MODEL_FIELD_LIST_TAG)
    public Map<String, String> getFieldDictIds(List<Long> fieldIds) {
        var result = new LinkedHashMap<String, String>();
        if (fieldIds == null || fieldIds.isEmpty()) {
            return result;
        }
        var rows = DbUtils.getEasyEntityQuery().queryable(SysBizDataModelFieldEntity.class)
                .where(f -> f.id().in(fieldIds))
                .where(f -> f.type().eq(BizDesignFieldConstants.FIELD_TYPE_CODE))
                .toList();
        for (var row : rows) {
            if (row.getDictId() != null) {
                result.put(String.valueOf(row.getId()), String.valueOf(row.getDictId()));
            }
        }
        return result;
    }

    /**
     * 引用属性字段条目：主模型 OBJECT(other_module) 引用模型的非 OBJECT 非 hidden 字段，
     * 展开为「引用字段fieldKey$目标字段fieldKey」合成键（与 BizDataService#fillObjectRefs 回填键一致）。
     *
     * <p>合成键是运行态只读值，仅供业务列表列配置与导出列候选展示，绝不能混进 fields 提交白名单。
     * 失效复用字段行既有 tag（字段增删改已挂），一级引用字段或目标模型字段变更均会失效。</p>
     *
     * @param modelId 主模型ID
     * @return 合成键条目（name=主字段名/目标字段名，type/dictId 取目标字段）；无引用字段时返回空列表
     */
    @Cache(seconds = 3600, tags = CacheKey.BIZ_MODEL_FIELD_LIST_TAG)
    public List<SysBizDataModelFieldDTO> refAttrFields(Long modelId) {
        if (modelId == null) {
            return List.of();
        }
        var db = DbUtils.getEasyEntityQuery();
        var refFields = db.queryable(SysBizDataModelFieldEntity.class)
                .where(f -> f.modelId().eq(modelId))
                .where(f -> f.type().eq(BizDesignFieldConstants.FIELD_TYPE_OBJECT))
                .where(f -> f.objectSource().eq(BizDesignFieldConstants.OBJECT_SOURCE_OTHER_MODULE))
                .where(f -> f.refModelId().isNotNull())
                .orderBy(f -> f.sort().asc())
                .toList();
        if (refFields.isEmpty()) {
            return List.of();
        }
        var result = new ArrayList<SysBizDataModelFieldDTO>();
        //引用模型字段一次批量查出并按模型分组：类内自调用不走缓存代理，逐引用模型取 meta 会退化为多次裸查
        var refModelIds = refFields.stream().map(SysBizDataModelFieldEntity::getRefModelId).distinct().toList();
        var attrRows = db.queryable(SysBizDataModelFieldEntity.class)
                .where(f -> f.modelId().in(refModelIds))
                .orderBy(f -> f.sort().asc())
                .toList();
        var attrsByModel = new LinkedHashMap<Long, List<SysBizDataModelFieldEntity>>();
        for (var attr : attrRows) {
            attrsByModel.computeIfAbsent(attr.getModelId(), k -> new ArrayList<>()).add(attr);
        }
        int sort = 0;
        for (var refField : refFields) {
            var attrs = attrsByModel.get(refField.getRefModelId());
            if (attrs == null) {
                continue;
            }
            for (var attr : attrs) {
                if (BizDesignFieldConstants.FIELD_TYPE_OBJECT.equals(attr.getType())
                        || Boolean.TRUE.equals(attr.getHidden())) {
                    continue;
                }
                var dto = new SysBizDataModelFieldDTO();
                dto.setModelId(modelId);
                dto.setName(refField.getName() + "/" + attr.getName());
                dto.setFieldKey(refField.getFieldKey() + BizDesignFieldConstants.REF_ATTR_SEPARATOR
                        + attr.getFieldKey());
                dto.setType(attr.getType());
                dto.setLength(attr.getLength());
                dto.setScale(attr.getScale());
                dto.setDictId(attr.getDictId());
                dto.setRequired(false);
                dto.setBuiltIn(true);
                dto.setSort(++sort);
                result.add(dto);
            }
        }
        return result;
    }

    /**
     * 按字段ID批量取「字段键」（fieldKey），供业务视图保存时校验「控件字段名必须等于所绑定模型字段的字段键」。
     *
     * <p>缓存与入参口径同 {@link #getFieldDictIds(List)}：去重升序、键值字符串化、复用字段行 tag。
     * 结果中不存在的字段ID代表字段已删除，调用方按校验失败处理。</p>
     *
     * @param fieldIds 字段ID列表（去重升序）
     * @return 字段ID字符串到字段键的映射；字段不存在则不出现
     */
    @Cache(seconds = 3600, tags = CacheKey.BIZ_MODEL_FIELD_LIST_TAG)
    public Map<String, String> getFieldKeys(List<Long> fieldIds) {
        var result = new LinkedHashMap<String, String>();
        if (fieldIds == null || fieldIds.isEmpty()) {
            return result;
        }
        var rows = DbUtils.getEasyEntityQuery().queryable(SysBizDataModelFieldEntity.class)
                .where(f -> f.id().in(fieldIds))
                .toList();
        for (var row : rows) {
            if (row.getFieldKey() != null) {
                result.put(String.valueOf(row.getId()), row.getFieldKey());
            }
        }
        return result;
    }

    /**
     * 加载模型的字段行与子模型行原始数据并组装聚合元数据（本方法不参与缓存，缓存只挂公开装载方法）。
     *
     * @param model 已加载的模型行（非null）
     * @return 聚合元数据
     */
    private ModelMeta buildMeta(SysBizDataModelEntity model) {
        var db = DbUtils.getEasyEntityQuery();
        var fields = db.queryable(SysBizDataModelFieldEntity.class)
                .where(f -> f.modelId().eq(model.getId()))
                .orderBy(f -> f.sort().asc())
                .toList();
        var subModels = db.queryable(SysBizDataModelEntity.class)
                .where(m -> m.mainModelId().eq(model.getId()))
                .orderBy(m -> m.id().asc())
                .toList();
        return assemble(model, fields, subModels);
    }

    /**
     * 组装聚合元数据（静态纯函数，无库环境下可直接单测）：fields 按 sort 升序、subModels 按 id 升序，
     * 入参为 null 时落为空列表。排序在 Java 侧显式定义（null 键排最后、同键保持原序），
     * 不依赖数据源对 null 的方言排序，缓存值经 JSON 往返后顺序保持确定。
     *
     * @param model     已加载的模型行（调用方保证非null）
     * @param fields    字段行原始列表，可为 null
     * @param subModels 子模型行原始列表，可为 null
     * @return 聚合元数据（fields/subModels 必为非null列表）
     */
    static ModelMeta assemble(SysBizDataModelEntity model,
                              List<SysBizDataModelFieldEntity> fields,
                              List<SysBizDataModelEntity> subModels) {
        var meta = new ModelMeta();
        meta.setModel(model);
        meta.setFields(fields == null ? List.of() : fields.stream()
                .sorted(Comparator.comparing(SysBizDataModelFieldEntity::getSort,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList());
        meta.setSubModels(subModels == null ? List.of() : subModels.stream()
                .sorted(Comparator.comparing(SysBizDataModelEntity::getId,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList());
        return meta;
    }
}

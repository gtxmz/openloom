package com.openloom.core.service.impl.bizQuery;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;
import com.openloom.core.domain.bizDesign.EncryptType;
import com.openloom.core.domain.bizDesign.SysBizDataModelEntity;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import com.openloom.core.domain.bizQuery.BizExportCellType;
import com.openloom.core.domain.bizQuery.BizExportPlanOption;
import com.openloom.core.domain.bizQuery.BizQueryByIdsStatusDTO;
import com.openloom.core.domain.bizQuery.BizQueryOptionShape;
import com.openloom.core.domain.bizQuery.BizQueryParamDef;
import com.openloom.core.domain.bizQuery.BizQueryPlanDTO;
import com.openloom.core.domain.bizQuery.BizQueryPlanListDTO;
import com.openloom.core.domain.bizQuery.BizQueryPlanPageSortQuery;
import com.openloom.core.domain.bizQuery.BizQueryPlanRuntimeView;
import com.openloom.core.domain.bizQuery.BizQueryPlanSortQuery;
import com.openloom.core.domain.bizQuery.SysBizCalcTraceEntity;
import com.openloom.core.domain.bizQuery.SysBizExtSourceEntity;
import com.openloom.core.domain.bizQuery.SysBizQueryMetricEntity;
import com.openloom.core.domain.bizQuery.SysBizQueryPlanEntity;
import com.openloom.core.domain.bizQuery.SysBizQueryRunLogEntity;
import com.openloom.core.domain.bizQuery.SysBizQueryScriptEntity;
import com.openloom.core.domain.bizQuery.SysBizQueryScriptVersionEntity;
import com.openloom.core.domain.bizQuery.proxy.SysBizQueryPlanEntityProxy;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizQuery.IBizQueryPlanService;
import com.openloom.core.service.impl.bizData.FieldEncryptor;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.service.impl.bizDesign.BizModelMetaService;
import lombok.extern.slf4j.XSlf4j;
import tools.jackson.core.type.TypeReference;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.openloom.core.domain.bizQuery.BizQueryConstants.CALC_STORAGE_READ_TIME;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.CAP_EXACT_TOTAL;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.CAP_EXPORT;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.CAP_FILTER;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.CAP_KEYWORD;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.CAP_SORT;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.DEFAULT_MEM_MAX_ROWS;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.HARD_MAX_ROWS;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.LOAD_MODE_LAZY;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.LOAD_MODE_PAGED;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.MODE_HOOK;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.MODE_MODEL;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.MODE_SCRIPT;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.OPTION_FORMAT_TREE;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.PAGING_MEMORY;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.PAGING_SERVER;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.READ_HIDDEN_COLUMNS;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCENE_AGGREGATE;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCENE_BY_IDS;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCENE_EXPORT;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCENE_LIST;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCENE_LOOKUP;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_AGGREGATE;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_EXPORT;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_HOOK_AFTER;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_HOOK_BEFORE;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_LOOKUP;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_QUERY_BY_IDS;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.SCRIPT_QUERY_PAGE;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.STATUS_DISABLED;

/**
 * 业务查询方案服务实现。
 */
@Component
@Valid
@XSlf4j
public class BizQueryPlanService extends BaseService<SysBizQueryPlanEntity, SysBizQueryPlanEntityProxy> implements IBizQueryPlanService, TableSyncProvider {
    /**
     * 模型元数据服务（引用属性合成键的展开口径与导出列候选共用同一份规则）
     */
    @Inject
    private BizModelMetaService metaService;
    /**
     * 读场景 → 查询脚本类型（包内可见：导出场景映射由单测直接断言，避免新增场景漏登记）
     */
    static final Map<String, String> SCENE_SCRIPT_TYPES = Map.of(
            SCENE_LIST, SCRIPT_QUERY_PAGE,
            SCENE_BY_IDS, SCRIPT_QUERY_BY_IDS,
            SCENE_LOOKUP, SCRIPT_LOOKUP,
            SCENE_AGGREGATE, SCRIPT_AGGREGATE,
            SCENE_EXPORT, SCRIPT_EXPORT);
    /**
     * 查询方式 → 可用读场景（钩子只用于列表与导出；聚合只允许脚本；包内可见供单测断言场景矩阵）
     */
    static final Map<String, Set<String>> MODE_SCENES = Map.of(
            MODE_MODEL, Set.of(SCENE_LIST, SCENE_EXPORT, SCENE_BY_IDS, SCENE_LOOKUP),
            MODE_SCRIPT, Set.of(SCENE_LIST, SCENE_EXPORT, SCENE_BY_IDS, SCENE_LOOKUP, SCENE_AGGREGATE),
            MODE_HOOK, Set.of(SCENE_LIST, SCENE_EXPORT));
    /**
     * 能力声明键白名单
     */
    private static final Set<String> CAP_KEYS = Set.of(CAP_FILTER, CAP_SORT, CAP_EXACT_TOTAL, CAP_EXPORT, CAP_KEYWORD);
    /**
     * 导出时会被跳过的内部列（主键与内部状态列）：导出列配置命中即拒绝，避免配置了却静默不出列
     */
    private static final Set<String> EXPORT_DENY_KEYS = new HashSet<>(READ_HIDDEN_COLUMNS);
    /**
     * 允许标记为图片/文件的字段类型：只存文件ID或文件ID数组的字段
     */
    private static final Set<String> MEDIA_EXPORT_FIELD_TYPES = Set.of(
            BizDesignFieldConstants.FIELD_TYPE_ID,
            BizDesignFieldConstants.FIELD_TYPE_ARRAY_MAX,
            BizDesignFieldConstants.FIELD_TYPE_ARRAY_1000);

    static {
        EXPORT_DENY_KEYS.add(Entity.Fields.id);
    }

    /**
     * 启动同步的表清单（由 TableSchemaSyncInitializer 统一执行判存建表/补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysBizQueryPlanEntity.class, SysBizQueryScriptEntity.class,
            SysBizQueryScriptVersionEntity.class, SysBizExtSourceEntity.class, SysBizQueryRunLogEntity.class,
            SysBizCalcTraceEntity.class, SysBizQueryMetricEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    @Override
    public EasyPageResult<BizQueryPlanListDTO> getPageList(@Validated @NotNull(message = "查询参数不能为空") BizQueryPlanPageSortQuery query) {
        return query()
                .whereObject(query)
                .orderByObject(query.getSortParam() != null, query.getSortParam())
                .orderBy(query.getSortParam() == null, plan -> {
                    plan.modelId().asc();
                    plan.scene().asc();
                    plan.sort().asc();
                    plan.id().desc();
                })
                .select(BizQueryPlanListDTO.class)
                .toPageResult(query.getPageNum(), query.getPageSize());
    }

    @Override
    public List<BizQueryPlanListDTO> getList(BizQueryPlanSortQuery query) {
        return query()
                .whereObject(query)
                .orderByObject(query.getSortParam() != null, query.getSortParam())
                .orderBy(query.getSortParam() == null, plan -> {
                    plan.modelId().asc();
                    plan.scene().asc();
                    plan.sort().asc();
                    plan.id().desc();
                })
                .select(BizQueryPlanListDTO.class)
                .toList();
    }

    @Override
    public List<BizQueryPlanListDTO> getModelPlans(@NotNull(message = "数据模型ID不能为空") Long modelId) {
        return query(plan -> plan.modelId().eq(modelId))
                .orderBy(plan -> {
                    plan.scene().asc();
                    plan.sort().asc();
                    plan.id().asc();
                })
                .select(BizQueryPlanListDTO.class)
                .toList();
    }

    /**
     * 运行态导出方案摘要：按请求清单过滤，只返回导出场景且归属模型一致的方案。
     * <p>查询条件里同时限定模型与场景，失效方案（删除/改场景）不会被查出，调用方按请求顺序取用即可。</p>
     *
     * @param modelId 数据模型ID
     * @param planIds 导出方案ID清单
     * @return 导出方案摘要（保持请求中的方案顺序）
     */
    @Override
    public List<BizExportPlanOption> getExportPlanOptions(@NotNull(message = "数据模型ID不能为空") Long modelId,
                                                          List<Long> planIds) {
        if (planIds == null || planIds.isEmpty()) {
            return List.of();
        }
        var entities = query(plan -> {
            plan.modelId().eq(modelId);
            plan.scene().eq(SCENE_EXPORT);
            plan.id().in(planIds);
        }).toList();
        var byId = new HashMap<Long, SysBizQueryPlanEntity>(entities.size());
        entities.forEach(entity -> byId.put(entity.getId(), entity));
        var options = new ArrayList<BizExportPlanOption>(entities.size());
        for (Long planId : planIds) {
            var entity = byId.get(planId);
            if (entity == null) {
                continue;
            }
            var option = new BizExportPlanOption();
            option.setId(entity.getId());
            option.setName(entity.getName());
            option.setMode(entity.getMode());
            option.setEnabled(entity.getEnabled());
            option.setExportColumns(readStringList(entity.getExportColumns()));
            option.setExportCellTypes(readCellTypeMap(entity.getExportCellTypes()));
            option.setExportMaxRows(entity.getExportMaxRows());
            options.add(option);
        }
        return options;
    }

    @Override
    public BizQueryPlanDTO getById(@NotNull(message = "id不能为空") Long id) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "ID[" + id + "]的查询方案不存在");
        return toDto(entity);
    }

    /**
     * 运行态列表方案视图：只回传能力声明与参数定义，不携带设计端配置。
     * <p>归属模型、启用状态与读场景的校验口径与列表分页一致，避免业务页读到不可用的方案配置。</p>
     *
     * @param modelId 数据模型ID
     * @param planId  列表方案ID
     * @return 运行态方案视图
     */
    @Override
    public BizQueryPlanRuntimeView getListPlanView(@NotNull(message = "数据模型ID不能为空") Long modelId,
                                                   @NotNull(message = "列表方案ID不能为空") Long planId) {
        var plan = getById(planId);
        AssertUtils.isTrue(Objects.equals(plan.getModelId(), modelId), "查询方案与数据模型不匹配");
        AssertUtils.isTrue(SCENE_LIST.equals(plan.getScene()),
                "查询方案[" + plan.getName() + "]的读场景不适用于列表分页");
        AssertUtils.isTrue(Boolean.TRUE.equals(plan.getEnabled()), "查询方案[" + plan.getName() + "]已停用");
        var view = new BizQueryPlanRuntimeView();
        view.setId(plan.getId());
        view.setCapabilities(plan.getCapabilities());
        view.setParams(plan.getParams());
        return view;
    }

    @Override
    @Cache(key = CacheKey.QUERY_PLAN_MODEL_SCENE + "${modelId}:${scene}", seconds = 3600, tags = CacheKey.QUERY_PLAN_TAG)
    public BizQueryPlanDTO getByModelAndScene(@NotNull(message = "数据模型ID不能为空") Long modelId,
                                              @NotNull(message = "读场景不能为空") String scene) {
        var entity = query(plan -> {
            plan.modelId().eq(modelId);
            plan.scene().eq(scene);
            plan.enabled().eq(true);
        }).orderBy(plan -> {
            plan.sort().asc();
            plan.id().asc();
        }).firstOrNull();
        return entity == null ? null : toDto(entity);
    }

    @Override
    @Transaction
    @CacheRemove(tags = CacheKey.QUERY_PLAN_TAG)
    @Lock(value = LockKey.BIZ_QUERY_PLAN_EDIT, name = "业务查询方案")
    public void addOrUpdate(@Validated @NotNull(message = "参数不能为空") BizQueryPlanDTO dto) {
        AssertUtils.notEmpty(dto.getName(), "方案名称不能为空");
        dto.setName(dto.getName().trim());
        AssertUtils.notNull(db.queryable(SysBizDataModelEntity.class).whereById(dto.getModelId()).firstOrNull(),
                "数据模型不存在");
        validateShape(dto);
        validateNameUnique(dto);
        if (SCENE_BY_IDS.equals(dto.getScene())) {
            validateByIdsSingle(dto);
        }
        var entity = toEntity(dto);
        if (dto.getId() == null) {
            entity.setId(IdUtils.getId());
            insert(entity);
        } else {
            AssertUtils.notNull(queryById(dto.getId()), "ID[" + dto.getId() + "]的查询方案不存在");
            update(entity);
        }
    }

    @Override
    public boolean hasEnabledScriptPlan(@NotNull(message = "数据模型ID不能为空") Long modelId,
                                        @NotNull(message = "读场景不能为空") String scene) {
        return query(plan -> {
            plan.modelId().eq(modelId);
            plan.scene().eq(scene);
            plan.mode().eq(MODE_SCRIPT);
            plan.enabled().eq(true);
        }).any();
    }

    @Override
    public BizQueryByIdsStatusDTO getByIdsStatus(@NotNull(message = "数据模型ID不能为空") Long modelId) {
        var status = new BizQueryByIdsStatusDTO();
        status.setAvailable(true);
        //按标识场景同模型只允许一个方案，停用方案也要命中（否则会被误报为未配置而放行）
        var byIdsPlan = query(p -> {
            p.modelId().eq(modelId);
            p.scene().eq(SCENE_BY_IDS);
        }).orderBy(p -> p.id().desc()).firstOrNull();
        if (byIdsPlan == null || MODE_MODEL.equals(byIdsPlan.getMode())) {
            status.setMode(MODE_MODEL);
            status.setReason("未配置按标识方案，按平台存储直查");
            return status;
        }
        fillByIdsStatus(status, byIdsPlan);
        return status;
    }

    @Override
    @Transaction
    @CacheRemove(tags = CacheKey.QUERY_PLAN_TAG)
    @Lock(value = LockKey.BIZ_QUERY_PLAN_EDIT, name = "业务查询方案")
    public void delete(@NotNull(message = "id不能为空") Long id) {
        AssertUtils.notNull(queryById(id), "ID[" + id + "]的查询方案不存在");
        deleteById(id);
    }

    @Override
    @Transaction
    @CacheRemove(tags = CacheKey.QUERY_PLAN_TAG)
    public void updateEnabled(@NotNull(message = "id不能为空") Long id,
                              @NotNull(message = "启用状态不能为空") Boolean enabled) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "ID[" + id + "]的查询方案不存在");
        entity.setEnabled(enabled);
        update(entity);
    }

    /**
     * 校验场景/方式组合、脚本绑定、钩子绑定、分页策略与参数定义
     *
     * @param dto 方案配置（会就地补默认值，并清理与当前方式不匹配的绑定）
     */
    private void validateShape(BizQueryPlanDTO dto) {
        AssertUtils.isTrue(SCENE_SCRIPT_TYPES.containsKey(dto.getScene()), "读场景[" + dto.getScene() + "]不合法");
        var scenes = MODE_SCENES.get(dto.getMode());
        AssertUtils.notNull(scenes, "查询方式[" + dto.getMode() + "]不合法");
        AssertUtils.isTrue(scenes.contains(dto.getScene()),
                "查询方式[" + dto.getMode() + "]不支持读场景[" + dto.getScene() + "]");

        var caps = dto.getCapabilities() == null ? List.<String>of() : dto.getCapabilities();
        for (var cap : caps) {
            AssertUtils.isTrue(CAP_KEYS.contains(cap), "能力声明[" + cap + "]不合法");
        }
        //脚本与钩子必须与方案模型同属一个业务：前端脚本下拉已按业务过滤，后端再拦一次防止请求体跨业务绑定
        var model = db.queryable(SysBizDataModelEntity.class)
                .whereById(dto.getModelId())
                .select(m -> m.FETCHER.businessId())
                .firstOrNull();
        var planBusinessId = model == null ? null : model.getBusinessId();

        if (MODE_SCRIPT.equals(dto.getMode())) {
            AssertUtils.notNull(dto.getScriptId(), "脚本方式必须绑定查询脚本");
            var script = db.queryable(SysBizQueryScriptEntity.class).whereById(dto.getScriptId()).firstOrNull();
            AssertUtils.notNull(script, "绑定的查询脚本不存在");
            assertPublished(script, "查询脚本");
            AssertUtils.isTrue(SCENE_SCRIPT_TYPES.get(dto.getScene()).equals(script.getScene()),
                    "脚本类型与读场景不匹配");
            AssertUtils.isTrue(Objects.equals(planBusinessId, script.getBusinessId()),
                    "绑定的查询脚本不属于该业务");
        } else {
            dto.setScriptId(null);
        }

        if (SCENE_LOOKUP.equals(dto.getScene())) {
            //数据格式与加载方式决定可被哪些选项组件选用，空值按存量口径（平面+关键字分页）归一后回写
            var format = BizQueryOptionShape.formatOf(dto.getOptionFormat());
            var loadMode = BizQueryOptionShape.loadModeOf(dto.getOptionLoadMode());
            AssertUtils.isTrue(BizQueryOptionShape.isValid(format, loadMode),
                    "选项格式[" + format + "]不支持加载方式[" + loadMode + "]");
            dto.setOptionFormat(format);
            dto.setOptionLoadMode(loadMode);
            if (BizQueryOptionShape.keywordRequired(loadMode)) {
                AssertUtils.isTrue(caps.contains(CAP_KEYWORD), "分页加载的选择器方案必须声明关键字搜索能力");
            }
            if (!LOAD_MODE_PAGED.equals(loadMode)) {
                //全量与逐级由平台一次取回或按层取，不参与内存分页
                dto.setPagingMode(PAGING_SERVER);
                dto.setMaxRows(null);
            }
            if (MODE_MODEL.equals(dto.getMode())) {
                validateLookupFields(dto, format, loadMode);
            } else {
                dto.setLabelField(null);
                dto.setKeywordFields(null);
                dto.setOptionValueField(null);
                dto.setOptionParentField(null);
            }
        } else {
            dto.setLabelField(null);
            dto.setKeywordFields(null);
            dto.setOptionFormat(null);
            dto.setOptionLoadMode(null);
            dto.setOptionValueField(null);
            dto.setOptionParentField(null);
        }

        if (MODE_HOOK.equals(dto.getMode())) {
            AssertUtils.isTrue(dto.getBeforeHookId() != null || dto.getAfterHookId() != null,
                    "钩子方式至少需要配置一个查询前或查询后钩子");
        } else {
            dto.setBeforeHookId(null);
            dto.setAfterHookId(null);
        }
        if (dto.getBeforeHookId() != null) {
            assertHook(dto.getBeforeHookId(), SCRIPT_HOOK_BEFORE, "查询前钩子", planBusinessId);
        }
        if (dto.getAfterHookId() != null) {
            assertHook(dto.getAfterHookId(), SCRIPT_HOOK_AFTER, "查询后钩子", planBusinessId);
        }

        if (SCENE_EXPORT.equals(dto.getScene())) {
            //导出不分页：平台按游标/脚本一次取全量并按上限拦截，分页策略与内存分页上限不参与
            dto.setPagingMode(PAGING_SERVER);
            dto.setMaxRows(null);
        } else if (PAGING_MEMORY.equals(dto.getPagingMode())) {
            var maxRows = dto.getMaxRows() == null ? DEFAULT_MEM_MAX_ROWS : dto.getMaxRows();
            AssertUtils.isTrue(maxRows > 0 && maxRows <= HARD_MAX_ROWS,
                    "内存分页行数上限必须在1~" + HARD_MAX_ROWS + "之间");
            dto.setMaxRows(maxRows);
        } else {
            dto.setPagingMode(PAGING_SERVER);
        }

        //导出设置仅导出场景可配置：导出方案本身即导出用途，能力声明收敛为「导出 + 可选过滤」，
        //运行时导出判定只看导出方案；导出列按导出白名单校验（存在、未隐藏、非读时计算），行数上限复用平台硬上限
        if (!SCENE_EXPORT.equals(dto.getScene())) {
            AssertUtils.isTrue((dto.getExportColumns() == null || dto.getExportColumns().isEmpty())
                            && dto.getExportMaxRows() == null
                            && (dto.getExportCellTypes() == null || dto.getExportCellTypes().isEmpty()),
                    "导出设置仅导出场景可配置");
        } else {
            //导出方案只保留导出与可选过滤：导出恒定声明（准入判定用），过滤在脚本方式下还要求脚本声明；
            //排序/精确总数/关键字在导出链路不下发也不消费，声明了反而会给脚本方式凭空加拒绝条件，一律剔除
            var normalized = new ArrayList<String>();
            if (caps.contains(CAP_FILTER)) {
                normalized.add(CAP_FILTER);
            }
            normalized.add(CAP_EXPORT);
            dto.setCapabilities(normalized);
            if (dto.getExportMaxRows() != null) {
                AssertUtils.isTrue(dto.getExportMaxRows() > 0 && dto.getExportMaxRows() <= HARD_MAX_ROWS,
                        "导出行数上限必须在1~" + HARD_MAX_ROWS + "之间");
            }
            var hasColumns = dto.getExportColumns() != null && !dto.getExportColumns().isEmpty();
            var hasCellTypes = dto.getExportCellTypes() != null && !dto.getExportCellTypes().isEmpty();
            if (hasColumns || hasCellTypes) {
                var fields = db.queryable(SysBizDataModelFieldEntity.class)
                        .where(field -> field.modelId().eq(dto.getModelId()))
                        .toList();
                var byKey = new HashMap<String, SysBizDataModelFieldEntity>();
                for (var field : fields) {
                    byKey.put(field.getFieldKey(), field);
                }
                if (hasColumns) {
                    //引用属性合成键（引用字段fieldKey$目标字段fieldKey）与普通字段同一套校验，
                    //合法合成键由元数据服务按 fillObjectRefs 的展开口径产出
                    var refAttrKeys = new HashSet<String>();
                    for (var refAttr : metaService.refAttrFields(dto.getModelId())) {
                        refAttrKeys.add(refAttr.getFieldKey());
                    }
                    dto.setExportColumns(normalizeExportColumns(dto.getExportColumns(), byKey, refAttrKeys));
                }
                dto.setExportCellTypes(normalizeExportCellTypes(dto.getExportCellTypes(), byKey));
            }
        }

        if (dto.getSort() == null) {
            dto.setSort(0);
        }
        if (dto.getEnabled() == null) {
            dto.setEnabled(true);
        }

        if (dto.getParams() != null && !dto.getParams().isEmpty()) {
            var names = new HashSet<String>();
            for (BizQueryParamDef param : dto.getParams()) {
                AssertUtils.notEmpty(param.getName(), "查询参数名不能为空");
                AssertUtils.isTrue(names.add(param.getName()), "查询参数名[" + param.getName() + "]重复");
            }
        }

        if (dto.getAllowedModels() != null) {
            for (String code : dto.getAllowedModels()) {
                AssertUtils.notEmpty(code, "跨模型声明中的模型编码不能为空");
                AssertUtils.isTrue(db.queryable(SysBizDataModelEntity.class).where(m -> m.code().eq(code)).any(),
                        "跨模型声明中的模型编码[" + code + "]不存在");
            }
        }
    }

    /**
     * 校验钩子脚本类型、发布状态与业务归属
     *
     * @param hookId         钩子脚本ID
     * @param expectedScene  期望的脚本类型
     * @param label          用于提示的名称
     * @param planBusinessId 方案模型所属业务ID
     */
    private void assertHook(Long hookId, String expectedScene, String label, Long planBusinessId) {
        var hook = db.queryable(SysBizQueryScriptEntity.class).whereById(hookId).firstOrNull();
        AssertUtils.notNull(hook, label + "脚本不存在");
        assertPublished(hook, label + "脚本");
        AssertUtils.isTrue(expectedScene.equals(hook.getScene()), label + "脚本类型必须为" + expectedScene);
        AssertUtils.isTrue(Objects.equals(planBusinessId, hook.getBusinessId()), label + "脚本不属于该业务");
    }

    /**
     * 校验脚本存在可用的生效版本
     * <p>编辑已发布脚本会回到草稿态但保留生效版本指针，线上仍按该版本快照服务，
     * 因此绑定校验看「有生效版本且未停用」，而非工作副本状态是否为已发布。</p>
     *
     * @param script 脚本实体
     * @param label  用于提示的名称
     */
    private void assertPublished(SysBizQueryScriptEntity script, String label) {
        AssertUtils.isTrue(!STATUS_DISABLED.equals(script.getStatus())
                        && script.getCurrentVersion() != null && script.getCurrentVersion() > 0,
                label + "[" + script.getName() + "]未发布，不能绑定");
    }

    /**
     * 填充按标识方案的状态：停用、方式不支持、未绑脚本、脚本无生效版本均判为不可用
     *
     * @param status 待填充的状态对象
     * @param plan   按标识方案实体
     */
    private void fillByIdsStatus(BizQueryByIdsStatusDTO status, SysBizQueryPlanEntity plan) {
        status.setPlanId(plan.getId());
        status.setPlanName(plan.getName());
        status.setMode(plan.getMode());
        if (!Boolean.TRUE.equals(plan.getEnabled())) {
            status.setAvailable(false);
            status.setReason("按标识方案[" + plan.getName() + "]已停用");
            return;
        }
        var script = plan.getScriptId() == null ? null
                : db.queryable(SysBizQueryScriptEntity.class).whereById(plan.getScriptId()).firstOrNull();
        boolean usable = MODE_SCRIPT.equals(plan.getMode()) && script != null
                && !STATUS_DISABLED.equals(script.getStatus())
                && script.getCurrentVersion() != null && script.getCurrentVersion() > 0;
        status.setAvailable(usable);
        status.setReason(usable
                ? "按标识脚本[" + script.getName() + "]正常（v" + script.getCurrentVersion() + "）"
                : "按标识方案[" + plan.getName() + "]的取数方式或脚本版本不可用");
    }

    /**
     * 校验选择器模型直查方案的选项取值列：显示字段、关键字搜索字段、值字段与父级字段
     * <p>取值列必须存在于模型、未隐藏、非 AES 加密列（密文不支持子串匹配）、非读时计算列、非数组/对象列。</p>
     * <p>关键字搜索字段只在需要后端匹配时必填：分页加载必需，逐级加载声明关键字能力时必需；
     * 一次全量的关键字由组件本地过滤，不需要配置。</p>
     *
     * @param dto      方案配置（会就地规范化关键字搜索字段清单）
     * @param format   选项数据格式（FLAT/TREE）
     * @param loadMode 选项加载方式（PAGED/FULL/LAZY）
     */
    private void validateLookupFields(BizQueryPlanDTO dto, String format, String loadMode) {
        AssertUtils.notEmpty(dto.getLabelField(), "选择器模型直查方案必须配置显示字段");
        var caps = dto.getCapabilities() == null ? List.<String>of() : dto.getCapabilities();
        var fields = db.queryable(SysBizDataModelFieldEntity.class)
                .where(field -> field.modelId().eq(dto.getModelId()))
                .toList();
        AssertUtils.isFalse(fields.isEmpty(), "数据模型没有字段，无法配置选择器方案");
        var byKey = new java.util.HashMap<String, SysBizDataModelFieldEntity>();
        for (var field : fields) {
            byKey.put(field.getFieldKey(), field);
        }
        var encryptTypes = FieldEncryptor.encryptTypes(fields);

        assertOptionField(byKey, encryptTypes, dto.getLabelField(), "显示字段");
        if (LOAD_MODE_PAGED.equals(loadMode) || (LOAD_MODE_LAZY.equals(loadMode) && caps.contains(CAP_KEYWORD))) {
            var keywordFields = dto.getKeywordFields();
            AssertUtils.isTrue(keywordFields != null && !keywordFields.isEmpty(),
                    "选择器模型直查方案必须配置关键字搜索字段");
            for (var key : keywordFields) {
                var field = byKey.get(key);
                AssertUtils.notNull(field, "关键字搜索字段[" + key + "]不在模型字段中");
                AssertUtils.isFalse(Boolean.TRUE.equals(field.getHidden()), "关键字搜索字段[" + key + "]已隐藏，不能用于搜索");
                AssertUtils.isFalse(encryptTypes.get(key) == EncryptType.AES,
                        "关键字搜索字段[" + key + "]为 AES 加密字段，不支持模糊搜索");
                //读时计算字段（C3）不落库，库内无可搜索列
                AssertUtils.isFalse(isReadTimeCalcField(field),
                        "关键字搜索字段[" + key + "]为读时计算字段，不落库，不能用于搜索");
            }
            dto.setKeywordFields(keywordFields.stream().distinct().toList());
        } else {
            dto.setKeywordFields(null);
        }

        //值字段空表示按主键取值，无需校验
        var valueField = StringUtils.isEmpty(dto.getOptionValueField()) ? null : dto.getOptionValueField();
        if (valueField != null) {
            assertOptionField(byKey, encryptTypes, valueField, "选项值字段");
        }
        dto.setOptionValueField(valueField);

        if (OPTION_FORMAT_TREE.equals(format)) {
            AssertUtils.notEmpty(dto.getOptionParentField(), "层级选项的模型直查方案必须配置父级字段");
            assertOptionField(byKey, encryptTypes, dto.getOptionParentField(), "父级字段");
            AssertUtils.isFalse(dto.getOptionParentField().equals(valueField == null ? "id" : valueField),
                    "父级字段不能与选项值字段相同");
            AssertUtils.isFalse(dto.getOptionParentField().equals(dto.getLabelField()),
                    "父级字段不能与显示字段相同");
        } else {
            dto.setOptionParentField(null);
        }
    }

    /**
     * 校验字段可作为选项取值列：存在、未隐藏、非 AES 加密、非读时计算、非数组/对象类型
     *
     * @param byKey        模型字段索引
     * @param encryptTypes 字段加密类型
     * @param key          字段标识
     * @param label        用途名称，用于提示
     */
    private void assertOptionField(Map<String, SysBizDataModelFieldEntity> byKey,
                                  Map<String, EncryptType> encryptTypes, String key, String label) {
        var field = byKey.get(key);
        AssertUtils.notNull(field, label + "[" + key + "]不在模型字段中");
        AssertUtils.isFalse(Boolean.TRUE.equals(field.getHidden()), label + "[" + key + "]已隐藏，不能作为选项取值列");
        AssertUtils.isFalse(encryptTypes.get(key) == EncryptType.AES,
                label + "[" + key + "]为 AES 加密字段，不能作为选项取值列");
        AssertUtils.isFalse(isReadTimeCalcField(field),
                label + "[" + key + "]为读时计算字段，不落库，不能作为选项取值列");
        AssertUtils.isFalse(BizDesignFieldConstants.FIELD_TYPE_OBJECT.equals(field.getType())
                        || BizDesignFieldConstants.isArrayType(field.getType()),
                label + "[" + key + "]为数组或对象类型，不能作为选项取值列");
    }

    /**
     * 是否读时计算字段（C3）
     *
     * @param field 模型字段元数据
     * @return true 表示读时计算
     */
    private static boolean isReadTimeCalcField(SysBizDataModelFieldEntity field) {
        //与写入侧同口径：计算开启且已配置计算方式，存储方式为读时计算
        return Boolean.TRUE.equals(field.getCalcEnabled())
                && StringUtils.isNotEmpty(field.getCalcType())
                && CALC_STORAGE_READ_TIME.equalsIgnoreCase(field.getCalcStorage());
    }

    /**
     * 校验导出列白名单并去重：列必须存在于模型字段、未隐藏、非读时计算、非内部列
     *
     * @param keys  导出列字段键
     * @param byKey 模型字段（字段键 → 字段定义）
     * @return 去重后的导出列
     */
    static List<String> normalizeExportColumns(List<String> keys, Map<String, SysBizDataModelFieldEntity> byKey) {
        return normalizeExportColumns(keys, byKey, Set.of());
    }

    /**
     * 校验导出列白名单并去重（含引用属性合成键）
     * <p>合成键的二级字段合法性由 {@code BizModelMetaService.refAttrFields} 保证，
     * 这里补一级引用字段的可见性校验，避免配置了却在导出阶段被静默跳过。</p>
     *
     * @param keys        导出列字段键
     * @param byKey       本模型字段（字段键 → 字段定义）
     * @param refAttrKeys 本模型合法引用属性合成键集合
     * @return 去重后的导出列
     */
    static List<String> normalizeExportColumns(List<String> keys, Map<String, SysBizDataModelFieldEntity> byKey,
                                               Set<String> refAttrKeys) {
        for (var key : keys) {
            AssertUtils.notEmpty(key, "导出列字段标识不能为空");
            //显式列命中主键或内部状态列时导出阶段会被静默跳过，这里直接拒绝，避免配置了却不出列
            AssertUtils.isFalse(EXPORT_DENY_KEYS.contains(key), "导出列[" + key + "]为内部列，不能导出");
            if (refAttrKeys.contains(key)) {
                var separator = key.indexOf(BizDesignFieldConstants.REF_ATTR_SEPARATOR);
                var refField = byKey.get(separator > 0 ? key.substring(0, separator) : key);
                AssertUtils.notNull(refField, "导出列[" + key + "]的引用字段不在模型字段中");
                AssertUtils.isFalse(Boolean.TRUE.equals(refField.getHidden()), "导出列[" + key + "]已隐藏，不能导出");
                continue;
            }
            var field = byKey.get(key);
            AssertUtils.notNull(field, "导出列[" + key + "]不在模型字段中");
            AssertUtils.isFalse(Boolean.TRUE.equals(field.getHidden()), "导出列[" + key + "]已隐藏，不能导出");
            AssertUtils.isFalse(isReadTimeCalcField(field), "导出列[" + key + "]为读时计算字段，不落库，不能导出");
        }
        return keys.stream().distinct().toList();
    }

    /**
     * 校验导出列单元格类型：只允许可导出、且类型为 ID 或数组的字段标记为图片/文件
     * <p>文本类型不落库（空 Map 视为全部文本）；字段必须同时是合法的导出列，
     * 避免配置了图片列却在导出时被静默跳过。</p>
     *
     * @param cellTypes 字段键 → 单元格类型
     * @param byKey     模型字段（字段键 → 字段定义）
     * @return 仅含 IMAGE/FILE 的映射；无有效项时返回 null
     */
    static Map<String, BizExportCellType> normalizeExportCellTypes(Map<String, BizExportCellType> cellTypes,
                                                                   Map<String, SysBizDataModelFieldEntity> byKey) {
        if (cellTypes == null || cellTypes.isEmpty()) {
            return null;
        }
        var result = new java.util.LinkedHashMap<String, BizExportCellType>();
        for (var entry : cellTypes.entrySet()) {
            var key = entry.getKey();
            var type = entry.getValue();
            if (type == null || type == BizExportCellType.TEXT) {
                continue;
            }
            AssertUtils.notEmpty(key, "导出列展示类型缺少字段标识");
            AssertUtils.isFalse(EXPORT_DENY_KEYS.contains(key), "导出列[" + key + "]为内部列，不能配置展示类型");
            var field = byKey.get(key);
            AssertUtils.notNull(field, "导出列[" + key + "]不在模型字段中");
            AssertUtils.isFalse(Boolean.TRUE.equals(field.getHidden()), "导出列[" + key + "]已隐藏，不能配置展示类型");
            AssertUtils.isFalse(isReadTimeCalcField(field), "导出列[" + key + "]为读时计算字段，不能配置展示类型");
            AssertUtils.isTrue(MEDIA_EXPORT_FIELD_TYPES.contains(field.getType()),
                    "导出列[" + key + "]的类型[" + field.getType() + "]不支持图片/文件导出，仅支持ID与数组类型");
            result.put(key, type);
        }
        return result.isEmpty() ? null : result;
    }

    /**
     * 同模型同场景下方案名称唯一
     *
     * @param dto 方案配置
     */
    private void validateNameUnique(BizQueryPlanDTO dto) {
        var duplicate = query(plan -> {
            plan.modelId().eq(dto.getModelId());
            plan.scene().eq(dto.getScene());
            plan.name().eq(dto.getName());
            if (dto.getId() != null) {
                plan.id().ne(dto.getId());
            }
        }).any();
        AssertUtils.isFalse(duplicate, "同场景下方案名称[" + dto.getName() + "]已存在");
    }

    /**
     * BY_IDS 场景同模型只允许一个方案（引用回填只认一个）
     *
     * @param dto 方案配置
     */
    private void validateByIdsSingle(BizQueryPlanDTO dto) {
        var exists = query(plan -> {
            plan.modelId().eq(dto.getModelId());
            plan.scene().eq(SCENE_BY_IDS);
            if (dto.getId() != null) {
                plan.id().ne(dto.getId());
            }
        }).any();
        AssertUtils.isFalse(exists, "同一模型只能配置一个按标识批量取数方案");
    }

    /**
     * 实体转详情DTO（JSON列解析为结构化列表）
     *
     * @param entity 方案实体
     * @return 方案详情
     */
    private BizQueryPlanDTO toDto(SysBizQueryPlanEntity entity) {
        var dto = new BizQueryPlanDTO();
        dto.setId(entity.getId());
        dto.setModelId(entity.getModelId());
        dto.setScene(entity.getScene());
        dto.setName(entity.getName());
        dto.setMode(entity.getMode());
        dto.setScriptId(entity.getScriptId());
        dto.setBeforeHookId(entity.getBeforeHookId());
        dto.setAfterHookId(entity.getAfterHookId());
        dto.setPagingMode(entity.getPagingMode());
        dto.setMaxRows(entity.getMaxRows());
        dto.setExportColumns(readStringList(entity.getExportColumns()));
        dto.setExportCellTypes(readCellTypeMap(entity.getExportCellTypes()));
        dto.setExportMaxRows(entity.getExportMaxRows());
        if (SCENE_LOOKUP.equals(entity.getScene())) {
            //存量方案未声明形状，回显时按平面+关键字分页解释，避免前端再判空
            dto.setOptionFormat(BizQueryOptionShape.formatOf(entity.getOptionFormat()));
            dto.setOptionLoadMode(BizQueryOptionShape.loadModeOf(entity.getOptionLoadMode()));
        }
        dto.setOptionValueField(entity.getOptionValueField());
        dto.setOptionParentField(entity.getOptionParentField());
        dto.setLabelField(entity.getLabelField());
        dto.setKeywordFields(readStringList(entity.getKeywordFields()));
        dto.setCapabilities(readStringList(entity.getCapabilities()));
        dto.setParams(readList(entity.getParamsDef(), new TypeReference<List<BizQueryParamDef>>() {
        }.getType()));
        dto.setAllowedModels(readStringList(entity.getAllowedModels()));
        dto.setSort(entity.getSort());
        dto.setEnabled(entity.getEnabled());
        return dto;
    }

    /**
     * 详情DTO转实体（结构化列表序列化为JSON列）
     *
     * @param dto 方案配置
     * @return 方案实体
     */
    private SysBizQueryPlanEntity toEntity(BizQueryPlanDTO dto) {
        var entity = new SysBizQueryPlanEntity();
        entity.setId(dto.getId());
        entity.setModelId(dto.getModelId());
        entity.setScene(dto.getScene());
        entity.setName(dto.getName());
        entity.setMode(dto.getMode());
        entity.setScriptId(dto.getScriptId());
        entity.setBeforeHookId(dto.getBeforeHookId());
        entity.setAfterHookId(dto.getAfterHookId());
        entity.setPagingMode(dto.getPagingMode());
        entity.setMaxRows(dto.getMaxRows());
        entity.setExportColumns(JsonUtils.serialize(dto.getExportColumns() == null ? List.of() : dto.getExportColumns()));
        entity.setExportCellTypes(dto.getExportCellTypes() == null || dto.getExportCellTypes().isEmpty()
                ? null : JsonUtils.serialize(dto.getExportCellTypes()));
        entity.setExportMaxRows(dto.getExportMaxRows());
        entity.setOptionFormat(dto.getOptionFormat());
        entity.setOptionLoadMode(dto.getOptionLoadMode());
        entity.setOptionValueField(dto.getOptionValueField());
        entity.setOptionParentField(dto.getOptionParentField());
        entity.setLabelField(dto.getLabelField());
        entity.setKeywordFields(JsonUtils.serialize(dto.getKeywordFields() == null ? List.of() : dto.getKeywordFields()));
        entity.setCapabilities(JsonUtils.serialize(dto.getCapabilities() == null ? List.of() : dto.getCapabilities()));
        entity.setParamsDef(JsonUtils.serialize(dto.getParams() == null ? List.of() : dto.getParams()));
        entity.setAllowedModels(JsonUtils.serialize(dto.getAllowedModels() == null ? List.of() : dto.getAllowedModels()));
        entity.setSort(dto.getSort());
        entity.setEnabled(dto.getEnabled());
        return entity;
    }

    /**
     * 解析字符串列表JSON（内容为空或损坏时返回空列表）
     *
     * @param json JSON文本
     * @return 字符串列表
     */
    private List<String> readStringList(String json) {
        return readList(json, new TypeReference<List<String>>() {
        }.getType());
    }

    /**
     * 解析导出列单元格类型JSON（内容为空或损坏时返回空Map，按全部文本处理）
     *
     * @param json JSON文本
     * @return 字段键 → 单元格类型
     */
    private Map<String, BizExportCellType> readCellTypeMap(String json) {
        if (StringUtils.isEmpty(json)) {
            return Map.of();
        }
        try {
            Map<String, BizExportCellType> parsed = JsonUtils.deserialize(json,
                    new TypeReference<Map<String, BizExportCellType>>() {
                    }.getType());
            return parsed == null ? Map.of() : parsed;
        } catch (Exception e) {
            log.warn("查询方案配置JSON解析失败：{}", e.getMessage());
            return Map.of();
        }
    }

    /**
     * 解析列表JSON（内容为空或损坏时返回空列表）
     *
     * @param json JSON文本
     * @param type 目标类型
     * @return 解析结果
     */
    private <E> List<E> readList(String json, java.lang.reflect.Type type) {
        if (StringUtils.isEmpty(json)) {
            return List.of();
        }
        try {
            List<E> parsed = JsonUtils.deserialize(json, type);
            return parsed == null ? List.of() : parsed;
        } catch (Exception e) {
            log.warn("查询方案配置JSON解析失败：{}", e.getMessage());
            return List.of();
        }
    }
}

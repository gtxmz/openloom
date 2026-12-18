package com.openloom.core.service.impl.bizDesign;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.exception.DeleteException;
import com.openloom.common.exception.InsertException;
import com.openloom.common.exception.UpdateException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizDesign.*;
import com.openloom.core.domain.bizDesign.proxy.SysBizDataModelEntityProxy;
import com.openloom.core.kernel.common.VersionListDTO;
import com.openloom.core.domain.user.SimpleSysUserDTO;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizDesign.IBizContentKindService;
import com.openloom.core.service.bizDesign.IBizViewRefService;
import com.openloom.core.service.user.IUserService;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.utils.VersionUtils;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Validated;

import java.util.*;
import java.util.stream.Collectors;

import static com.openloom.core.domain.bizDesign.BizDesignFieldConstants.*;
import static com.openloom.core.service.impl.bizDesign.BizDesignSupport.*;
import static com.openloom.core.service.impl.bizDesign.BizDesignTypes.*;

/**
 * {@code BizDesignService} 拆分协作类：ViewVersion 职责（包内可见，事务与入口编排留在门面）。
 */
@Component
@Slf4j
public class BizDesignViewVersionService extends BaseService<SysBizDataModelEntity, SysBizDataModelEntityProxy> {

    @Inject
    private BizDesignModelService modelService;
    @Inject
    private IBizContentKindService contentKindService;
    @Inject
    private BizModelMetaService modelMetaService;
    @Inject
    private IUserService userService;
    @Inject
    private IBizViewRefService viewRefService;
    @Inject
    private BizViewVersionRefScanner viewVersionRefScanner;

    List<SysBizViewDTO> getViewList(@NotNull(message = "业务ID不能为空") Long businessId) {

        var list = db.queryable(SysBizViewEntity.class)
                .where(view -> view.businessId().eq(businessId))
                .orderBy(view -> view.id().asc())
                .select(SysBizViewDTO.class)
                .toList();
        fillViewLatestVersion(list);
        return list;
    
    }

    List<SysBizViewDTO> getBaseViewList(@NotNull(message = "业务ID不能为空") Long businessId,
                                               @NotBlank(message = "平台不能为空") String platform) {

        String baseType = "base_" + platform;
        var list = db.queryable(SysBizViewEntity.class)
                .where(view -> view.businessId().eq(businessId))
                .where(view -> view.type().eq(baseType))
                .orderBy(view -> view.id().asc())
                .select(SysBizViewDTO.class)
                .toList();
        fillViewLatestVersion(list);
        return list;
    
    }

    List<SysBizViewDTO> getDerivedViewList(@NotNull(message = "业务ID不能为空") Long businessId,
                                                  @NotNull(message = "基础视图ID不能为空") Long baseViewId) {

        var list = db.queryable(SysBizViewEntity.class)
                .where(view -> view.businessId().eq(businessId))
                .where(view -> view.baseViewId().eq(baseViewId))
                .orderBy(view -> view.id().asc())
                .select(SysBizViewDTO.class)
                .toList();
        fillViewLatestVersion(list);
        return list;
    
    }

    /**
         * 批量填充视图的最新版本号（展示口径：max(当前生效版本, 版本表现存最大版本)）
         * <p>按视图ID一次聚合版本表，避免列表逐行查询造成 N+1。</p>
         *
         * @param list 视图列表（原地填充 latestVersion）
         */
    void fillViewLatestVersion(List<SysBizViewDTO> list) {

        var viewIds = list.stream().map(SysBizViewDTO::getId).filter(Objects::nonNull).toList();
        if (viewIds.isEmpty()) {
            return;
        }
        var maxVersionByView = db.queryable(SysBizViewVersionEntity.class)
                .where(v -> v.viewId().in(viewIds))
                .select(SysBizViewVersionDTO.class)
                .toList().stream()
                .filter(v -> v.getViewId() != null && v.getVersion() != null)
                .collect(Collectors.toMap(SysBizViewVersionDTO::getViewId, SysBizViewVersionDTO::getVersion, Math::max));
        for (var view : list) {
            view.setLatestVersion(VersionUtils.latestVersion(view.getVersion(), maxVersionByView.get(view.getId())));
        }
    
    }

    void addOrUpdateView(@Validated @NotNull(message = "请求参数不能为空") SysBizViewDTO dto) {

        modelService.assertBusinessMutable(dto.getBusinessId(), "新增或修改视图");
        AssertUtils.isTrue(VIEW_TYPES.contains(dto.getType()), "视图类型[" + dto.getType() + "]不合法");
        //code 同业务唯一
        AssertUtils.isFalse(db.queryable(SysBizViewEntity.class).where(view -> {
            view.code().eq(dto.getCode());
            view.businessId().eq(dto.getBusinessId());
            if (dto.getId() != null) {
                view.id().ne(dto.getId());
            }
        }).any(), "视图编码[" + dto.getCode() + "]已存在");
        if (dto.getId() == null) {//新增：创建即 v1 生效，并落该版本快照
            assertBaseViewRef(dto);
            validateJsonFields(dto);
            assertViewRefsExist(dto.getSchema(), dto.getOverrides());
            assertSubTableComponentBindings(dto.getSchema(), dto.getOverrides());
            assertModelOnlyFieldNames(dto.getType(), dto.getBaseViewId(), dto.getSchema(), dto.getOverrides());
            dto.setVersion(1);
            var entity = dto.toEntity();
            entity.setMaxVersion(1);
            //显式取号：紧接着要用这个ID重建引用信号，不依赖拦截器回填主键的隐式契约
            entity.setId(IdUtils.getId());
            if (db.insertable(entity).executeRows() == 0) {
                throw new InsertException();
            }
            insertViewVersionRow(entity.getId(), 1, dto.getSchema(), dto.getOverrides(), null);
            viewRefService.rebuild(entity.getId());
            contentKindService.markForView(dto.getBusinessId(), dto.getSchema(), dto.getOverrides());
        } else {//修改：更新当前生效版本内容（版本号不变，同步刷新该版本行快照）
            var dbEntity = db.queryable(SysBizViewEntity.class).whereById(dto.getId()).firstOrNull();
            AssertUtils.isTrue(dbEntity != null, "ID[" + dto.getId() + "]不存在");
            //视图类型创建后不可变更，以库中类型覆盖请求值
            dto.setType(dbEntity.getType());
            //版本号以库中值覆盖，防止前端篡改（保存为新版本走saveViewAsNewVersion）
            dto.setVersion(dbEntity.getVersion());
            assertBaseViewRef(dto);
            validateJsonFields(dto);
            assertViewRefsExist(dto.getSchema(), dto.getOverrides());
            assertSubTableComponentBindings(dto.getSchema(), dto.getOverrides());
            assertModelOnlyFieldNames(dto.getType(), dto.getBaseViewId(), dto.getSchema(), dto.getOverrides());
            //逐字段更新：DTO 没有 maxVersion 列，整体 toEntity 会把历史最大版本号写成 null
            dbEntity.setName(dto.getName());
            dbEntity.setCode(dto.getCode());
            dbEntity.setBaseViewId(dto.getBaseViewId());
            dbEntity.setSchema(dto.getSchema());
            dbEntity.setOverrides(dto.getOverrides());
            dbEntity.setDescription(dto.getDescription());
            dbEntity.setEnable(dto.getEnable());
            if (db.updatable(dbEntity).executeRows() == 0) {
                throw new UpdateException();
            }
            syncCurrentVersionSnapshot(dbEntity);
            viewRefService.rebuild(dto.getId());
            contentKindService.markForView(dto.getBusinessId(), dto.getSchema(), dto.getOverrides());
        }
    
    }

    /**
         * 同步当前生效版本的版本行快照（缺行按当前内容补建，已有行只刷新 schema/overrides，说明保持不变）
         * <p>「更新当前版本」语义要求版本行与主表内容一致；缺行是存量数据（加版本表前创建的视图）的表现。</p>
         *
         * @param view 更新后的视图实体
         */
    void syncCurrentVersionSnapshot(SysBizViewEntity view) {

        var currentVersion = view.getVersion() == null ? 0 : view.getVersion();
        if (currentVersion <= 0) {
            return;
        }
        var row = db.queryable(SysBizViewVersionEntity.class)
                .where(v -> v.viewId().eq(view.getId()))
                .where(v -> v.version().eq(currentVersion))
                .firstOrNull();
        if (row == null) {
            insertViewVersionRow(view.getId(), currentVersion, view.getSchema(), view.getOverrides(), "更新当前版本");
            return;
        }
        row.setSchema(view.getSchema());
        row.setOverrides(view.getOverrides());
        if (db.updatable(row).executeRows() == 0) {
            throw new UpdateException();
        }
    
    }

    /**
         * 写入视图版本行
         *
         * @param viewId      视图ID
         * @param version     版本号
         * @param schema      该版本schema快照
         * @param overrides   该版本overrides快照
         * @param description 版本说明（可为空）
         */
    void insertViewVersionRow(Long viewId, Integer version, String schema, String overrides, String description) {

        var row = new SysBizViewVersionEntity();
        //显式取号：版本行不依赖拦截器隐式回填主键
        row.setId(IdUtils.getId());
        row.setViewId(viewId);
        row.setVersion(version);
        row.setSchema(schema);
        row.setOverrides(overrides);
        row.setDescription(description);
        if (db.insertable(row).executeRows() == 0) {
            throw new InsertException();
        }
    
    }

    /**
         * 读取视图版本表现存最大版本号
         *
         * @param viewId 视图ID
         * @return 最大版本号（无版本行为0）
         */
    int maxViewVersionRow(Long viewId) {

        var row = db.queryable(SysBizViewVersionEntity.class)
                .where(v -> v.viewId().eq(viewId))
                .orderBy(v -> v.version().desc())
                .select(v -> v.FETCHER.version())
                .firstOrNull();
        return row == null || row.getVersion() == null ? 0 : row.getVersion();
    
    }

    /**
         * 校验视图引用的模型/字段仍然存在（保存前拦截失效绑定）
         * <p>modelId/modelFieldId 是精确绑定信号，指向的模型/字段被删除后页面渲染会直接报错，故保存时拦截；
         * field 键名为弱信号（同名键可能来自无关配置），不校验避免误拦。已删字段按逻辑删除查询不到名称，提示只能落到ID。
         * modelFieldId 还会承载子表类组件的整表绑定（值为子模型ID），字段表查不到时回查模型表放行。</p>
         *
         * @param schema    视图页面结构JSON
         * @param overrides 普通视图增量覆盖JSON（可为null）
         */
    void assertViewRefsExist(String schema, String overrides) {

        var signals = RefSignalScanner.scanView(schema, overrides);
        if (signals.isEmpty()) {
            return;
        }
        //过滤非纯数字串（设计器写入的是字符串雪花ID，杂讯值跳过）；批量查库取仍存在的，差集即失效引用
        var modelIds = signals.modelIds().stream().filter(s -> s.matches("\\d+")).map(Long::valueOf).toList();
        if (!modelIds.isEmpty()) {
            var existIds = query(m -> m.id().in(modelIds)).select(m -> m.id()).toList();
            var missing = modelIds.stream().filter(id -> !existIds.contains(id)).map(String::valueOf).toList();
            AssertUtils.isEmpty(missing, "视图引用的数据模型已不存在（ID：" + String.join("、", missing) + "），请检查页面组件绑定后重试");
        }
        var fieldIds = signals.fieldIds().stream().filter(s -> s.matches("\\d+")).map(Long::valueOf).toList();
        if (!fieldIds.isEmpty()) {
            var existFieldIds = db.queryable(SysBizDataModelFieldEntity.class).where(f -> f.id().in(fieldIds))
                    .select(f -> f.id()).toList();
            var missingFields = fieldIds.stream().filter(id -> !existFieldIds.contains(id)).toList();
            if (!missingFields.isEmpty()) {
                //回查模型表：命中说明是子表类组件的整表绑定（modelFieldId 承载子模型ID），视为仍存在
                var existModelIds = query(m -> m.id().in(missingFields)).select(m -> m.id()).toList();
                var trulyMissing = missingFields.stream().filter(id -> !existModelIds.contains(id)).map(String::valueOf).toList();
                AssertUtils.isEmpty(trulyMissing, "视图引用的模型字段已不存在（ID：" + String.join("、", trulyMissing) + "，可能已被删除），请更换组件绑定后重试");
            }
        }
    
    }

    /**
         * 校验子表类组件（动态行/卡片列表）的绑定范围：仅支持一对多（ONE_TO_MANY）明细表整表或数组类型字段
         * <p>整表绑定值是子模型ID、字段绑定值是字段ID，均以 modelFieldId 承载；两者都不存在的失效ID
         * 由 {@link #assertViewRefsExist} 拦截，本校验只判「已存在的绑定是否在允许范围内」。</p>
         *
         * @param schema    视图页面结构JSON
         * @param overrides 普通视图增量覆盖JSON（可为null）
         */
    void assertSubTableComponentBindings(String schema, String overrides) {

        var bindings = new ArrayList<SubTableBinding>();
        walkSubTableBindings(JsonUtils.deserialize(schema), bindings);
        if (StringUtils.isNotEmpty(overrides)) {
            walkSubTableBindings(JsonUtils.deserialize(overrides), bindings);
        }
        if (bindings.isEmpty()) {
            return;
        }
        var ids = bindings.stream().map(binding -> Long.valueOf(binding.bindingId())).distinct().toList();
        var fieldTypeById = new HashMap<Long, String>();
        db.queryable(SysBizDataModelFieldEntity.class).where(f -> f.id().in(ids)).toList()
                .forEach(field -> fieldTypeById.put(field.getId(), field.getType()));
        var missingIds = ids.stream().filter(id -> !fieldTypeById.containsKey(id)).toList();
        var modelById = new HashMap<Long, SysBizDataModelEntity>();
        if (!missingIds.isEmpty()) {
            query(m -> m.id().in(missingIds)).toList().forEach(model -> modelById.put(model.getId(), model));
        }
        for (var binding : bindings) {
            var id = Long.valueOf(binding.bindingId());
            var error = "组件[" + binding.componentLabel() + "]仅支持绑定一对多明细表或数组类型字段，请更换组件绑定后重试";
            var fieldType = fieldTypeById.get(id);
            if (fieldType != null) {
                AssertUtils.isTrue(isArrayType(fieldType), error);
                continue;
            }
            var model = modelById.get(id);
            if (model != null) {
                AssertUtils.isTrue(MODEL_TYPE_SUB.equals(model.getModelType()) && MODEL_RELATION_ONE_TO_MANY.equals(model.getRelation()), error);
            }
        }
    
    }

    /**
         * 深度遍历组件 JSON 树，收集子表类组件的绑定信号（type 命中且 modelFieldId 为纯数字字符串）
         *
         * @param node   当前 JSON 节点
         * @param result 收集结果
         */
    void walkSubTableBindings(Object node, List<SubTableBinding> result) {

        if (node instanceof Map<?, ?> map) {
            Object type = map.get("type");
            Object modelFieldId = map.get("modelFieldId");
            if (type instanceof String typeText && SUB_TABLE_COMPONENT_TYPES.contains(typeText)
                    && modelFieldId instanceof String bindingId && bindingId.matches("\\d+")) {
                Object label = map.get("label");
                result.add(new SubTableBinding(label instanceof String labelText ? labelText : typeText, bindingId));
            }
            for (var value : map.values()) {
                walkSubTableBindings(value, result);
            }
        } else if (node instanceof List<?> list) {
            for (var item : list) {
                walkSubTableBindings(item, result);
            }
        }
    
    }

    /**
         * 校验业务视图的控件字段名只能来自数据模型：字段名非空的控件必须绑定 modelFieldId，
         * 且字段名必须与绑定目标的键完全一致（字段取 fieldKey，子表整表绑定的子模型取 code）；
         * 绑定目标已删除同样阻断。
         *
         * <p>普通视图只存相对基础视图的 overrides 差异，单看差异片段无法判断最终字段名，
         * 故先按前端同款规则（{@link #applyViewOverrides}）与基础视图当前 schema 合并，再校验合并结果；
         * 基础视图直接校验自身 schema。</p>
         *
         * @param viewType   视图类型（base_* 为基础视图，其余按普通视图处理）
         * @param baseViewId 基础视图ID（普通视图使用）
         * @param schema     视图页面结构JSON
         * @param overrides  普通视图增量覆盖JSON（可为null）
         */
    void assertModelOnlyFieldNames(String viewType, Long baseViewId, String schema, String overrides) {

        Map<String, Object> merged;
        if (viewType != null && !viewType.startsWith("base_") && baseViewId != null) {
            var baseView = db.queryable(SysBizViewEntity.class).whereById(baseViewId).firstOrNull();
            merged = baseView == null
                    ? parseSchema(schema, "")
                    : applyViewOverrides(parseSchema(baseView.getSchema(), baseView.getName()), parseOverridesMap(overrides));
        } else {
            merged = parseSchema(schema, "");
        }
        var bindings = new ArrayList<FieldNameBinding>();
        BizDesignValidationSupport.collectFieldNameBindings(merged.get("components"), bindings);
        if (bindings.isEmpty()) {
            return;
        }
        BizDesignValidationSupport.assertFieldNameBindings(bindings, resolveBindingKeys(bindings));
    
    }

    /**
         * 解析绑定目标ID对应的期望字段名：字段ID取字段键，子表整表绑定的子模型ID取模型 code
         * （与前端 DataModel.fieldKey 同源）。
         *
         * @param bindings 绑定信号列表
         * @return 绑定目标ID到期望字段名的映射；字段与模型均不存在的ID不出现
         */
    Map<Long, String> resolveBindingKeys(List<FieldNameBinding> bindings) {

        var ids = bindings.stream().map(FieldNameBinding::modelFieldId)
                .filter(Objects::nonNull).distinct().sorted().toList();
        var keys = new HashMap<Long, String>();
        if (ids.isEmpty()) {
            return keys;
        }
        modelMetaService.getFieldKeys(ids).forEach((id, fieldKey) -> keys.put(Long.valueOf(id), fieldKey));
        var modelIds = ids.stream().filter(id -> !keys.containsKey(id)).toList();
        if (!modelIds.isEmpty()) {
            db.queryable(SysBizDataModelEntity.class).where(m -> m.id().in(modelIds)).toList()
                    .forEach(model -> {
                        if (model.getCode() != null) {
                            keys.put(model.getId(), model.getCode());
                        }
                    });
        }
        return keys;
    
    }

    /**
         * 校验普通视图必须选择同一业务下存在的基础视图，且类型平台与基础视图一致；基础视图不允许挂 baseViewId
         */
    void assertBaseViewRef(SysBizViewDTO dto) {

        if (dto.getType().startsWith("base_")) {
            dto.setBaseViewId(null);
            return;
        }
        AssertUtils.notNull(dto.getBaseViewId(), "普通视图必须选择基础视图");
        var baseView = db.queryable(SysBizViewEntity.class).whereById(dto.getBaseViewId()).firstOrNull();
        AssertUtils.isTrue(baseView != null && baseView.getType().startsWith("base_"), "选择的基础视图不存在或不是基础视图");
        //普通视图类型必须与基础视图平台一致（base_pc→pc、base_mobile→mobile、base_all→all）
        String expectedType = baseView.getType().substring("base_".length());
        AssertUtils.isTrue(expectedType.equals(dto.getType()),
                "视图类型必须与基础视图平台一致（基础视图[" + baseView.getType() + "]对应[" + expectedType + "]）");
    
    }

    /**
         * schema / overrides 非空时校验必须是合法JSON
         */
    void validateJsonFields(SysBizViewDTO dto) {

        validateJsonFields(dto.getSchema(), dto.getOverrides());
    
    }

    /**
         * schema / overrides 非空时校验必须是合法JSON
         */
    void validateJsonFields(String schema, String overrides) {

        if (StringUtils.isNotEmpty(schema)) {
            AssertUtils.isTrue(JsonUtils.isEffective(schema), "视图结构schema不是合法的JSON");
        }
        if (StringUtils.isNotEmpty(overrides)) {
            AssertUtils.isTrue(JsonUtils.isEffective(overrides), "视图差异overrides不是合法的JSON");
        }
    
    }

    Map<String, Object> getViewSchema(@NotNull(message = "视图ID不能为空") Long viewId) {

        var view = db.queryable(SysBizViewEntity.class).whereById(viewId).firstOrNull();
        if (view == null) {
            throw new BusinessException(404, "视图不存在");
        }
        return buildViewSchema(view, view.getSchema(), view.getOverrides());
    
    }

    Map<String, Object> getViewSchemaByCode(@NotNull(message = "业务ID不能为空") Long businessId,
                                                   @NotBlank(message = "视图编码不能为空") String code,
                                                   Integer version) {

        var view = db.queryable(SysBizViewEntity.class)
                .where(v -> v.businessId().eq(businessId))
                .where(v -> v.code().eq(code))
                .firstOrNull();
        if (view == null) {
            throw new BusinessException(404, "视图不存在");
        }
        String schema = view.getSchema();
        String overrides = view.getOverrides();
        //指定历史版本：从版本表取快照（最新版本内容保存在主表）
        if (version != null && version > 0 && !version.equals(view.getVersion())) {
            var ver = db.queryable(SysBizViewVersionEntity.class)
                    .where(v -> v.viewId().eq(view.getId()))
                    .where(v -> v.version().eq(version))
                    .firstOrNull();
            if (ver == null) {
                throw new BusinessException(404, "视图版本[" + version + "]不存在");
            }
            schema = ver.getSchema();
            overrides = ver.getOverrides();
        }
        return buildViewSchema(view, schema, overrides);
    
    }

    /**
         * 按视图类型构建合并后Schema：基础视图返回自身schema；
         * 普通视图取基础视图（baseViewId）当前schema + 指定overrides 合并
         * 注：历史普通视图版本与基础视图当前schema合并，不还原历史基础视图（可接受，保持简单）
         */
    Map<String, Object> buildViewSchema(SysBizViewEntity view, String schema, String overrides) {

        if (view.getType() != null && view.getType().startsWith("base_")) {//基础视图返回自身schema
            return parseSchema(schema, view.getName());
        }
        //普通视图：基础schema + overrides 合并
        Map<String, Object> baseSchema = new LinkedHashMap<>();
        if (view.getBaseViewId() != null) {
            var baseView = db.queryable(SysBizViewEntity.class).whereById(view.getBaseViewId()).firstOrNull();
            if (baseView != null) {
                baseSchema = parseSchema(baseView.getSchema(), baseView.getName());
            }
        }
        return applyViewOverrides(baseSchema, parseOverridesMap(overrides));
    
    }

    /**
         * 解析overrides字符串为Map结构；为空或解析失败时返回null
         */
    Map<String, Object> parseOverridesMap(String overrides) {

        if (StringUtils.isEmpty(overrides)) {
            return null;
        }
        try {
            Object parsed = JsonUtils.deserialize(overrides);
            if (parsed instanceof Map<?, ?> map) {
                return BizDesignSupport.castMap(map);
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    
    }

    void saveViewAsNewVersion(@Validated @NotNull(message = "请求参数不能为空") SysBizViewDTO dto) {

        AssertUtils.notNull(dto.getId(), "视图ID不能为空");
        var view = db.queryable(SysBizViewEntity.class).whereById(dto.getId()).firstOrNull();
        AssertUtils.isTrue(view != null, "视图不存在");
        modelService.assertBusinessMutable(view.getBusinessId(), "保存视图为新版本");
        validateJsonFields(dto);
        assertViewRefsExist(dto.getSchema(), dto.getOverrides());
        assertSubTableComponentBindings(dto.getSchema(), dto.getOverrides());
        assertModelOnlyFieldNames(view.getType(), view.getBaseViewId(), dto.getSchema(), dto.getOverrides());
        //存量视图可能缺当前生效版本的版本行：先按主表当前内容补建（已有行绝不改写）
        var currentVersion = view.getVersion() == null ? 0 : view.getVersion();
        if (currentVersion > 0 && !versionRowExists(view.getId(), currentVersion)) {
            insertViewVersionRow(view.getId(), currentVersion, view.getSchema(), view.getOverrides(), null);
        }
        //本次提交内容写为新版本行，主表切到新版本
        var next = VersionUtils.nextVersion(view.getMaxVersion(), view.getVersion(), maxViewVersionRow(view.getId()));
        insertViewVersionRow(view.getId(), next, dto.getSchema(), dto.getOverrides(), dto.getVersionDescription());
        view.setVersion(next);
        view.setMaxVersion(next);
        view.setSchema(dto.getSchema());
        view.setOverrides(dto.getOverrides());
        //页面名称变更同步视图名称（与addOrUpdateView行为一致）
        if (StringUtils.isNotEmpty(dto.getName())) {
            view.setName(dto.getName());
        }
        if (db.updatable(view).executeRows() == 0) {
            throw new UpdateException();
        }
        viewRefService.rebuild(view.getId());
        contentKindService.markForView(view.getBusinessId(), dto.getSchema(), dto.getOverrides());
    
    }

    void restoreViewVersion(@NotNull(message = "视图ID不能为空") Long viewId,
                                   @NotNull(message = "版本号不能为空") Integer version) {

        var view = db.queryable(SysBizViewEntity.class).whereById(viewId).firstOrNull();
        AssertUtils.isTrue(view != null, "视图不存在");
        modelService.assertBusinessMutable(view.getBusinessId(), "恢复视图版本");
        var ver = db.queryable(SysBizViewVersionEntity.class)
                .where(v -> v.viewId().eq(viewId))
                .where(v -> v.version().eq(version))
                .firstOrNull();
        AssertUtils.isTrue(ver != null, "版本[" + version + "]不存在");
        AssertUtils.isFalse(Objects.equals(view.getVersion(), version), "版本[" + version + "]已是当前生效版本");
        //恢复内容可能来自旧绑定：重放完整校验，失效引用阻止切换
        validateJsonFields(ver.getSchema(), ver.getOverrides());
        assertViewRefsExist(ver.getSchema(), ver.getOverrides());
        assertSubTableComponentBindings(ver.getSchema(), ver.getOverrides());
        assertModelOnlyFieldNames(view.getType(), view.getBaseViewId(), ver.getSchema(), ver.getOverrides());
        var restore = new SysBizViewDTO();
        restore.setBusinessId(view.getBusinessId());
        restore.setName(view.getName());
        restore.setCode(view.getCode());
        restore.setType(view.getType());
        restore.setBaseViewId(view.getBaseViewId());
        restore.setSchema(ver.getSchema());
        restore.setOverrides(ver.getOverrides());
        restore.setEnable(view.getEnable());
        assertBaseViewRef(restore);
        view.setSchema(ver.getSchema());
        view.setOverrides(ver.getOverrides());
        view.setVersion(version);
        if (db.updatable(view).executeRows() == 0) {
            throw new UpdateException();
        }
        viewRefService.rebuild(viewId);
        contentKindService.markForView(view.getBusinessId(), ver.getSchema(), ver.getOverrides());
    
    }

    void deleteViewVersion(@NotNull(message = "视图ID不能为空") Long viewId,
                                  @NotNull(message = "版本号不能为空") Integer version) {

        var view = db.queryable(SysBizViewEntity.class).whereById(viewId).firstOrNull();
        AssertUtils.isTrue(view != null, "视图不存在");
        modelService.assertBusinessMutable(view.getBusinessId(), "删除视图版本");
        AssertUtils.isFalse(Objects.equals(view.getVersion(), version), "当前生效版本[" + version + "]不允许删除");
        //被流程/页面/视图钉住的版本删掉会让这些配置渲染失败：列出引用方并阻止
        var references = viewVersionRefScanner.findReferences(view.getBusinessId(), view.getCode(), version, viewId);
        AssertUtils.isEmpty(references, "版本[" + version + "]被以下配置引用，无法删除：" + String.join("；", references));
        var rows = db.deletable(SysBizViewVersionEntity.class)
                .where(v -> v.viewId().eq(viewId))
                .where(v -> v.version().eq(version))
                .executeRows();
        AssertUtils.isTrue(rows > 0, "版本[" + version + "]不存在");
        viewRefService.rebuild(viewId);
        contentKindService.markForView(view.getBusinessId(), view.getSchema(), view.getOverrides());
    
    }

    void deleteView(@NotNull(message = "视图ID不能为空") Long viewId) {

        var view = db.queryable(SysBizViewEntity.class).whereById(viewId).firstOrNull();
        AssertUtils.isTrue(view != null, "视图[" + viewId + "]不存在");
        modelService.assertBusinessMutable(view.getBusinessId(), "删除视图");
        //整视图删除会带走全部版本：派生/工作流/打印模板/动态页面/其他视图的任一引用都阻止删除
        var references = viewVersionRefScanner.findWholeViewReferences(view.getBusinessId(), viewId, view.getCode());
        AssertUtils.isEmpty(references, "视图[" + view.getName() + "]被以下配置引用，无法删除：" + String.join("；", references));
        db.deletable(SysBizViewVersionEntity.class)
                .where(v -> v.viewId().eq(viewId))
                .executeRows();
        if (db.deletable(SysBizViewEntity.class).whereById(viewId).executeRows() == 0) {
            throw new DeleteException();
        }
        //视图已逻辑删除后重建信号即清行（内容类型标记是单调置位语义，无需撤销）
        viewRefService.rebuild(viewId);
    
    }

    /**
         * 判断视图版本行是否存在
         *
         * @param viewId  视图ID
         * @param version 版本号
         * @return true=该版本行已存在
         */
    boolean versionRowExists(Long viewId, Integer version) {

        return db.queryable(SysBizViewVersionEntity.class)
                .where(v -> v.viewId().eq(viewId))
                .where(v -> v.version().eq(version))
                .any();
    
    }

    VersionListDTO<SysBizViewVersionDTO> getViewVersions(@Validated @NotNull(message = "查询参数不能为空") BizViewVersionPageQuery query) {

        var view = db.queryable(SysBizViewEntity.class).whereById(query.getViewId()).firstOrNull();
        AssertUtils.isTrue(view != null, "视图不存在");
        var page = db.queryable(SysBizViewVersionEntity.class)
                .where(v -> v.viewId().eq(query.getViewId()))
                .orderBy(v -> v.version().desc())
                .select(SysBizViewVersionDTO.class)
                .toPageResult(query.getPageNum(), query.getPageSize());
        var result = new VersionListDTO<SysBizViewVersionDTO>();
        result.setCurrentVersion(view.getVersion() == null ? 0 : view.getVersion());
        result.setLatestVersion(VersionUtils.latestVersion(view.getVersion(), maxViewVersionRow(view.getId())));
        var rows = page.getData();
        fillViewVersionCreatorNames(rows);
        result.setList(rows);
        result.setTotal(page.getTotal());
        result.setPageNum((long) query.getPageNum());
        result.setPageSize((long) query.getPageSize());
        return result;
    
    }

    /**
         * 回填视图版本行发布人姓名
         *
         * @param rows 版本行
         */
    void fillViewVersionCreatorNames(List<SysBizViewVersionDTO> rows) {

        var ids = rows.stream().map(SysBizViewVersionDTO::getCreateBy)
                .filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return;
        }
        var nameById = userService.getByIds(ids, null).stream()
                .collect(Collectors.toMap(SimpleSysUserDTO::getId, SimpleSysUserDTO::getName, (a, _) -> a));
        rows.forEach(row -> row.setCreateByName(nameById.get(row.getCreateBy())));
    
    }

    Map<String, Object> parseSchema(String schema, String viewName) {

        if (StringUtils.isNotEmpty(schema)) {
            try {
                Object parsed = JsonUtils.deserialize(schema);
                if (parsed instanceof Map<?, ?> map) {
                    return BizDesignSupport.castMap(map);
                }
            } catch (Exception ignored) {
                //解析失败走兜底
            }
        }
        Map<String, Object> fallback = new LinkedHashMap<>();
        fallback.put("pageName", viewName);
        fallback.put("components", new ArrayList<>());
        return fallback;
    
    }

    /**
         * 深拷贝任意JSON结构值
         */
    Object cloneValue(Object value) {

        if (value instanceof Map<?, ?> map) {
            Map<String, Object> clone = new LinkedHashMap<>();
            map.forEach((key, val) -> clone.put((String) key, cloneValue(val)));
            return clone;
        }
        if (value instanceof List<?> list) {
            List<Object> clone = new ArrayList<>(list.size());
            list.forEach(val -> clone.add(cloneValue(val)));
            return clone;
        }
        return value;
    
    }

    /**
         * 在页面组件树中按ID查找组件（仅遍历主children树）
         */
    Map<String, Object> findComponentById(Map<String, Object> schema, String id) {

        Object components = schema.get("components");
        if (components instanceof List<?> list) {
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> map)) {
                    continue;
                }
                if (id.equals(map.get("id"))) {
                    return BizDesignSupport.castMap(map);
                }
                Map<String, Object> found = findComponentById(BizDesignSupport.castMap(map), id);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    
    }

    /**
         * 从页面组件树中按ID删除组件（连同其子树）
         */
    @SuppressWarnings("unchecked")
    boolean removeComponentById(Map<String, Object> schema, String id) {

        Object components = schema.get("components");
        if (components instanceof List<?> rawList) {
            List<Object> list = (List<Object>) rawList;
            for (int i = 0; i < list.size(); i++) {
                Object item = list.get(i);
                if (!(item instanceof Map<?, ?> map)) {
                    continue;
                }
                if (id.equals(map.get("id"))) {
                    list.remove(i);
                    return true;
                }
                if (removeComponentById(BizDesignSupport.castMap(map), id)) {
                    return true;
                }
            }
        }
        return false;
    
    }

    /**
         * 构建组件ID → 组件对象 的映射（仅遍历主children树）
         */
    void buildComponentMap(Map<String, Object> schema, Map<String, Map<String, Object>> map) {

        Object components = schema.get("components");
        if (components instanceof List<?> list) {
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> comp)) {
                    continue;
                }
                Map<String, Object> compMap = BizDesignSupport.castMap(comp);
                map.put((String) compMap.get("id"), compMap);
                buildComponentMap(compMap, map);
            }
        }
    
    }

    /**
         * 合并：基础schema + 覆盖配置 → 最终schema
         * 步骤：clone → 删removed → 应用page → 应用modified → 追加added → 应用order
         */
    @SuppressWarnings("unchecked")
    Map<String, Object> applyViewOverrides(Map<String, Object> base, Map<String, Object> overrides) {

        Map<String, Object> result = BizDesignSupport.castMap(cloneValue(base));
        if (overrides == null || overrides.isEmpty()) {
            return result;
        }
        //1. 删除removed
        if (overrides.get("removed") instanceof List<?> removedList) {
            for (Object id : removedList) {
                removeComponentById(result, String.valueOf(id));
            }
        }
        //2. 应用页面级覆盖（pageProps浅合并，其余键替换）
        if (overrides.get("page") instanceof Map<?, ?> pageMap) {
            for (Map.Entry<?, ?> entry : pageMap.entrySet()) {
                String key = String.valueOf(entry.getKey());
                Object value = entry.getValue();
                if ("pageProps".equals(key) && result.get(key) instanceof Map<?, ?> targetMap && value instanceof Map<?, ?> valueMap) {
                    BizDesignSupport.castMap(targetMap).putAll(BizDesignSupport.castMap(cloneValue(valueMap)));
                } else {
                    result.put(key, cloneValue(value));
                }
            }
        }
        //3. 应用属性覆盖（props/style浅合并，其余键替换）
        if (overrides.get("modified") instanceof Map<?, ?> modifiedMap) {
            for (Map.Entry<?, ?> entry : modifiedMap.entrySet()) {
                Map<String, Object> comp = findComponentById(result, String.valueOf(entry.getKey()));
                if (comp == null || !(entry.getValue() instanceof Map<?, ?> patchMap)) {
                    continue;
                }
                for (Map.Entry<?, ?> patchEntry : patchMap.entrySet()) {
                    String key = String.valueOf(patchEntry.getKey());
                    Object value = patchEntry.getValue();
                    if (("props".equals(key) || "style".equals(key)) && comp.get(key) instanceof Map<?, ?> targetMap && value instanceof Map<?, ?> valueMap) {
                        BizDesignSupport.castMap(targetMap).putAll(BizDesignSupport.castMap(cloneValue(valueMap)));
                    } else {
                        comp.put(key, cloneValue(value));
                    }
                }
            }
        }
        //4. 追加新增组件（放入父容器children或根列表，精确位置由order决定）
        if (overrides.get("added") instanceof List<?> addedList) {
            for (Object item : addedList) {
                if (!(item instanceof Map<?, ?> itemMap) || !(itemMap.get("component") instanceof Map<?, ?> compMap)) {
                    continue;
                }
                Map<String, Object> clone = BizDesignSupport.castMap(cloneValue(compMap));
                Object parentId = itemMap.get("parentId");
                if (parentId != null) {
                    Map<String, Object> parent = findComponentById(result, String.valueOf(parentId));
                    if (parent != null) {
                        List<Object> children = (List<Object>) parent.computeIfAbsent("children", _ -> new ArrayList<>());
                        children.add(clone);
                    }
                } else {
                    List<Object> components = (List<Object>) result.computeIfAbsent("components", _ -> new ArrayList<>());
                    components.add(clone);
                }
            }
        }
        //5. 应用顺序快照（先一次性解析所有目标组件引用，再逐个容器重建children，避免跨容器移动时组件丢失）
        if (overrides.get("order") instanceof Map<?, ?> orderMap && !orderMap.isEmpty()) {
            Map<String, Map<String, Object>> idMap = new LinkedHashMap<>();
            buildComponentMap(result, idMap);
            for (Map.Entry<?, ?> entry : orderMap.entrySet()) {
                String containerId = String.valueOf(entry.getKey());
                List<Object> children = new ArrayList<>();
                if (entry.getValue() instanceof List<?> childIds) {
                    for (Object childId : childIds) {
                        Map<String, Object> comp = idMap.get(String.valueOf(childId));
                        if (comp != null) {
                            children.add(comp);
                        }
                    }
                }
                if (OVERRIDE_ROOT_ID.equals(containerId)) {
                    result.put("components", children);
                } else {
                    Map<String, Object> container = idMap.get(containerId);
                    if (container != null) {
                        container.put("children", children);
                    }
                }
            }
        }
        return result;
    
    }
}

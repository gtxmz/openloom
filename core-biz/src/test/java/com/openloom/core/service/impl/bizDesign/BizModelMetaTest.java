package com.openloom.core.service.impl.bizDesign;

import com.openloom.common.constant.CacheKey;
import com.openloom.common.utils.JsonUtils;
import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;
import com.openloom.core.domain.bizDesign.ModelIndex;
import com.openloom.core.domain.bizDesign.ModelMeta;
import com.openloom.core.domain.bizDesign.SysBizDataModelEntity;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import com.openloom.core.domain.bizDesign.SysBizViewDTO;
import org.junit.jupiter.api.Test;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.impl.bizData.BizDataService;
import com.openloom.core.service.impl.bizDesign.BizDesignService;
import com.openloom.core.service.impl.bizDesign.BizModelMetaService;

/**
 * 引擎侧模型元数据缓存的防漂移钉子：组装顺序契约、JSON 序列化兼容、缓存注解失效矩阵。
 *
 * <p>背景：BizDataService 的四个元数据 loader 全部转由 BizModelMetaService 聚合缓存供给，
 * 缓存一旦陈旧（失效注解矩阵被改动）或组装顺序漂移（sort/id 升序契约被破坏），
 * 业务列表/表单的字段顺序与内容会静默出错。这些语义无需数据库与容器，必须钉死在单测里。</p>
 *
 * <p>反射断言覆盖两类注解：BizModelMetaService 的 @Cache（key 前缀与 tags 组合）、
 * BizDesignService 侧 5 处根事务方法的 @CacheRemove（模型行/字段行写入的失效钩子，P0.1 修复项）。
 * 注解挂在实现类方法上（Solon 对实现类生成代理），故从实现类取。</p>
 */
class BizModelMetaTest {

    // ===================== 组装契约 =====================

    /**
     * fields 按 sort 升序、subModels 按 id 升序：字段顺序决定表单/列表列序，子表顺序决定明细渲染次序，
     * 乱序输入必须被组装函数收拢，不能依赖数据源返回顺序。
     */
    @Test
    void assembleSortsFieldsBySortAndSubModelsById() {
        var model = model(1L);
        var meta = BizModelMetaService.assemble(model,
                List.of(field(101L, 3), field(102L, 1), field(103L, 2)),
                List.of(subModel(13L), subModel(11L), subModel(12L)));
        assertSame(model, meta.getModel());
        assertEquals(List.of(102L, 103L, 101L), ids(meta.getFields()));
        assertEquals(List.of(11L, 12L, 13L),
                meta.getSubModels().stream().map(SysBizDataModelEntity::getId).toList());
    }

    /**
     * sort 为 null 的字段行排最后：排序契约显式定义 null 次序，不依赖各数据库方言对 null 的排序差异
     * （MySQL 排最前/Oracle 排最后），缓存后顺序跨数据源一致。
     */
    @Test
    void nullSortFieldsGoLast() {
        var meta = BizModelMetaService.assemble(model(1L),
                List.of(field(201L, null), field(202L, 1)),
                List.of());
        assertEquals(List.of(202L, 201L), ids(meta.getFields()));
    }

    /**
     * 入参列表为 null 时落为空列表：getModelFields/getSubModels 对「模型存在但无字段/无子表」
     * 返回空列表而非 null，调用方普遍直接 stream 遍历，null 会 NPE。
     */
    @Test
    void nullInputsLandAsEmptyLists() {
        var meta = BizModelMetaService.assemble(model(1L), null, null);
        assertNotNull(meta);
        assertNotNull(meta.getFields());
        assertTrue(meta.getFields().isEmpty());
        assertNotNull(meta.getSubModels());
        assertTrue(meta.getSubModels().isEmpty());
    }

    // ===================== JSON 序列化兼容 =====================

    /**
     * Meta 经 JSON 往返后结构完整、顺序保持：ICacheService 两实现（Redis/Caffeine）存取均为
     * JSON 序列化往返，嵌套实体（含 indexes 这类复杂字段）与列表顺序必须在往返中不失真。
     */
    @Test
    void metaSurvivesJsonRoundTrip() {
        var index = new ModelIndex();
        index.setName("idx_demo");
        index.setUnique(false);
        index.setColumns(List.of("name", "qty"));
        var model = model(1L);
        model.setIndexes(List.of(index));
        var meta = BizModelMetaService.assemble(model,
                List.of(field(101L, 2), field(102L, 1)),
                List.of(subModel(12L), subModel(11L)));
        ModelMeta back = JsonUtils.deserialize(JsonUtils.serialize(meta), ModelMeta.class);
        assertNotNull(back);
        assertEquals(1L, back.getModel().getId().longValue());
        assertEquals("biz_demo", back.getModel().getCode());
        assertEquals(1, back.getModel().getIndexes().size());
        assertEquals("idx_demo", back.getModel().getIndexes().get(0).getName());
        assertEquals(List.of("name", "qty"), back.getModel().getIndexes().get(0).getColumns());
        assertEquals(List.of(102L, 101L), ids(back.getFields()));
        assertEquals(List.of(11L, 12L),
                back.getSubModels().stream().map(SysBizDataModelEntity::getId).toList());
    }

    // ===================== 失效矩阵（反射） =====================

    /**
     * Meta 缓存注解的 key 前缀与 tags 组合：keys 必须站上两个设计侧失效 tag
     * （模型行变更清 LIST、字段行变更清 FIELD_LIST），主模型键还须随业务变更清（BUSINESS）。
     * 注解被改动（漏 tag/改前缀）时缓存将静默陈旧，这里直接把组合钉死。
     */
    @Test
    void metaCacheAnnotationsCarryExpectedKeysAndTags() throws Exception {
        var getMeta = BizModelMetaService.class.getMethod("getMeta", Long.class).getAnnotation(Cache.class);
        assertNotNull(getMeta, "getMeta 缺少 @Cache：引擎 loader 将回落裸查");
        assertEquals(CacheKey.BIZ_MODEL_META + "${modelId}", getMeta.key());
        assertTrue(tagsOf(getMeta.tags()).containsAll(
                        List.of(CacheKey.BIZ_MODEL_LIST_TAG, CacheKey.BIZ_MODEL_FIELD_LIST_TAG)),
                "getMeta 的 tags 缺设计侧失效 tag，模型/字段行变更后 Meta 将陈旧");

        var getMainMeta = BizModelMetaService.class.getMethod("getMainMeta", Long.class).getAnnotation(Cache.class);
        assertNotNull(getMainMeta, "getMainMeta 缺少 @Cache：引擎 loader 将回落裸查");
        assertEquals(CacheKey.BIZ_MODEL_META_BY_BUSINESS + "${businessId}", getMainMeta.key());
        assertTrue(tagsOf(getMainMeta.tags()).containsAll(List.of(
                        CacheKey.BIZ_MODEL_LIST_TAG, CacheKey.BIZ_MODEL_FIELD_LIST_TAG, CacheKey.BUSINESS_TAG)),
                "getMainMeta 的 tags 缺失效 tag，模型/字段/业务行变更后主模型 Meta 将陈旧");
    }

    /**
     * 设计侧 6 处根事务方法的 @CacheRemove 失效矩阵（P0.1 修复项，防回退）：
     * 模型/字段行的写入全部发生在 BizDesignService，任何一处在注解上漏掉对应 tag，
     * 引擎侧 Meta 就会在「改字段/改视图/同步模型」后保持陈旧（最坏：按旧列集合写数据）。
     */
    @Test
    void designSideInvalidationCoversMetaTags() throws Exception {
        assertTrue(tagsOf(cacheRemoveOf("syncDataModelTable", Long.class).tags())
                        .containsAll(List.of(CacheKey.BIZ_MODEL_LIST_TAG, CacheKey.BIZ_MODEL_FIELD_LIST_TAG)),
                "syncDataModelTable tags 缺 LIST/FIELD_LIST：同步模型后 Meta 陈旧");
        assertTrue(tagsOf(cacheRemoveOf("rebuildViewRefs", boolean.class).tags())
                        .contains(CacheKey.BIZ_MODEL_FIELD_LIST_TAG),
                "rebuildViewRefs tags 缺 FIELD_LIST：重建视图引用后 contentKind 口径的 Meta 陈旧");
        assertTrue(tagsOf(cacheRemoveOf("addOrUpdateView", SysBizViewDTO.class).tags())
                        .contains(CacheKey.BIZ_MODEL_FIELD_LIST_TAG),
                "addOrUpdateView tags 缺 FIELD_LIST：保存视图后 contentKind 口径的 Meta 陈旧");
        assertTrue(tagsOf(cacheRemoveOf("saveViewAsNewVersion", SysBizViewDTO.class).tags())
                        .contains(CacheKey.BIZ_MODEL_FIELD_LIST_TAG),
                "saveViewAsNewVersion tags 缺 FIELD_LIST：存新版本后 contentKind 口径的 Meta 陈旧");
        assertTrue(tagsOf(cacheRemoveOf("restoreViewVersion", Long.class, Integer.class).tags())
                        .contains(CacheKey.BIZ_MODEL_FIELD_LIST_TAG),
                "restoreViewVersion tags 缺 FIELD_LIST：恢复版本后 contentKind 口径的 Meta 陈旧");
        assertTrue(tagsOf(cacheRemoveOf("deleteViewVersion", Long.class, Integer.class).tags())
                        .contains(CacheKey.BIZ_MODEL_FIELD_LIST_TAG),
                "deleteViewVersion tags 缺 FIELD_LIST：删除版本后 contentKind 口径的 Meta 陈旧");
        assertTrue(tagsOf(cacheRemoveOf("deleteView", Long.class).tags())
                        .contains(CacheKey.BIZ_MODEL_FIELD_LIST_TAG),
                "deleteView tags 缺 FIELD_LIST：删除视图后 contentKind 口径的 Meta 陈旧");
    }

    /**
     * Meta 键前缀必须站 sys_ 开头：模型/业务雪花ID全局唯一，键不加租户前缀（getFinalKey 对 sys_ 开头
     * 不拼公司ID）；若被改成租户域键，跨租户场景下会重复回源或串读。
     */
    @Test
    void metaCacheKeyPrefixesStayGlobal() {
        assertEquals("sys_cache:biz_model:meta:", CacheKey.BIZ_MODEL_META);
        assertEquals("sys_cache:biz_model:meta:business:", CacheKey.BIZ_MODEL_META_BY_BUSINESS);
    }

    // ===================== 辅助 =====================

    private static CacheRemove cacheRemoveOf(String name, Class<?>... params) throws Exception {
        var method = BizDesignService.class.getMethod(name, params);
        var anno = method.getAnnotation(CacheRemove.class);
        assertNotNull(anno, name + " 缺少 @CacheRemove：模型/字段行写入将不清元数据缓存");
        return anno;
    }

    private static Set<String> tagsOf(String tags) {
        return Arrays.stream(tags.split(",")).map(String::trim).collect(Collectors.toSet());
    }

    private static List<Long> ids(List<SysBizDataModelFieldEntity> fields) {
        return fields.stream().map(SysBizDataModelFieldEntity::getId).toList();
    }

    private static SysBizDataModelEntity model(Long id) {
        var model = new SysBizDataModelEntity();
        model.setId(id);
        model.setBusinessId(10L);
        model.setName("演示主表");
        model.setCode("biz_demo");
        model.setModelType(BizDesignFieldConstants.MODEL_TYPE_MAIN);
        return model;
    }

    private static SysBizDataModelEntity subModel(Long id) {
        var model = new SysBizDataModelEntity();
        model.setId(id);
        model.setBusinessId(10L);
        model.setName("演示子表" + id);
        model.setCode("biz_demo_sub" + id);
        model.setModelType(BizDesignFieldConstants.MODEL_TYPE_SUB);
        model.setMainModelId(1L);
        return model;
    }

    private static SysBizDataModelFieldEntity field(Long id, Integer sort) {
        var field = new SysBizDataModelFieldEntity();
        field.setId(id);
        field.setModelId(1L);
        field.setName("字段" + id);
        field.setFieldKey("field_" + id);
        field.setType("TEXT");
        field.setSort(sort);
        return field;
    }
}

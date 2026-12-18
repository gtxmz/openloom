package com.openloom.core.service.impl.bizDesign;

import com.openloom.core.domain.bizCalc.BizCalcConfig;
import com.openloom.core.domain.bizDesign.SysBizDataModelEntity;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import com.openloom.core.support.UnsafeAllocator;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 关联取值（LOOKUP）引用反查判定口径钉子：钉住 {@code BizDesignRefScanService#calcRefType} 的四类命中路径
 * （整表按 refModelId、字段按本模型 matchField、被引用模型 refMatchField/valueField）与不命中路径，
 * 防止反查只看建模关系而漏掉同模型字段依赖，导致改名/删字段后配置静默失效。
 *
 * <p>判定为纯逻辑，不依赖注入资源，因此直接对服务实例调用私有方法。</p>
 */
class BizDesignCalcReferenceTest {

    /**
     * 被测服务（仅使用不依赖注入字段的私有方法）
     */
    private final BizDesignRefScanService service = allocate();

    /**
     * 绕开 BaseService 构造函数创建服务实例（构造函数会向 Solon 容器取数据源，纯逻辑用例无需容器）
     *
     * @return 未注入任何依赖的服务实例
     */
    private static BizDesignRefScanService allocate() {
        return UnsafeAllocator.allocate(BizDesignRefScanService.class);
    }

    /**
     * 构造模型
     *
     * @param id 模型ID
     * @return 模型实体
     */
    private static SysBizDataModelEntity model(Long id) {
        var model = new SysBizDataModelEntity();
        model.setId(id);
        model.setName("model-" + id);
        return model;
    }

    /**
     * 构造字段行
     *
     * @param modelId  所属模型ID
     * @param fieldKey 字段键
     * @return 字段实体
     */
    private static SysBizDataModelFieldEntity field(Long modelId, String fieldKey) {
        var field = new SysBizDataModelFieldEntity();
        field.setModelId(modelId);
        field.setFieldKey(fieldKey);
        field.setName(fieldKey);
        return field;
    }

    /**
     * 构造关联取值配置
     *
     * @param refModelId    被引用模型ID
     * @param matchField    本模型匹配字段
     * @param refMatchField 引用模型匹配字段
     * @param valueField    取值字段
     * @return 计算配置
     */
    private static BizCalcConfig lookup(Long refModelId, String matchField, String refMatchField, String valueField) {
        var config = new BizCalcConfig();
        config.setRefModelId(refModelId);
        config.setMatchField(matchField);
        config.setRefMatchField(refMatchField);
        config.setValueField(valueField);
        return config;
    }

    /**
     * 反射调用判定方法
     *
     * @param model       被查询的模型
     * @param targetField 被查询的字段；null 表示整表查询
     * @param row         引用方字段行
     * @param config      引用方计算配置
     * @return 引用方式；不命中返回 null
     */
    private String refType(SysBizDataModelEntity model, SysBizDataModelFieldEntity targetField,
                           SysBizDataModelFieldEntity row, BizCalcConfig config) {
        try {
            Method method = BizDesignRefScanService.class.getDeclaredMethod("calcRefType",
                    SysBizDataModelEntity.class, SysBizDataModelFieldEntity.class,
                    SysBizDataModelFieldEntity.class, BizCalcConfig.class);
            method.setAccessible(true);
            return (String) method.invoke(service, model, targetField, row, config);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void tableLevelHitsReferencedModel() {
        var target = model(100L);
        var source = field(200L, "amount");
        assertEquals("关联取值-引用模型", refType(target, null, source, lookup(100L, "order_no", "code", "price")));
    }

    @Test
    void tableLevelIgnoresOtherReferencedModel() {
        var target = model(100L);
        var source = field(200L, "amount");
        assertNull(refType(target, null, source, lookup(300L, "order_no", "code", "price")));
    }

    @Test
    void fieldHitAsLocalMatchField() {
        var target = model(100L);
        var targetField = field(100L, "order_no");
        var source = field(100L, "amount");
        assertEquals("关联取值-本模型匹配字段",
                refType(target, targetField, source, lookup(300L, "order_no", "code", "price")));
    }

    @Test
    void fieldHitAsReferencedValueField() {
        var target = model(100L);
        var targetField = field(100L, "price");
        var source = field(200L, "amount");
        assertEquals("关联取值-取值字段",
                refType(target, targetField, source, lookup(100L, "order_no", "code", "price")));
    }

    @Test
    void fieldHitAsReferencedMatchField() {
        var target = model(100L);
        var targetField = field(100L, "code");
        var source = field(200L, "amount");
        assertEquals("关联取值-引用匹配字段",
                refType(target, targetField, source, lookup(100L, "order_no", "code", "price")));
    }

    @Test
    void fieldMissWhenOtherModelUsesSameFieldKeyAsMatchField() {
        var target = model(100L);
        var targetField = field(100L, "order_no");
        var source = field(300L, "amount");
        assertNull(refType(target, targetField, source, lookup(100L, "order_no", "code", "price")));
    }

    @Test
    void fieldMissWhenReferencedModelDiffers() {
        var target = model(100L);
        var targetField = field(100L, "price");
        var source = field(200L, "amount");
        assertNull(refType(target, targetField, source, lookup(300L, "order_no", "code", "price")));
    }
}

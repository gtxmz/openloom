package com.openloom.core.service.impl.bizQuery;

import com.openloom.common.exception.ArgumentException;
import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 导出列保存校验钉子：合法引用属性合成键放行、一级字段不可见时拒绝、未登记的合成键按普通列拒绝。
 * <p>纯逻辑用例，不启动 Solon 容器、不连库。</p>
 */
class BizQueryPlanRefColumnTest {

    /**
     * 构造引用字段
     *
     * @param hidden 是否隐藏
     * @return 引用字段实体
     */
    private static SysBizDataModelFieldEntity refField(boolean hidden) {
        var field = new SysBizDataModelFieldEntity();
        field.setFieldKey("person");
        field.setName("人员");
        field.setType(BizDesignFieldConstants.FIELD_TYPE_OBJECT);
        field.setObjectSource(BizDesignFieldConstants.OBJECT_SOURCE_OTHER_MODULE);
        field.setRefModelId(100L);
        field.setHidden(hidden);
        return field;
    }

    /**
     * 构造普通文本字段
     *
     * @param key 字段键
     * @return 字段实体
     */
    private static SysBizDataModelFieldEntity textField(String key) {
        var field = new SysBizDataModelFieldEntity();
        field.setFieldKey(key);
        field.setName(key);
        field.setType(BizDesignFieldConstants.FIELD_TYPE_TEXT);
        return field;
    }

    @Test
    void refAttrColumnAcceptedWhenDeclared() {
        var byKey = Map.of("person", refField(false), "code", textField("code"));
        assertEquals(List.of("person$name", "code"),
                BizQueryPlanService.normalizeExportColumns(List.of("person$name", "code"), byKey, Set.of("person$name")));
    }

    @Test
    void refAttrColumnRejectedWhenSourceHidden() {
        var byKey = Map.of("person", refField(true));
        var ex = assertThrows(ArgumentException.class, () -> BizQueryPlanService.normalizeExportColumns(
                List.of("person$name"), byKey, Set.of("person$name")));
        assertTrue(ex.getMessage().contains("已隐藏"));
    }

    @Test
    void undeclaredCompositeKeyRejectedAsRegularColumn() {
        var byKey = Map.of("person", refField(false));
        //未经元数据服务登记的合成键（如目标字段隐藏/为 OBJECT）按普通列校验，直接拒绝
        var ex = assertThrows(ArgumentException.class, () -> BizQueryPlanService.normalizeExportColumns(
                List.of("person$idCard"), byKey, Set.of()));
        assertTrue(ex.getMessage().contains("不在模型字段中"));
    }

    @Test
    void refAttrColumnsAreDistinct() {
        var byKey = Map.of("person", refField(false));
        assertEquals(List.of("person$name"),
                BizQueryPlanService.normalizeExportColumns(List.of("person$name", "person$name"), byKey,
                        Set.of("person$name")));
    }
}

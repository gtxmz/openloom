package com.openloom.core.service.impl.bizDesign;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.JsonUtils;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 业务视图字段名校验测试。
 *
 * <p>钉住三件事：有字段名的控件必须绑定模型字段、字段名必须与绑定目标的键完全一致、
 * 循环容器（field 是数据项键）整棵子树豁免。普通视图的 schema/overrides 合并依赖库与基础视图行，
 * 不在本类覆盖，由集成验证保障；本类只覆盖纯判定与组件树收集。</p>
 */
class BizViewFieldNameValidationTest {

    @Test
    void acceptsConsistentBinding() {
        var bindings = collect("""
                {"components":[{"type":"input","label":"客户名称","field":"custName","modelFieldId":"1001"}]}""");
        assertEquals(1, bindings.size());
        BizDesignValidationSupport.assertFieldNameBindings(bindings, Map.of(1001L, "custName"));
    }

    @Test
    void acceptsSubTableWholeBinding() {
        //子表整表绑定的 modelFieldId 是子模型ID，期望键为模型 code（resolveBindingKeys 已按模型表回填）
        var bindings = collect("""
                {"components":[{"type":"dynamicRows","label":"明细","field":"order_item","modelFieldId":"9001"}]}""");
        BizDesignValidationSupport.assertFieldNameBindings(bindings, Map.of(9001L, "order_item"));
    }

    @Test
    void blocksComponentWithoutModelBinding() {
        var bindings = collect("""
                {"components":[{"type":"input","label":"客户名称","field":"custName"}]}""");
        var ex = assertThrows(ArgumentException.class,
                () -> BizDesignValidationSupport.assertFieldNameBindings(bindings, Map.of()));
        assertTrue(ex.getMessage().contains("客户名称"), ex.getMessage());
        assertTrue(ex.getMessage().contains("custName"), ex.getMessage());
    }

    @Test
    void blocksFieldNameMismatch() {
        var bindings = collect("""
                {"components":[{"type":"input","label":"客户名称","field":"customerName","modelFieldId":"1001"}]}""");
        var ex = assertThrows(ArgumentException.class,
                () -> BizDesignValidationSupport.assertFieldNameBindings(bindings, Map.of(1001L, "custName")));
        assertTrue(ex.getMessage().contains("customerName"), ex.getMessage());
    }

    @Test
    void blocksDeletedModelField() {
        var bindings = collect("""
                {"components":[{"type":"input","label":"客户名称","field":"custName","modelFieldId":"2002"}]}""");
        var ex = assertThrows(ArgumentException.class,
                () -> BizDesignValidationSupport.assertFieldNameBindings(bindings, Map.of(1001L, "custName")));
        assertTrue(ex.getMessage().contains("客户名称"), ex.getMessage());
    }

    @Test
    void blocksNonNumericModelFieldId() {
        //非ID形态的绑定值等价于未绑定
        var bindings = collect("""
                {"components":[{"type":"input","label":"客户名称","field":"custName","modelFieldId":"abc"}]}""");
        assertThrows(ArgumentException.class,
                () -> BizDesignValidationSupport.assertFieldNameBindings(bindings, Map.of()));
    }

    @Test
    void coversAllChildArrays() {
        var bindings = collect("""
                {"components":[{"type":"form","label":"表单",
                  "children":[{"type":"input","label":"c","field":"f1","modelFieldId":"1"}],
                  "labelChildren":[{"type":"input","label":"l","field":"f2","modelFieldId":"2"}],
                  "headerChildren":[{"type":"input","label":"h","field":"f3","modelFieldId":"3"}],
                  "headerRightChildren":[{"type":"input","label":"hr","field":"f4","modelFieldId":"4"}],
                  "footerChildren":[{"type":"input","label":"ft","field":"f5","modelFieldId":"5"}]
                }]}""");
        assertEquals(List.of("f1", "f2", "f3", "f4", "f5"),
                bindings.stream().map(BizDesignTypes.FieldNameBinding::field).toList());
    }

    @Test
    void skipsLoopContainerSubtree() {
        //循环容器自身与其模板子组件的 field 都是数据项键，整棵子树不参与校验
        var bindings = collect("""
                {"components":[{"type":"loopContainer","label":"循环","field":"loop","children":[
                  {"type":"input","label":"模板","field":"f1"}
                ]}]}""");
        assertTrue(bindings.isEmpty());
    }

    @Test
    void ignoresBlankField() {
        var bindings = collect("""
                {"components":[{"type":"button","label":"按钮","field":"  "},{"type":"row","label":"行"}]}""");
        assertTrue(bindings.isEmpty());
    }

    @Test
    void acceptsNumericModelFieldId() {
        var bindings = collect("""
                {"components":[{"type":"input","label":"客户名称","field":"custName","modelFieldId":1001}]}""");
        assertEquals(1001L, bindings.get(0).modelFieldId());
        BizDesignValidationSupport.assertFieldNameBindings(bindings, Map.of(1001L, "custName"));
    }

    @SuppressWarnings("unchecked")
    private static List<BizDesignTypes.FieldNameBinding> collect(String json) {
        var root = (Map<String, Object>) JsonUtils.deserialize(json);
        var bindings = new ArrayList<BizDesignTypes.FieldNameBinding>();
        BizDesignValidationSupport.collectFieldNameBindings(root.get("components"), bindings);
        return bindings;
    }
}

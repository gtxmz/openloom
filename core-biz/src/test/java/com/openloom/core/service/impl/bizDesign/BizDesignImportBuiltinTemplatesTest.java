package com.openloom.core.service.impl.bizDesign;

import com.openloom.core.domain.bizDesign.BizDesignFieldConstants.FieldTemplate;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BizDesign 导入/刷新内置列模板按模型类型取用的防漂移钉子（静态工具在 BizDesignSupport）。
 * <p>sort_no/master_id 仅子表、bill_no 仅主表：模板若不分类型按列名无条件套用，
 * 主表同名业务列会被误判为平台内置列（必填/内置标记/明细顺序语义），刷新后与物理结构对不上。</p>
 */
class BizDesignImportBuiltinTemplatesTest {

    @Test
    void mainTemplatesExcludeSubOnlyColumns() {
        var templates = templates("main");
        assertTrue(templates.containsKey("bill_no"), "主表导入模板必须包含单据号列");
        assertFalse(templates.containsKey("sort_no"), "主表导入模板不应包含明细行顺序列 sort_no");
        assertFalse(templates.containsKey("master_id"), "主表导入模板不应包含子表关联列 master_id");
    }

    @Test
    void subTemplatesIncludeSubOnlyColumnsAndExcludeBillNo() {
        var templates = templates("sub");
        assertTrue(templates.containsKey("sort_no"), "子表导入模板必须包含明细行顺序列 sort_no");
        assertTrue(templates.containsKey("master_id"), "子表导入模板必须包含子表关联列 master_id");
        assertFalse(templates.containsKey("bill_no"), "子表导入模板不应包含单据号列 bill_no");
    }

    /**
     * 反射调用按模型类型取导入模板
     *
     * @param modelType 模型类型（main/sub）
     * @return 列名小写 → 字段模板
     */
    @SuppressWarnings("unchecked")
    private static Map<String, FieldTemplate> templates(String modelType) {
        try {
            Method method = BizDesignSupport.class.getDeclaredMethod("importBuiltinTemplates", String.class);
            method.setAccessible(true);
            return (Map<String, FieldTemplate>) method.invoke(null, modelType);
        } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException e) {
            throw new AssertionError("无法调用 BizDesignSupport.importBuiltinTemplates", e);
        }
    }
}

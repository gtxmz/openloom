package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 模板渲染回归：预编译缓存后的求值结果、空值处理与报错文案保持与逐次解析一致。
 *
 * @since 0.0.1
 */
class TemplatesTest {

    @Test
    void rendersPlaceholdersAndNullAsEmpty() {
        Map<String, Object> vars = new HashMap<>();
        vars.put("id", 7);
        vars.put("name", null);

        assertEquals("", Templates.render(null, vars));
        assertEquals("", Templates.render("", vars));
        assertEquals("no placeholder", Templates.render("no placeholder", vars));
        assertEquals("id=7", Templates.render("id={{ id }}", vars));
        assertEquals("id=7-", Templates.render("id={{id}}-{{ name }}", vars));
    }

    @Test
    void cachedTemplateEvaluatesWithCurrentVars() {
        assertEquals("1/1", Templates.render("{{ v }}/{{ v }}", Map.of("v", 1)));
        assertEquals("2/2", Templates.render("{{ v }}/{{ v }}", Map.of("v", 2)));
    }

    @Test
    void evaluatesMixedTextAndExpressions() {
        Map<String, Object> vars = new HashMap<>();
        vars.put("a", 1);
        vars.put("b", 2);

        assertEquals("1+2=3", Templates.render("{{a}}+{{b}}={{ a + b }}", vars));
    }

    @Test
    void reportsUnclosedPlaceholder() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> Templates.render("x {{ a", Map.of()));

        assertEquals("模板占位未闭合：缺少 }}", e.getMessage());
    }

    @Test
    void reportsExpressionFailure() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> Templates.render("{{ 1 + }}", Map.of()));

        assertTrue(e.getMessage().startsWith("模板表达式求值失败[1 +]："), e.getMessage());
    }
}

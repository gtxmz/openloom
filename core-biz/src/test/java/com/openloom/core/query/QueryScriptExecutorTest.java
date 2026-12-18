package com.openloom.core.query;

import com.openloom.common.exception.BusinessException;
import com.openloom.core.script.OpenloomScripts;
import com.openloom.core.script.ScriptScene;
import com.openloom.core.script.ScriptSecurityException;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.openloom.core.domain.bizQuery.BizQueryConstants.CAP_FILTER;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.CAP_KEYWORD;
import static com.openloom.core.domain.bizQuery.BizQueryConstants.CAP_SORT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 查询脚本执行器钉子：钉住「脚本返回值不被吞」「编译校验结果语义」「能力探测口径」与「查询沙箱禁用的四类逃逸入口」。
 * <p>行为式验证 {@code buildCodeSpec}：脚本引擎在未声明返回类型时忽略脚本返回值，
 * 因此本类通过真实执行断言返回值可达，而不是断言 CodeSpec 内部字段。</p>
 */
class QueryScriptExecutorTest {
    /**
     * 脚本执行上下文（与 {@link QueryScriptExecutor#buildCodeSpec} 的参数声明对齐）
     */
    private static Map<String, Object> context() {
        var ctx = new HashMap<String, Object>();
        ctx.put("params", Map.of("modelCode", "demo_model"));
        // 本类用例不触达只读门面，传 null 即可
        ctx.put("read", null);
        ctx.put("log", LoggerFactory.getLogger(QueryScriptExecutorTest.class));
        return ctx;
    }

    /**
     * 以查询脚本场景执行脚本
     *
     * @param content 脚本内容（方法体）
     * @return 脚本返回值
     */
    private static Object eval(String content) {
        return OpenloomScripts.evalQuery(ScriptScene.QUERY, QueryScriptExecutor.buildCodeSpec(content), context(), null);
    }

    @Test
    void scriptReturnValueIsReachable() {
        //返回类型未声明时返回值会被吞成 null，这里断言 Map 形态结果确实带回
        var result = eval("""
                var row = new java.util.LinkedHashMap<String, Object>();
                row.put("id", 1L);
                var rows = new java.util.ArrayList<Object>();
                rows.add(row);
                var ret = new java.util.LinkedHashMap<String, Object>();
                ret.put("rows", rows);
                ret.put("total", 1);
                return ret;
                """);
        var map = assertInstanceOf(Map.class, result);
        assertEquals(1L, ((Number) map.get("total")).longValue());
        assertEquals(1, ((java.util.List<?>) map.get("rows")).size());
    }

    @Test
    void compileCheckPassesValidScript() {
        var executor = new QueryScriptExecutor();
        var result = executor.compileCheck("return params.get(\"modelCode\");");
        assertTrue(result.success(), "合法脚本应编译通过：" + result.message());
    }

    @Test
    void compileCheckRejectsSyntaxError() {
        var executor = new QueryScriptExecutor();
        var result = executor.compileCheck("var broken = ;");
        assertFalse(result.success(), "语法错误必须拒绝");
        assertTrue(result.message() != null && !result.message().isBlank(), "失败必须带可读原因");
    }

    @Test
    void detectCapabilitiesFindsFilterSortKeyword() {
        assertEquals(Set.of(CAP_FILTER), QueryScriptExecutor.detectCapabilities("return params.get(\"filters\");"));
        assertEquals(Set.of(CAP_SORT), QueryScriptExecutor.detectCapabilities("return params.get(\"orders\");"));
        assertEquals(Set.of(CAP_KEYWORD), QueryScriptExecutor.detectCapabilities("return params.get(\"keyword\");"));
    }

    @Test
    void detectCapabilitiesIgnoresComments() {
        //注释里的能力词不应触发声明要求，否则保存校验会凭空要求勾选能力
        var content = """
                // filters 只在这里出现
                /* orders 也只在这里出现 */
                return params.get("modelCode");
                """;
        assertTrue(QueryScriptExecutor.detectCapabilities(content).isEmpty());
    }

    @Test
    void detectCapabilitiesIgnoresNonTokenWords() {
        //词法扫描按词边界匹配：filtersAll / myorders 不是能力参数
        assertTrue(QueryScriptExecutor.detectCapabilities("var filtersAll = 1; var myorders = 2; return null;").isEmpty());
    }

    @Test
    void querySandboxRejectsFileAccess() {
        var ex = assertThrows(ScriptSecurityException.class, () -> eval("return new java.io.File(\"/tmp/demo\");"));
        assertTrue(ex.getMessage() != null && !ex.getMessage().isBlank());
    }

    @Test
    void querySandboxRejectsJdbcAccess() {
        assertThrows(ScriptSecurityException.class,
                () -> eval("return java.sql.DriverManager.getConnection(\"jdbc:h2:mem:x\");"));
    }

    @Test
    void querySandboxRejectsThreadCreation() {
        assertThrows(ScriptSecurityException.class, () -> eval("return new java.lang.Thread();"));
    }

    @Test
    void querySandboxRejectsReflection() {
        assertThrows(ScriptSecurityException.class,
                () -> eval("return java.lang.reflect.Array.newInstance(String.class, 1);"));
    }

    @Test
    void projectRowsKeepsLookupExtraColumns() {
        var warnings = new LinkedHashSet<String>();
        var row = new LinkedHashMap<String, Object>();
        row.put("label", "华东仓");
        row.put("value", 7L);
        var projected = QueryScriptExecutor.projectRows(List.of(row), List.of(), Set.of("name"),
                warnings, "lookup-demo", Set.of("label", "value"), false);
        assertEquals("华东仓", projected.get(0).get("label"));
        assertTrue(warnings.isEmpty(), "选择器附加列不应告警：" + warnings);
    }

    @Test
    void projectRowsKeepsTreeLookupColumns() {
        //层级选择器的附加列必须保留；脚本自带 children 交由平台建树，这里应丢弃并告警
        var warnings = new LinkedHashSet<String>();
        var row = new LinkedHashMap<String, Object>();
        row.put("label", "华东");
        row.put("value", "east");
        row.put("parentValue", "root");
        row.put("hasChildren", true);
        row.put("children", List.of());
        var projected = QueryScriptExecutor.projectRows(List.of(row), List.of(), Set.of(), warnings,
                "lookup-tree", Set.of("label", "value", "parentValue", "hasChildren"), false);
        assertEquals("east", projected.get(0).get("value"));
        assertEquals("root", projected.get(0).get("parentValue"));
        assertEquals(true, projected.get(0).get("hasChildren"));
        assertFalse(projected.get(0).containsKey("children"), "脚本返回的 children 必须丢弃");
        assertTrue(warnings.stream().anyMatch(w -> w.contains("children")), "丢弃 children 必须告警：" + warnings);
    }

    @Test
    void projectRowsAllowsMissingIdWhenNotRequired() {
        var row = new LinkedHashMap<String, Object>();
        row.put("label", "A");
        row.put("value", "a");
        var projected = QueryScriptExecutor.projectRows(List.of(row), List.of(), Set.of(),
                new LinkedHashSet<>(), "lookup-demo", Set.of("label", "value"), false);
        assertEquals("a", projected.get(0).get("value"));
    }

    @Test
    void projectRowsRequiresIdForListRows() {
        var row = new LinkedHashMap<String, Object>();
        row.put("name", "A");
        assertThrows(BusinessException.class, () -> QueryScriptExecutor.projectRows(List.of(row), List.of(),
                Set.of("name"), new LinkedHashSet<>(), "page-demo", Set.of(), true));
    }

    @Test
    void projectRowsDropsUndeclaredColumns() {
        var warnings = new LinkedHashSet<String>();
        var row = new LinkedHashMap<String, Object>();
        row.put("id", 1L);
        row.put("secret", "x");
        var projected = QueryScriptExecutor.projectRows(List.of(row), List.of("id"), Set.of(),
                warnings, "page-demo", Set.of(), true);
        assertFalse(projected.get(0).containsKey("secret"), "未声明列必须丢弃");
        assertTrue(warnings.stream().anyMatch(w -> w.contains("secret")), "丢弃必须告警：" + warnings);
    }

    @Test
    void projectRowsWarnsDeclaredColumnNotInModel() {
        var warnings = new LinkedHashSet<String>();
        var projected = QueryScriptExecutor.projectRows(List.of(), List.of("ghost"), Set.of("name"),
                warnings, "page-demo", Set.of(), false);
        assertTrue(projected.isEmpty());
        assertTrue(warnings.stream().anyMatch(w -> w.contains("ghost")), "越界声明列必须告警：" + warnings);
    }
}

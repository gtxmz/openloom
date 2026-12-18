package com.openloom.core.service.impl.bizDesign;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.bizDesign.BizViewVersionRefScanner;

/**
 * 视图版本引用匹配的纯函数钉子
 *
 * <p>删除版本前必须准确回答「有没有配置钉住 code+version」：误报会挡住正常删除，
 * 漏报会让流程/页面渲染时取不到版本。匹配只在 JSON 树里找 {@code {code, version}}
 * 且两者同时相等，其他位置的同名字段（如组件 label 里的 code 文本）不算引用。</p>
 */
class BizViewVersionRefScannerTest {

    @Test
    void matchesNestedReferenceWithExactCodeAndVersion() {
        var json = """
                {"nodes":[{"properties":{"pcView":{"code":"applyForm","version":2},
                "mobileView":{"code":"applyForm","version":3}}}]}
                """;
        assertTrue(BizViewVersionRefScanner.hit(json, "applyForm", 2));
        assertTrue(BizViewVersionRefScanner.hit(json, "applyForm", 3));
        //版本不同不算引用：删 v2 不能因为流程钉了 v3 而被挡
        assertFalse(BizViewVersionRefScanner.hit(json, "applyForm", 4));
        assertFalse(BizViewVersionRefScanner.hit(json, "applyForm", 1));
    }

    @Test
    void ignoresSameCodeInNonReferenceShape() {
        //code 同时出现在文本字段与其他对象里，但没有 {code, version} 组合，不构成引用
        var json = """
                {"components":[{"type":"input","label":"applyForm"},
                {"type":"input","props":{"code":"applyForm"}}]}
                """;
        assertFalse(BizViewVersionRefScanner.hit(json, "applyForm", 2));
        //版本不是数字（字符串/空）按未引用处理，避免脏数据误挡
        assertFalse(BizViewVersionRefScanner.hit("{\"v\":{\"code\":\"applyForm\",\"version\":\"2\"}}", "applyForm", 2));
        assertFalse(BizViewVersionRefScanner.hit("{\"v\":{\"code\":\"applyForm\",\"version\":null}}", "applyForm", 2));
    }

    @Test
    void toleratesMalformedOrEmptyDefinition() {
        assertFalse(BizViewVersionRefScanner.hit(null, "applyForm", 2));
        assertFalse(BizViewVersionRefScanner.hit("", "applyForm", 2));
        assertFalse(BizViewVersionRefScanner.hit("{\"nodes\":[", "applyForm", 2));
        //文本预筛不命中直接判否，不做 JSON 解析
        assertFalse(BizViewVersionRefScanner.hit("{\"v\":{\"code\":\"other\",\"version\":2}}", "applyForm", 2));
    }

    // ===================== 整视图删除（忽略版本） =====================

    /**
     * 整删会带走全部版本：新格式只要 code 命中即算引用，版本号不参与判断
     */
    @Test
    void wholeViewMatchIgnoresVersion() {
        assertTrue(BizViewVersionRefScanner.hitViewRef(
                "{\"nodes\":[{\"properties\":{\"pcView\":{\"code\":\"applyForm\",\"version\":3}}}]}", 100L, "applyForm"));
        assertTrue(BizViewVersionRefScanner.hitViewRef(
                "{\"nodes\":[{\"properties\":{\"mobileView\":{\"code\":\"applyForm\"}}}]}", 100L, "applyForm"));
        assertFalse(BizViewVersionRefScanner.hitViewRef(
                "{\"nodes\":[{\"properties\":{\"pcView\":{\"code\":\"otherForm\",\"version\":3}}}]}", 100L, "applyForm"));
    }

    /**
     * 旧格式裸视图ID只在节点视图键名下识别：数字与纯数字字符串都算，其它键/普通文本不算
     */
    @Test
    void wholeViewMatchAcceptsLegacyBareIdOnlyOnViewKeys() {
        assertTrue(BizViewVersionRefScanner.hitViewRef("{\"nodes\":[{\"mobileView\":100}]}", 100L, "applyForm"));
        assertTrue(BizViewVersionRefScanner.hitViewRef("{\"nodes\":[{\"pcView\":\"100\"}]}", 100L, "applyForm"));
        assertFalse(BizViewVersionRefScanner.hitViewRef("{\"nodes\":[{\"pcView\":101}]}", 100L, "applyForm"));
        //裸ID出现在文本字段里不构成引用（避免普通数字误挡删除）
        assertFalse(BizViewVersionRefScanner.hitViewRef("{\"label\":\"applyForm\",\"remark\":100}", 100L, "applyForm"));
        //视图编码缺失时（历史脏数据）只走裸ID通道
        assertTrue(BizViewVersionRefScanner.hitViewRef("{\"pcView\":100}", 100L, null));
        assertFalse(BizViewVersionRefScanner.hitViewRef("{\"pcView\":101}", 100L, null));
    }

    /**
     * 整视图匹配的兜底：空内容/非法JSON/文本预筛不命中一律判否，不抛异常
     */
    @Test
    void wholeViewMatchToleratesMalformedInput() {
        assertFalse(BizViewVersionRefScanner.hitViewRef(null, 100L, "applyForm"));
        assertFalse(BizViewVersionRefScanner.hitViewRef("", 100L, "applyForm"));
        assertFalse(BizViewVersionRefScanner.hitViewRef("{\"pcView\":[", 100L, "applyForm"));
        assertFalse(BizViewVersionRefScanner.hitViewRef("{\"x\":1}", 100L, "applyForm"));
        assertFalse(BizViewVersionRefScanner.hitViewRef("{\"pcView\":100}", null, "applyForm"));
    }
}

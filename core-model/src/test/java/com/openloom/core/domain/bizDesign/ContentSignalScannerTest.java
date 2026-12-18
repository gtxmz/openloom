package com.openloom.core.domain.bizDesign;

import com.openloom.core.domain.bizDesign.ContentSignalScanner.ContentBinding;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 内容信号扫描器测试。
 *
 * <p>本类钉住的是<b>「组件类型 + 绑定键」配对口径</b>：只有 {@link ContentKindRegistry} 命中的组件类型
 * 所在节点上携带的 modelFieldId/field 才是内容信号——多认（普通组件的 field 也算信号）会把普通字段
 * 误标为内容型并在写入时被错误净化；少认（内容组件漏收）会让该字段落库不净化。
 * 漏收还有全量回填兜底（rebuildViewRefs → markAll），误收没有兜底，故口径取保守侧。</p>
 */
class ContentSignalScannerTest {

    @Test
    void collectsBindingsFromContentComponents() {
        var json = """
                {"components":[
                  {"type":"richText","modelFieldId":"2001","field":"detail"},
                  {"type":"markdown","modelFieldId":"2002","field":"doc"},
                  {"type":"richTextDisplay","modelFieldId":"2003","field":"show"}
                ]}""";
        var bindings = ContentSignalScanner.scanView(json);
        assertEquals(3, bindings.size());
        var byId = bindings.stream().collect(Collectors.toMap(ContentBinding::fieldId, b -> b));
        assertEquals(ContentKind.HTML, byId.get("2001").kind());
        assertEquals("detail", byId.get("2001").fieldKey());
        assertEquals(ContentKind.MARKDOWN, byId.get("2002").kind());
        assertEquals(ContentKind.HTML, byId.get("2003").kind());
    }

    @Test
    void collectsFieldOnlyBinding() {
        //field-only 是弱信号（跨模型同名可能过标），但只填了 field 的富文本组件不收集会完全不净化
        var bindings = ContentSignalScanner.scanView("""
                {"type":"richText","field":"detail"}""");
        assertEquals(1, bindings.size());
        assertEquals(ContentKind.HTML, bindings.get(0).kind());
        assertNull(bindings.get(0).fieldId());
        assertEquals("detail", bindings.get(0).fieldKey());
    }

    @Test
    void ignoresNonContentComponents() {
        //普通组件的 field/modelFieldId 不是内容信号：它们的值不经过 HTML 渲染通道
        var json = """
                {"components":[
                  {"type":"input","field":"title"},
                  {"type":"table","modelFieldId":"1001"},
                  {"field":"lonely"},
                  {"type":"subtable","field":"rows"}
                ]}""";
        assertTrue(ContentSignalScanner.scanView(json).isEmpty());
    }

    @Test
    void unboundContentComponentProducesNoSignal() {
        //纯静态展示组件（type=richText 但无任何绑定键）不产生信号
        var json = """
                {"type":"richText","props":{"content":"<p>静态</p>"}}""";
        assertTrue(ContentSignalScanner.scanView(json).isEmpty());
    }

    @Test
    void walksNestedContainersAndSubtableStructures() {
        //容器 children 数组、List of List、子表列配置三种嵌套结构都要走到
        var json = """
                {"type":"container","children":[
                   {"type":"card","items":[[
                      {"type":"markdown","modelFieldId":"3001","field":"memo"}
                   ]]},
                   {"type":"subtable","columns":[{"type":"richText","modelFieldId":"3002","field":"note"}]}
                ]}""";
        var bindings = ContentSignalScanner.scanView(json);
        assertEquals(Set.of("3001", "3002"),
                bindings.stream().map(ContentBinding::fieldId).collect(Collectors.toSet()));
    }

    @Test
    void ignoresNonStringAndEmptyBindingValues() {
        var json = """
                {"components":[
                  {"type":"richText","modelFieldId":2001,"field":true},
                  {"type":"richText","modelFieldId":"","field":""},
                  {"type":"richText","modelFieldId":null,"field":null}
                ]}""";
        assertTrue(ContentSignalScanner.scanView(json).isEmpty(), "非字符串/空串绑定值一律忽略");
    }

    @Test
    void mergesMultipleJsonArguments() {
        //基础视图只有 schema，普通视图另有 overrides，两者必须合并扫描
        var bindings = ContentSignalScanner.scanView(
                "{\"type\":\"richText\",\"field\":\"a\"}",
                "{\"type\":\"markdown\",\"field\":\"b\"}");
        assertEquals(2, bindings.size());
    }

    @Test
    void skipsNullOrEmptyJson() {
        assertTrue(ContentSignalScanner.scanView().isEmpty());
        assertTrue(ContentSignalScanner.scanView((String[]) null).isEmpty());
        assertTrue(ContentSignalScanner.scanView(null, "", "{}").isEmpty());
    }
}

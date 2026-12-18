package com.openloom.core.domain.dypage;

import com.openloom.common.utils.JsonUtils;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 页面 schema 字典来源补全器测试。
 *
 * <p>本类钉住三条口径：<b>只改白名单组件</b>（普通组件的同名 modelFieldId 不得把配置改成字典来源）、
 * <b>无改动必须返回原字符串</b>（避免无谓的 JSON 往返改变未受影响的页面字节）、
 * <b>字典ID写成字符串</b>（雪花ID超出 JS 安全整数范围，写成 JSON 数字会在前端丢精度）。</p>
 */
class DictPropsCompleterTest {

    /**
     * 字段1001为已配字典9001的 CODE 字段的字典查询结果
     */
    private static final Map<String, String> DICT_MAP = Map.of("1001", "9001");

    /**
     * 字典查询桩：仅字段1001有字典
     *
     * @param fieldIds 字段ID列表
     * @return 字段ID到字典ID的映射
     */
    private static Map<String, String> lookup(List<Long> fieldIds) {
        return fieldIds.contains(1001L) ? DICT_MAP : Map.of();
    }

    @Test
    void fillsDictSourceAndKeepsOtherKeyOrder() {
        var schema = """
                {"components":[{"type":"select","modelFieldId":"1001","props":{"optionsDataSource":"static","placeholder":"请选择","dictId":"111"}}]}""";
        var props = propsOfFirst(DictPropsCompleter.complete(schema, DictPropsCompleterTest::lookup));
        assertEquals("dict", props.get("optionsDataSource"));
        assertEquals("9001", props.get("dictId"));
        assertEquals("请选择", props.get("placeholder"));
        //已存在的键按原位替换，不改变其余键的相对顺序
        assertEquals(List.of("optionsDataSource", "placeholder", "dictId"), List.copyOf(props.keySet()));
    }

    @Test
    void writesDictIdAsStringToAvoidJsPrecisionLoss() {
        var schema = """
                {"components":[{"type":"select","modelFieldId":"1001","props":{"optionsDataSource":"static"}}]}""";
        var result = DictPropsCompleter.complete(schema, ids -> Map.of("1001", "1900000000000000001"));
        assertTrue(result.contains("\"dictId\":\"1900000000000000001\""), result);
    }

    @Test
    void ignoresComponentsOutsideWhitelist() {
        //input 不具备选项来源能力：其 modelFieldId 不参与补全
        var schema = """
                {"components":[{"type":"input","modelFieldId":"1001","props":{"optionsDataSource":"static"}}]}""";
        assertSame(schema, DictPropsCompleter.complete(schema, DictPropsCompleterTest::lookup));
    }

    @Test
    void leavesFieldWithoutDictUntouched() {
        var schema = """
                {"components":[{"type":"select","modelFieldId":"2002","props":{"optionsDataSource":"static"}}]}""";
        assertSame(schema, DictPropsCompleter.complete(schema, ids -> Map.of()));
    }

    @Test
    void returnsSameInstanceWhenAlreadyCompleted() {
        var schema = """
                {"components":[{"type":"select","modelFieldId":"1001","props":{"optionsDataSource":"dict","dictId":"9001"}}]}""";
        assertSame(schema, DictPropsCompleter.complete(schema, DictPropsCompleterTest::lookup));
    }

    @Test
    void skipsComponentsWithoutPropsObject() {
        //props 缺失或不是对象时不新建 props，也不抛异常
        var schema = """
                {"components":[
                  {"type":"select","modelFieldId":"1001"},
                  {"type":"radio","modelFieldId":"1001","props":"oops"}
                ]}""";
        assertSame(schema, DictPropsCompleter.complete(schema, DictPropsCompleterTest::lookup));
    }

    @Test
    void returnsOriginalOnBrokenJson() {
        var schema = "{\"components\":[{\"type\":\"select\",\"modelFieldId\":";
        assertSame(schema, DictPropsCompleter.complete(schema, DictPropsCompleterTest::lookup));
    }

    @Test
    void returnsOriginalWhenRootIsNotObject() {
        var schema = "[\"modelFieldId\"]";
        assertSame(schema, DictPropsCompleter.complete(schema, DictPropsCompleterTest::lookup));
    }

    @Test
    void coversAllChildArrays() {
        var schema = """
                {"components":[{"type":"form","props":{"optionsDataSource":"static"},
                  "children":[{"type":"select","modelFieldId":"1001","props":{"optionsDataSource":"static"}}],
                  "labelChildren":[{"type":"radio","modelFieldId":"1001","props":{"optionsDataSource":"api"}}],
                  "headerChildren":[{"type":"checkbox","modelFieldId":"1001","props":{}}],
                  "headerRightChildren":[{"type":"cascader","modelFieldId":"1001","props":{}}],
                  "footerChildren":[{"type":"treeSelect","modelFieldId":"1001","props":{}}]
                }]}""";
        var root = (Map<String, Object>) JsonUtils.deserialize(DictPropsCompleter.complete(schema, DictPropsCompleterTest::lookup));
        var form = firstComponent(root);
        //容器自身不是白名单组件，不应被改写
        assertEquals("static", propsOf(form).get("optionsDataSource"));
        for (var key : List.of("children", "labelChildren", "headerChildren", "headerRightChildren", "footerChildren")) {
            var child = firstComponent(Map.of("components", form.get(key)));
            assertEquals("dict", propsOf(child).get("optionsDataSource"), key);
            assertEquals("9001", propsOf(child).get("dictId"), key);
        }
    }

    @Test
    void acceptsNumericModelFieldId() {
        var schema = """
                {"components":[{"type":"select","modelFieldId":1001,"props":{"optionsDataSource":"static"}}]}""";
        assertNotSame(schema, DictPropsCompleter.complete(schema, DictPropsCompleterTest::lookup));
        assertEquals("9001", propsOfFirst(DictPropsCompleter.complete(schema, DictPropsCompleterTest::lookup)).get("dictId"));
    }

    @Test
    void ignoresNonNumericModelFieldId() {
        var schema = """
                {"components":[{"type":"select","modelFieldId":"abc","props":{"optionsDataSource":"static"}}]}""";
        assertSame(schema, DictPropsCompleter.complete(schema, DictPropsCompleterTest::lookup));
    }

    @Test
    void looksUpWithDedupedSortedFieldIds() {
        var seen = new ArrayList<List<Long>>();
        var schema = """
                {"components":[
                  {"type":"select","modelFieldId":"1002","props":{}},
                  {"type":"radio","modelFieldId":"1001","props":{}},
                  {"type":"checkbox","modelFieldId":"1002","props":{}}
                ]}""";
        DictPropsCompleter.complete(schema, ids -> {
            seen.add(ids);
            return Map.of();
        });
        assertEquals(List.of(List.of(1001L, 1002L)), seen);
    }

    @Test
    void returnsOriginalWhenNoComponentBindsField() {
        var schema = """
                {"components":[{"type":"select","props":{"optionsDataSource":"static"}}],"modelFieldId":"(仅占位)"}""";
        assertSame(schema, DictPropsCompleter.complete(schema, DictPropsCompleterTest::lookup));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> propsOfFirst(String json) {
        return propsOf(firstComponent((Map<String, Object>) JsonUtils.deserialize(json)));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> firstComponent(Map<String, Object> root) {
        return (Map<String, Object>) ((List<Object>) root.get("components")).get(0);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> propsOf(Map<String, Object> component) {
        return (Map<String, Object>) component.get("props");
    }
}

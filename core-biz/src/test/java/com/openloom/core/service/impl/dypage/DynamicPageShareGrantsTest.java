package com.openloom.core.service.impl.dypage;

import com.openloom.common.utils.JsonUtils;
import com.openloom.core.domain.dypage.ShareGrants;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.dypage.DynamicPageService;

/**
 * 分享页声明集解析的钉子：组件树递归口径（children及标签/头部/底部子组件）、ID值形态容错、
 * 异常结构不抛异常。这些语义决定匿名分享访问能读到哪些数据，无需数据库与容器即可钉死。
 */
class DynamicPageShareGrantsTest {

    /**
     * 递归收集全类型子组件（children/labelChildren/headerChildren/headerRightChildren/footerChildren）、
     * 解析字符串/数字ID，并收集组件根层的 modelFieldId
     */
    @Test
    void collectsDeclaredIdsFromComponentTree() {
        var schema = JsonUtils.<Map<String, Object>>deserialize("""
                {
                  "pageName": "扫码填单",
                  "components": [
                    {"id": "c1", "type": "bizTable", "props": {"businessId": "12", "modelId": 8}},
                    {"id": "c2", "type": "row", "children": [
                      {"id": "c3", "type": "select", "modelFieldId": "77", "props": {"optionsDataSource": "dict", "dictId": "33"}},
                      {"id": "c4", "type": "container", "labelChildren": [
                        {"id": "c5", "type": "input", "props": {"dictId": 44}}
                      ]}
                    ]},
                    {"id": "c6", "type": "bizTable", "headerChildren": [
                      {"id": "c7", "type": "button", "props": {"businessId": 12}}
                    ], "headerRightChildren": [
                      {"id": "c9", "type": "radio", "modelFieldId": 88, "props": {}}
                    ], "footerChildren": [
                      {"id": "c8", "type": "input", "props": {"modelId": "9"}}
                    ]}
                  ]
                }
                """);
        var grants = new ShareGrants();
        var modelFieldIds = new HashSet<Long>();
        DynamicPageService.collectFromComponents(schema.get("components"), grants, modelFieldIds);
        assertEquals(Set.of(12L), grants.getBusinessIds());
        assertEquals(Set.of(8L, 9L), grants.getModelIds());
        assertEquals(Set.of(33L, 44L), grants.getDictIds());
        assertEquals(Set.of(77L, 88L), modelFieldIds);
    }

    /**
     * ID值形态容错：null/空串/空白/非数字形态一律忽略，带空白的数字串按去空格后解析
     */
    @Test
    void ignoresInvalidIdValues() {
        var grants = new ShareGrants();
        DynamicPageService.addId(grants.getModelIds(), null);
        DynamicPageService.addId(grants.getModelIds(), "");
        DynamicPageService.addId(grants.getModelIds(), "  ");
        DynamicPageService.addId(grants.getModelIds(), "abc");
        DynamicPageService.addId(grants.getModelIds(), 7.0);
        DynamicPageService.addId(grants.getModelIds(), " 7 ");
        assertEquals(Set.of(7L), grants.getModelIds());
    }

    /**
     * 异常结构容错：components非列表、节点非Map、props非Map均静默忽略，不抛异常
     */
    @Test
    void tolerantToMalformedNodes() {
        var grants = new ShareGrants();
        var modelFieldIds = new HashSet<Long>();
        DynamicPageService.collectFromComponents(null, grants, modelFieldIds);
        DynamicPageService.collectFromComponents("oops", grants, modelFieldIds);
        DynamicPageService.collectFromComponents(List.of("x", 42, Map.of("id", "a")), grants, modelFieldIds);
        DynamicPageService.collectFromComponents(List.of(Map.of("id", "b", "props", "bad")), grants, modelFieldIds);
        assertTrue(grants.getBusinessIds().isEmpty());
        assertTrue(grants.getModelIds().isEmpty());
        assertTrue(grants.getDictIds().isEmpty());
        assertTrue(modelFieldIds.isEmpty());
    }
}

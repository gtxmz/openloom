package com.openloom.core.service.impl.onlineComp;

import com.openloom.core.domain.onlineComp.OnlineCompRefDTO;
import com.openloom.core.domain.onlineComp.OnlineCompRefsDTO;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 在线组件引用扫描的纯函数钉子
 *
 * <p>删除组件前必须准确回答「当前生效或草稿里有没有 x-online-{code} 组件」：误报会挡住正常删除，
 * 漏报会让页面渲染时取不到组件。历史版本中的引用只展示、不阻断，汇总口径由
 * {@link OnlineCompRefScanner#applySummary} 承担。</p>
 */
class OnlineCompRefScannerTest {

    @Test
    void matchesExactTypeOnly() {
        var json = """
                {"children":[{"type":"x-online-user-card","label":"用户卡片"}]}
                """;
        var hit = OnlineCompRefScanner.hit(json, "user-card");
        assertNotNull(hit);
        assertEquals(1, hit.count);
        assertEquals("用户卡片", hit.path);
    }

    @Test
    void ignoresPrefixOverlap() {
        //abc 与 abc-def 前缀重叠：删 abc 不能被 abc-def 的引用挡住
        var json = """
                {"children":[{"type":"x-online-abc-def"}]}
                """;
        assertNull(OnlineCompRefScanner.hit(json, "abc"));
        assertNotNull(OnlineCompRefScanner.hit(json, "abc-def"));
    }

    @Test
    void ignoresCodeTextOutsideType() {
        //文本预筛会命中同名字符串，但只有 type 精确相等才算引用
        var json = """
                {"children":[{"type":"input","label":"x-online-user-card",
                "props":{"title":"x-online-user-card"}}]}
                """;
        assertNull(OnlineCompRefScanner.hit(json, "user-card"));
    }

    @Test
    void countsNestedHitsAcrossAnyChildrenKey() {
        var json = """
                {"children":[
                  {"label":"表单","children":[
                    {"type":"x-online-user-card","label":"用户卡片"},
                    {"label":"列表","labelChildren":[{"type":"x-online-user-card","label":"行内卡片"}]},
                    {"label":"表格","headerChildren":[{"type":"x-online-user-card"}]},
                    {"label":"容器","slots":{"footer":[{"type":"x-online-user-card"}]}}
                  ]}
                ]}
                """;
        var hit = OnlineCompRefScanner.hit(json, "user-card");
        assertNotNull(hit);
        assertEquals(4, hit.count);
        //首个命中的链路按组件 label 逐层拼接
        assertEquals("表单 > 用户卡片", hit.path);
    }

    @Test
    void handlesEmptyAndLenientConfig() {
        assertNull(OnlineCompRefScanner.hit(null, "user-card"));
        assertNull(OnlineCompRefScanner.hit("", "user-card"));
        assertNull(OnlineCompRefScanner.hit("{\"type\":\"x-online-other\"}", "user-card"));
        //解析器是宽松模式：截断但还能解析的配置仍按命中处理（宁可多阻断也不漏判）
        assertNotNull(OnlineCompRefScanner.hit("{\"type\":\"x-online-user-card\",", "user-card"));
    }

    @Test
    void summarizesBlockingAndHistoryCounts() {
        var result = new OnlineCompRefsDTO();
        OnlineCompRefScanner.applySummary(result, List.of(
                ref("CURRENT"), ref("DRAFT"), ref("VERSION"), ref("VERSION")));
        assertEquals(2, result.getBlockingCount());
        assertEquals(2, result.getHistoryCount());
    }

    @Test
    void skipsCurrentVersionRowOnly() {
        assertTrue(OnlineCompRefScanner.isCurrentVersionRow(3, 3));
        assertFalse(OnlineCompRefScanner.isCurrentVersionRow(3, 2));
        //主表从未发布（0/null）时不跳过任何版本行
        assertFalse(OnlineCompRefScanner.isCurrentVersionRow(null, 1));
        assertFalse(OnlineCompRefScanner.isCurrentVersionRow(0, 1));
    }

    private static OnlineCompRefDTO ref(String location) {
        var ref = new OnlineCompRefDTO();
        ref.setLocation(location);
        return ref;
    }
}

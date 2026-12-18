package com.openloom.core.service.impl.bizDesign;

import com.openloom.core.domain.bizDesign.ContentKind;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import com.openloom.core.domain.msg.OutputChannel;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 内容型字段消毒工具测试。
 *
 * <p>本类钉住的是<b>消毒边界</b>：写入净化与出口消毒共用同一白名单，放行面的任何扩大（标签/属性/协议）
 * 等于在全部出口同时开洞；收紧面的任何缩小会误伤富文本排版（表格、样式、视频）。
 * 因此「危险向量必删」与「排版元素必留」两个方向都写了显式断言；
 * 向量组与前端 sanitizeHtml.ts 的单测镜像同一口径（同步维护点A/B）。</p>
 */
class ContentSanitizerTest {

    private static SysBizDataModelFieldEntity field(String fieldKey, String contentKind) {
        var entity = new SysBizDataModelFieldEntity();
        entity.setFieldKey(fieldKey);
        entity.setContentKind(contentKind);
        return entity;
    }

    @Test
    void stripsDangerousPayloads() {
        //每个向量独立断言：任一漏放行都等于 XSS 面重新打开
        var vectors = Map.of(
                "<script>alert(1)</script>", "script",
                "<img src=x onerror=alert(1)>", "onerror",
                "<a href=\"javascript:alert(1)\">x</a>", "javascript",
                "<svg/onload=alert(1)>", "onload",
                "<iframe srcdoc=\"<script>alert(1)</script>\"></iframe>", "srcdoc",
                "<img src=\"data:text/html;base64,PHNjcmlwdD4=\">", "data:",
                "<p onclick=\"alert(1)\">x</p>", "onclick");
        for (var entry : vectors.entrySet()) {
            var cleaned = ContentSanitizer.sanitize(ContentKind.HTML, entry.getKey());
            assertFalse(cleaned.contains(entry.getValue()),
                    "向量 [" + entry.getKey() + "] 净化后仍含 [" + entry.getValue() + "]：" + cleaned);
        }
    }

    @Test
    void keepsEditorLayoutElements() {
        //富文本编辑器产出物必须留存：误伤比放行更常见，也更容易在业务侧被当成数据丢失
        var html = "<p><strong>加粗</strong><em>斜体</em></p>"
                + "<table><tbody><tr><td colspan=\"2\">单元格</td></tr></tbody></table>"
                + "<span style=\"color: red; font-size: 14px\">样式</span>"
                + "<ul><li>列表</li></ul><img src=\"https://example.com/a.png\" alt=\"图\">"
                + "<figure><figcaption>说明</figcaption></figure><hr><s>删除线</s>"
                + "<video src=\"https://example.com/v.mp4\" controls></video>"
                + "<input type=\"checkbox\" disabled checked>";
        var cleaned = ContentSanitizer.sanitize(ContentKind.HTML, html);
        for (var fragment : List.of("<p>", "<strong>", "<em>", "<table>", "<tbody>", "<tr>",
                "colspan=\"2\"", "<span style=\"color: red; font-size: 14px\">", "<ul>", "<li>",
                "src=\"https://example.com/a.png\"", "alt=\"图\"", "<figure>", "<figcaption>",
                "<hr>", "<s>", "<video", "controls", "<input", "type=\"checkbox\"")) {
            assertTrue(cleaned.contains(fragment), "排版元素被误伤：" + fragment + " 不在 " + cleaned);
        }
    }

    @Test
    void removesStyleAttributeWithDangerousPatterns() {
        //jsoup 白名单只能放行 style 键、无法校验其内容，故做二级收口：命中即删整个属性（取保守侧）
        for (var vector : List.of(
                "<span style=\"background: url(javascript:alert(1))\">x</span>",
                "<span style=\"width: expression(alert(1))\">x</span>",
                "<span style=\"background: url(https://evil.example/a.png)\">x</span>",
                "<span style=\"position: fixed; top: 0\">x</span>",
                "<span style=\"@import 'evil'\">x</span>")) {
            var cleaned = ContentSanitizer.sanitize(ContentKind.HTML, vector);
            assertFalse(cleaned.contains("style="), "危险 style 未删除：" + cleaned);
        }
        var safe = ContentSanitizer.sanitize(ContentKind.HTML, "<span style=\"color: red\">x</span>");
        assertTrue(safe.contains("style=\"color: red\""), "普通排版样式必须保留：" + safe);
    }

    @Test
    void sanitizeIsIdempotent() {
        //净化后的内容会在编辑流程中被再次提交（暂存→提交→回写），非幂等会造成内容二次变形
        var dirty = "<p onclick=\"x\"><script>alert(1)</script><img src=x onerror=alert(1)>"
                + "<span style=\"background: url(javascript:alert(1))\">样式</span><strong>保留</strong></p>";
        var once = ContentSanitizer.sanitize(ContentKind.HTML, dirty);
        assertEquals(once, ContentSanitizer.sanitize(ContentKind.HTML, once), "净化必须幂等");
    }

    @Test
    void noneAndMarkdownPassThroughUntouched() {
        var raw = "<script>alert(1)</script>**md**";
        assertEquals(raw, ContentSanitizer.sanitize(ContentKind.NONE, raw));
        assertEquals(raw, ContentSanitizer.sanitize(null, raw), "标记缺失按不净化放行（与读取侧容错口径一致）");
        assertEquals(raw, ContentSanitizer.sanitize(ContentKind.MARKDOWN, raw), "Markdown 保语法：渲染端以 html:false 输出后收口");
        assertNull(ContentSanitizer.sanitize(ContentKind.HTML, null));
        assertEquals("纯文本无标签", ContentSanitizer.sanitize(ContentKind.HTML, "纯文本无标签"));
    }

    @Test
    void sanitizeFieldOnlyTouchesStringValuesOfMarkedFields() {
        var htmlField = field("detail", "HTML");
        var dirty = "<img src=x onerror=alert(1)>";
        var cleaned = ContentSanitizer.sanitizeField(htmlField, dirty);
        assertInstanceOf(String.class, cleaned);
        assertFalse(cleaned.toString().contains("onerror"), "标记字段的字符串值必须净化");
        assertEquals(123, ContentSanitizer.sanitizeField(htmlField, 123), "非 String 值原样返回");
        assertEquals(dirty, ContentSanitizer.sanitizeField(field("detail", null), dirty), "未标记字段不净化");
        assertEquals(dirty, ContentSanitizer.sanitizeField(field("detail", "NONE"), dirty));
        assertEquals(dirty, ContentSanitizer.sanitizeField(null, dirty), "字段元数据缺失时不做净化");
    }

    @Test
    void sanitizeRowOnlyTouchesMarkedStringColumns() {
        var fields = List.of(
                field("title", null),
                field("rich", "HTML"),
                field("amount", "NONE"),
                field("count", "HTML"));
        Map<String, Object> row = new HashMap<>();
        row.put("title", "<img src=x onerror=alert(1)>");
        row.put("rich", "<img src=x onerror=alert(1)>");
        row.put("amount", "<script>alert(1)</script>");
        row.put("count", 99);
        row.put("other", "<script>alert(1)</script>");
        ContentSanitizer.sanitizeRow(fields, row);
        assertEquals("<img src=x onerror=alert(1)>", row.get("title"), "未标记列不净化");
        assertFalse(row.get("rich").toString().contains("onerror"), "标记列净化");
        assertEquals("<script>alert(1)</script>", row.get("amount"), "NONE 恒等放行");
        assertEquals(99, row.get("count"), "非 String 值跳过（即便字段已标记）");
        assertEquals("<script>alert(1)</script>", row.get("other"), "无字段元数据的列不净化");
        //容错：null/空入参不抛（写入路径多处汇聚点直接调用）
        ContentSanitizer.sanitizeRow(null, row);
        ContentSanitizer.sanitizeRow(List.of(), row);
        ContentSanitizer.sanitizeRow(fields, null);
    }

    @Test
    void channelSanitizeDispatchFollowsHtmlRendering() {
        var dirty = "<img src=x onerror=alert(1)>";
        assertFalse(ContentSanitizer.sanitizeForChannel(OutputChannel.MP_NEWS, dirty).contains("onerror"),
                "渲染 HTML 的通道（mpnews）必须净化");
        for (var channel : List.of(OutputChannel.EXCEL, OutputChannel.TEXT, OutputChannel.TEXT_CARD,
                OutputChannel.NEWS, OutputChannel.MARKDOWN, OutputChannel.MEDIA)) {
            assertEquals(dirty, ContentSanitizer.sanitizeForChannel(channel, dirty), channel + " 非 HTML 渲染通道恒等放行");
        }
        assertEquals(dirty, ContentSanitizer.sanitizeForChannel(null, dirty));
        assertNull(ContentSanitizer.sanitizeForChannel(OutputChannel.MP_NEWS, null));
    }

    @Test
    void contentKindFromUnknownValuesFallsBackToNone() {
        assertEquals(ContentKind.HTML, ContentKind.from("HTML"));
        assertEquals(ContentKind.MARKDOWN, ContentKind.from("MARKDOWN"));
        assertEquals(ContentKind.NONE, ContentKind.from("NONE"));
        assertEquals(ContentKind.NONE, ContentKind.from(null));
        assertEquals(ContentKind.NONE, ContentKind.from("unknown"), "库中未知标记按不净化放行，与读取侧容错口径一致");
    }

    @Test
    void keepsRelativeImgSrcAndStripsBadProtocols() {
        //富文本内嵌图片 src 存环境无关相对路径：净化以占位 baseUri 解析通过协议校验，输出保留原相对形态（不落盘 localhost 绝对地址）
        var relative = ContentSanitizer.sanitize(ContentKind.HTML,
                "<p><img src=\"/api/common/file?id=123&attachment=false\"></p>");
        assertTrue(relative.contains("/api/common/file?id=123"), "相对路径必须原样保留：" + relative);
        assertFalse(relative.contains("localhost"), "占位基地址不得落盘：" + relative);
        assertEquals(relative, ContentSanitizer.sanitize(ContentKind.HTML, relative), "相对路径形态净化必须幂等");
        var absolute = ContentSanitizer.sanitize(ContentKind.HTML, "<img src=\"https://example.com/a.png\">");
        assertTrue(absolute.contains("https://example.com/a.png"), "https 图片保留：" + absolute);
        //相对路径放行不得顺带打开协议口子：javascript:/data: 仍剥离
        var js = ContentSanitizer.sanitize(ContentKind.HTML, "<img src=\"javascript:alert(1)\">");
        assertFalse(js.contains("javascript:"), "javascript: 图片地址仍须剥离：" + js);
        var data = ContentSanitizer.sanitize(ContentKind.HTML, "<img src=\"data:text/html;base64,PHNjcmlwdD4=\">");
        assertFalse(data.contains("data:"), "data: 图片地址仍须剥离：" + data);
    }

    @Test
    void hasTextRejectsEditorEmptyDrafts() {
        //意见必填校验走文本化判空：编辑器空稿/占位符段落不得绕过；存在可见文本即放行
        assertFalse(ContentSanitizer.hasText(null));
        assertFalse(ContentSanitizer.hasText(""));
        assertFalse(ContentSanitizer.hasText("<p><br></p>"), "编辑器空稿判空");
        assertFalse(ContentSanitizer.hasText("<p>&nbsp;</p>"), "&nbsp; 占位段落判空");
        assertTrue(ContentSanitizer.hasText("<p>同意</p>"));
        assertTrue(ContentSanitizer.hasText("纯文本"));
    }
}

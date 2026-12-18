package com.openloom.core.service.impl.ai;

import com.openloom.core.domain.ai.AiImageSourceEnum;
import com.openloom.core.domain.ai.ParsedDoc;
import com.openloom.core.domain.ai.ParsedImage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文档分块口径的防漂移钉子。
 * <p>背景：知识库文档编码时按「段落优先 + 长度上限 + 尾部重叠」切块，图片按锚点归入段末所在块。
 * 本测试钉住分块边界行为：短段合并、超长段滑窗、重叠参数收窄、图片随锚点跟随（含空段延迟与文末兜底），
 * 防止切块口径漂移导致检索命中质量或配图归属异常。</p>
 */
class AiTextSplitterTest {

    /**
     * 空文档与全空白段落：不产出任何块
     */
    @Test
    void emptyDocProducesNoChunk() {
        assertTrue(AiTextSplitter.split(new ParsedDoc(), 10, 2).isEmpty());
        assertTrue(AiTextSplitter.split(doc((String) null, "  "), 10, 2).isEmpty());
    }

    /**
     * 短段落合并：未超限的多段落合并为一块，段落以换行连接
     */
    @Test
    void shortParagraphsMergeIntoOneChunk() {
        var chunks = AiTextSplitter.split(doc("第一段", "第二段"), 100, 0);
        assertEquals(1, chunks.size());
        assertEquals("第一段\n第二段", chunks.get(0).getContent());
    }

    /**
     * 段落溢出开新块：新段加入将超过块大小上限时先输出当前块，并把尾部重叠字符带入新块
     */
    @Test
    void overflowParagraphStartsNewChunkWithOverlap() {
        var chunks = AiTextSplitter.split(doc("A".repeat(10), "B".repeat(10)), 12, 4);
        assertEquals(2, chunks.size());
        assertEquals("AAAAAAAAAA", chunks.get(0).getContent());
        assertEquals("AAAA\nBBBBBBBBBB", chunks.get(1).getContent());
    }

    /**
     * 超长单段滑窗：按固定步长（大小-重叠）滑窗切分，尾块含段尾
     */
    @Test
    void longParagraphSplitsBySlidingWindow() {
        var chunks = AiTextSplitter.split(doc("0123456789ABCDEF"), 6, 2);
        assertEquals(4, chunks.size());
        assertEquals("012345", chunks.get(0).getContent());
        assertEquals("456789", chunks.get(1).getContent());
        assertEquals("89ABCD", chunks.get(2).getContent());
        assertEquals("CDEF", chunks.get(3).getContent());
    }

    /**
     * 重叠参数收窄：重叠大于等于块大小时收窄为「大小-1」，保证滑窗步长至少为1
     */
    @Test
    void overlapClampedToSizeMinusOne() {
        var chunks = AiTextSplitter.split(doc("ABCDEFGH"), 5, 100);
        assertEquals(4, chunks.size());
        assertEquals("ABCDE", chunks.get(0).getContent());
        assertEquals("BCDEF", chunks.get(1).getContent());
        assertEquals("CDEFG", chunks.get(2).getContent());
        assertEquals("DEFGH", chunks.get(3).getContent());
    }

    /**
     * 普通图片跟随段落：锚定在段落上的图片归入该段所在块
     */
    @Test
    void imageAnchorsFollowParagraphs() {
        var parsed = doc("内容一");
        parsed.addImage(0, image("a.png"));
        var chunks = AiTextSplitter.split(parsed, 100, 0);
        assertEquals(1, chunks.size());
        assertEquals(1, chunks.get(0).getImages().size());
        assertEquals("a.png", chunks.get(0).getImages().get(0).getName());
    }

    /**
     * 空段图片延迟归属：空段落上的图片延迟到下一个有效段落的块
     */
    @Test
    void emptyParagraphImageCarriesToNextChunk() {
        var parsed = doc("段落一", "", "段落二");
        parsed.addImage(1, image("b.png"));
        var chunks = AiTextSplitter.split(parsed, 5, 0);
        assertEquals(2, chunks.size());
        assertTrue(chunks.get(0).getImages().isEmpty());
        assertEquals(1, chunks.get(1).getImages().size());
        assertEquals("b.png", chunks.get(1).getImages().get(0).getName());
    }

    /**
     * 超长段图片归尾块：超长段落切出的多个子块中，图片只归入含段尾的最后一个子块
     */
    @Test
    void longParagraphImageGoesToTailChunk() {
        var parsed = doc("0123456789ABC");
        parsed.addImage(0, image("c.png"));
        var chunks = AiTextSplitter.split(parsed, 6, 0);
        assertEquals(3, chunks.size());
        assertTrue(chunks.get(0).getImages().isEmpty());
        assertTrue(chunks.get(1).getImages().isEmpty());
        assertEquals(1, chunks.get(2).getImages().size());
    }

    /**
     * 文末空段图片兜底：文档末尾空段落上的图片附到最后一个块
     */
    @Test
    void trailingEmptyParagraphImageAttachesToLastChunk() {
        var parsed = doc("内容", "");
        parsed.addImage(1, image("d.png"));
        var chunks = AiTextSplitter.split(parsed, 100, 0);
        assertEquals(1, chunks.size());
        assertEquals(1, chunks.get(0).getImages().size());
        assertEquals("d.png", chunks.get(0).getImages().get(0).getName());
    }

    /**
     * 中英混排边界：滑窗按字符切分，块大小不超上限且相邻块保持重叠
     */
    @Test
    void mixedChineseEnglishSlidingWindow() {
        var text = "中".repeat(30) + "English" + "文".repeat(10);
        var chunks = AiTextSplitter.split(doc(text), 20, 5);
        assertEquals(3, chunks.size());
        assertEquals("中".repeat(20), chunks.get(0).getContent());
        assertEquals("中".repeat(15) + "Engli", chunks.get(1).getContent());
        assertEquals("English" + "文".repeat(10), chunks.get(2).getContent());
    }

    /**
     * 图片标记注入：段末锚定的图片在段落文本末尾按块内序追加标记，序号与块的图片列表顺序一致
     */
    @Test
    void imageMarksInjectedAtParagraphEnd() {
        var parsed = doc("内容一", "内容二");
        parsed.addImage(0, image("a.png"));
        parsed.addImage(0, image("b.png"));
        parsed.addImage(1, image("c.png"));
        var chunks = AiTextSplitter.split(parsed, 100, 0);
        assertEquals(1, chunks.size());
        assertEquals("内容一[img:1][img:2]\n内容二[img:3]", chunks.get(0).getContent());
        assertEquals(3, chunks.get(0).getImages().size());
        assertEquals("a.png", chunks.get(0).getImages().get(0).getName());
        assertEquals("b.png", chunks.get(0).getImages().get(1).getName());
        assertEquals("c.png", chunks.get(0).getImages().get(2).getName());
    }

    /**
     * 空段延迟图先于本段图：标记顺序与图片归属顺序一致（carry 图在前）
     */
    @Test
    void carriedImageMarkPrecedesCurrentParagraphImage() {
        var parsed = doc("段落一", "", "段落二");
        parsed.addImage(1, image("b.png"));
        parsed.addImage(2, image("c.png"));
        var chunks = AiTextSplitter.split(parsed, 4, 0);
        assertEquals(2, chunks.size());
        assertEquals("段落一", chunks.get(0).getContent());
        assertEquals("段落二[img:1][img:2]", chunks.get(1).getContent());
        assertEquals("b.png", chunks.get(1).getImages().get(0).getName());
        assertEquals("c.png", chunks.get(1).getImages().get(1).getName());
    }

    /**
     * 超长段尾子块注入标记：图片归含段尾的子块，标记追加在该子块末尾
     */
    @Test
    void longParagraphTailChunkCarriesMarks() {
        var parsed = doc("0123456789ABC");
        parsed.addImage(0, image("c.png"));
        var chunks = AiTextSplitter.split(parsed, 6, 0);
        assertEquals(3, chunks.size());
        assertEquals("012345", chunks.get(0).getContent());
        assertFalse(chunks.get(0).getContent().contains("img:"));
        assertFalse(chunks.get(1).getContent().contains("img:"));
        assertEquals("C[img:1]", chunks.get(2).getContent());
    }

    /**
     * 文末空段图兜底注入标记：标记追加到最后一个块末尾
     */
    @Test
    void trailingCarryMarksAppendedToLastChunk() {
        var parsed = doc("内容", "");
        parsed.addImage(1, image("d.png"));
        var chunks = AiTextSplitter.split(parsed, 100, 0);
        assertEquals(1, chunks.size());
        assertEquals("内容[img:1]", chunks.get(0).getContent());
    }

    /**
     * 无图块零变化：不含任何图片标记
     */
    @Test
    void chunkWithoutImagesHasNoMark() {
        var chunks = AiTextSplitter.split(doc("第一段", "第二段"), 100, 0);
        assertEquals(1, chunks.size());
        assertEquals("第一段\n第二段", chunks.get(0).getContent());
    }

    /**
     * 重叠区不携带标记：前块段末标记不进入新块的重叠文本（避免新块出现指向错误图片的悬空标记）
     */
    @Test
    void overlapTailStripsImageMarks() {
        var parsed = doc("A".repeat(10), "B".repeat(10));
        parsed.addImage(0, image("a.png"));
        var chunks = AiTextSplitter.split(parsed, 12, 4);
        assertEquals(2, chunks.size());
        assertEquals("AAAAAAAAAA[img:1]", chunks.get(0).getContent());
        assertEquals("AAAA\nBBBBBBBBBB", chunks.get(1).getContent());
        assertTrue(chunks.get(1).getImages().isEmpty());
    }

    /**
     * 构造指定段落的解析结果
     *
     * @param paragraphs 段落序列
     * @return 解析结果
     */
    private static ParsedDoc doc(String... paragraphs) {
        var parsed = new ParsedDoc();
        for (var paragraph : paragraphs) {
            parsed.addParagraph(paragraph);
        }
        return parsed;
    }

    /**
     * 构造外链图片（测试只用名称区分归属）
     *
     * @param name 图片名称
     * @return 图片
     */
    private static ParsedImage image(String name) {
        var image = new ParsedImage();
        image.setSource(AiImageSourceEnum.URL);
        image.setUrl("https://example.com/" + name);
        image.setName(name);
        image.setExt("png");
        return image;
    }
}

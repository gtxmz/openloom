package com.openloom.core.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 图片标记工具口径的防漂移钉子。
 * <p>钉住标记生成、局部序号→全局序号重编号（越界删除）、剥离（含半截标记）与截断回退的边界行为，
 * 防止标记口径漂移导致模型收到无效标记或前端映射到错误图片。</p>
 */
class AiImageMarkUtilsTest {

    /**
     * 标记生成：固定为 [img:序号] 格式
     */
    @Test
    void markFormat() {
        assertEquals("[img:1]", AiImageMarkUtils.mark(1));
        assertEquals("[img:12]", AiImageMarkUtils.mark(12));
    }

    /**
     * 重编号：局部序号按偏移平移为全局序号
     */
    @Test
    void reindexShiftsLocalIndexByOffset() {
        assertEquals("前文[img:3]中段[img:5]", AiImageMarkUtils.reindex("前文[img:1]中段[img:3]", 2, 5));
    }

    /**
     * 重编号越界删除：局部序号超出[1, imageCount]或数字解析溢出时整段删除标记
     */
    @Test
    void reindexDropsOutOfRangeMarks() {
        assertEquals("文字A文字B", AiImageMarkUtils.reindex("文字[img:0]A文字[img:4]B", 0, 3));
        assertEquals("文字[img:1]A", AiImageMarkUtils.reindex("文字[img:1]A[img:999999999999999999999]", 0, 3));
    }

    /**
     * 重编号半截标记清理：数字中断、末尾未成形前缀均删除
     */
    @Test
    void reindexCleansBrokenMarks() {
        assertEquals("文字内容", AiImageMarkUtils.reindex("文字内容[img:1", 0, 3));
        assertEquals("文字内容", AiImageMarkUtils.reindex("文字内容[img:", 0, 3));
        assertEquals("文字内容", AiImageMarkUtils.reindex("文字内容[img", 0, 3));
        assertEquals("文字abc内容后文", AiImageMarkUtils.reindex("文字[img:12abc内容后文", 0, 3));
    }

    /**
     * 空文本：null与空串均返回空串
     */
    @Test
    void emptyTextReturnsEmpty() {
        assertEquals("", AiImageMarkUtils.reindex(null, 0, 3));
        assertEquals("", AiImageMarkUtils.reindex("", 0, 3));
        assertEquals("", AiImageMarkUtils.strip(null));
        assertEquals("", AiImageMarkUtils.strip(""));
    }

    /**
     * 剥离：完整标记与半截标记全部删除
     */
    @Test
    void stripRemovesAllMarks() {
        assertEquals("前文中段", AiImageMarkUtils.strip("前文[img:1]中段[img:12]"));
        assertEquals("前文中段", AiImageMarkUtils.strip("前文[img:1]中段[img:12"));
        assertEquals("文字后文", AiImageMarkUtils.strip("文字[img:1]后文[img:"));
    }

    /**
     * 截断回退：截断点落在标记内部时回退到该标记起点；未落在标记内部时原样截断
     */
    @Test
    void cutBeforeBrokenMarkFallsBackToMarkStart() {
        assertEquals("前文[img:1]后文", AiImageMarkUtils.cutBeforeBrokenMark("前文[img:1]后文[img:2]尾", 17));
        assertEquals("文字", AiImageMarkUtils.cutBeforeBrokenMark("文字[img:12345]", 8));
        assertEquals("文字", AiImageMarkUtils.cutBeforeBrokenMark("文字[img:", 7));
        assertEquals("前文[img:1]", AiImageMarkUtils.cutBeforeBrokenMark("前文[img:1]后文", 9));
    }
}

package com.openloom.core.excel.write;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Comment;
import org.apache.poi.xssf.usermodel.XSSFClientAnchor;
import org.apache.poi.xssf.usermodel.XSSFRichTextString;

/**
 * 表头批注写入。
 * <p>批注锚点沿用既有口径：左上角贴单元格左上，右下角列号直接取注解声明的
 * {@code remarkColumnWide}（历史实现如此，迁移保持等价，不在此修正）。</p>
 */
public final class ExcelCommentWriter {
    /**
     * 批注锚点结束行号（与起始行同处表头行）
     */
    private static final int COMMENT_END_ROW = 1;

    /**
     * 工具类禁止实例化
     */
    private ExcelCommentWriter() {
    }

    /**
     * 为表头单元格写入批注。
     *
     * @param cell         表头单元格
     * @param text         批注文本（空则跳过）
     * @param commentWidth 批注列宽（注解声明值，直接作为锚点结束列号）
     */
    public static void write(Cell cell, String text, int commentWidth) {
        if (text == null || text.isEmpty()) {
            return;
        }
        var drawing = cell.getSheet().createDrawingPatriarch();
        Comment comment = drawing.createCellComment(new XSSFClientAnchor(0, 0, 0, 0,
                (short) cell.getColumnIndex(), 0, (short) commentWidth, COMMENT_END_ROW));
        comment.setString(new XSSFRichTextString(text));
        cell.setCellComment(comment);
    }
}

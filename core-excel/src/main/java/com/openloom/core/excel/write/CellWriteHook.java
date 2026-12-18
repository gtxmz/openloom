package com.openloom.core.excel.write;

import org.apache.poi.ss.usermodel.Cell;

/**
 * 单元格写后回调。
 * <p>回调发生在全局样式与值写入之后，可安全覆盖单元格样式、抬升行高。</p>
 */
public interface CellWriteHook {
    /**
     * 单元格写入后回调。
     *
     * @param sheet       当前导出页（可取得工作簿级复用样式）
     * @param cell        单元格
     * @param rowIndex    行号（从 0 开始）
     * @param columnIndex 列号（从 0 开始）
     * @param value       原始 Java 值（表头行为表头文本）
     * @param head        是否表头行
     */
    void afterCellWrite(ExcelSheet sheet, Cell cell, int rowIndex, int columnIndex, Object value, boolean head);
}

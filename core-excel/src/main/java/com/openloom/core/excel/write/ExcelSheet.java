package com.openloom.core.excel.write;

import com.openloom.core.excel.ExcelColumns;
import com.openloom.core.excel.converter.ExcelConverter;
import com.openloom.core.excel.model.MediaCell;
import org.apache.poi.common.usermodel.HyperlinkType;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.ClientAnchor;
import org.apache.poi.ss.usermodel.Drawing;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.util.Units;
import org.apache.poi.xssf.usermodel.XSSFClientAnchor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;

/**
 * 导出的一个工作表：构造时按 {@link ExcelColumns} 或调用方给出的表头写入表头行，
 * 之后按批次追加数据行。
 * <p>行数据元素可以是普通值（文本/数字/布尔/日期/枚举），也可以是 {@link MediaCell}
 * （内嵌图片 + 超链接 + 降级文本）。</p>
 */
public final class ExcelSheet {
    /**
     * 图片类型判定所需的最小字节数（与前实现一致）
     */
    private static final int IMAGE_MARK_LENGTH = 28;
    /**
     * 动态表头批注锚点横向跨度（批注框从起始列向后跨越的列数）
     */
    private static final int HEADER_COMMENT_WIDTH = 3;

    /**
     * 所属工作簿
     */
    private final ExcelWorkbook owner;
    /**
     * 底层工作表
     */
    private final Sheet sheet;
    /**
     * 模型模式下的列元数据（行数据为实体对象）；为 null 表示行数据为按列顺序排列的列表
     */
    private final List<ExcelColumns.Column> columns;
    /**
     * 表头文本（按列顺序）
     */
    private final List<String> headers;
    /**
     * 动态表头批注（按列顺序，null 表示不写批注）
     */
    private final List<String> headerComments;
    /**
     * 未声明列宽时的默认列宽（POI 宽度单位，0 表示不设置）
     */
    private final int defaultColumnWidth;
    /**
     * 单元格级写钩子
     */
    private final List<CellWriteHook> cellHooks;
    /**
     * 图片/批注绘图对象（懒创建，整表复用）
     */
    private Drawing<?> drawing;
    /**
     * 当前已写入的行号（0 为表头行）
     */
    private int rowIndex = -1;

    /**
     * @param owner              所属工作簿
     * @param sheet              底层工作表
     * @param columns            模型模式列元数据（行数据模式为 null）
     * @param headers            表头文本
     * @param headerComments     动态表头批注（按列顺序，null 表示不写批注；模型模式忽略此项）
     * @param defaultColumnWidth 未声明列宽时的默认列宽（0 表示不设置）
     * @param sheetHooks         工作表级写钩子（表头写入前执行）
     * @param cellHooks          单元格级写钩子
     */
    ExcelSheet(ExcelWorkbook owner, Sheet sheet, List<ExcelColumns.Column> columns, List<String> headers,
               List<String> headerComments, int defaultColumnWidth, List<SheetWriteHook> sheetHooks,
               List<CellWriteHook> cellHooks) {
        this.owner = owner;
        this.sheet = sheet;
        this.columns = columns;
        this.headers = List.copyOf(headers);
        this.headerComments = headerComments == null
                ? null : Collections.unmodifiableList(new ArrayList<>(headerComments));
        this.defaultColumnWidth = defaultColumnWidth;
        this.cellHooks = List.copyOf(cellHooks);
        for (var hook : sheetHooks) {
            hook.afterSheetCreate(sheet);
        }
        writeHead();
    }

    /**
     * 所属工作簿（供写钩子取工作簿级复用样式）。
     *
     * @return 所属工作簿
     */
    public ExcelWorkbook getWorkbook() {
        return owner;
    }

    /**
     * 底层工作表。
     *
     * @return 工作表
     */
    public Sheet getSheet() {
        return sheet;
    }

    /**
     * 追加数据行：模型模式元素为实体对象，行数据模式元素为按列顺序排列的值列表。
     *
     * @param rows 数据行
     */
    public void write(List<?> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        for (var item : rows) {
            writeLine(item);
        }
    }

    /**
     * 写入表头行：套表头样式、写列宽与批注，并触发单元格级写钩子。
     */
    private void writeHead() {
        var row = sheet.createRow(0);
        rowIndex = 0;
        for (int i = 0; i < headers.size(); i++) {
            var cell = row.createCell(i);
            cell.setCellStyle(owner.headStyle());
            var header = headers.get(i);
            if (header != null) {
                cell.setCellValue(header);
            }
            if (columns != null) {
                var column = columns.get(i);
                if (column.width() > 0) {
                    sheet.setColumnWidth(i, column.width() * 256);
                } else if (defaultColumnWidth > 0) {
                    sheet.setColumnWidth(i, defaultColumnWidth);
                }
                ExcelCommentWriter.write(cell, column.comment(), column.commentWidth());
            } else if (headerComments != null && i < headerComments.size()) {
                var comment = headerComments.get(i);
                if (comment != null && !comment.isBlank()) {
                    ExcelCommentWriter.write(cell, comment.strip(), i + HEADER_COMMENT_WIDTH);
                }
            }
            for (var hook : cellHooks) {
                hook.afterCellWrite(this, cell, 0, i, header, true);
            }
        }
    }

    /**
     * 写入一行。
     *
     * @param item 实体对象或按列顺序排列的值列表
     */
    private void writeLine(Object item) {
        var row = sheet.createRow(++rowIndex);
        if (columns == null) {
            var values = (List<?>) item;
            for (int i = 0; i < values.size(); i++) {
                writeCell(row, i, values.get(i));
            }
            return;
        }
        for (int i = 0; i < columns.size(); i++) {
            writeCell(row, i, valueOf(columns.get(i), item));
        }
    }

    /**
     * 取实体对象在指定列上的值（有转换器时按转换器结果写格）。
     *
     * @param column 列元数据
     * @param item   实体对象
     * @return 单元格值
     */
    private static Object valueOf(ExcelColumns.Column column, Object item) {
        Object raw;
        try {
            raw = column.field().get(item);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("读取导出字段[" + column.field().getName() + "]失败", e);
        }
        var converter = column.converter();
        if (converter == null) {
            return raw;
        }
        @SuppressWarnings("unchecked")
        var typed = (ExcelConverter<Object>) converter;
        return typed.write(raw, column.field());
    }

    /**
     * 写入单元格：先套内容样式，再写值/媒体，最后触发单元格级写钩子。
     *
     * @param row         行
     * @param columnIndex 列号
     * @param value       单元格值
     */
    private void writeCell(Row row, int columnIndex, Object value) {
        var cell = row.createCell(columnIndex);
        cell.setCellStyle(owner.bodyStyle());
        if (value instanceof MediaCell media) {
            writeMedia(cell, media);
        } else if (value != null) {
            writeValue(cell, value);
        }
        for (var hook : cellHooks) {
            hook.afterCellWrite(this, cell, row.getRowNum(), columnIndex, value, false);
        }
    }

    /**
     * 按值的实际类型写格（日期自动套日期格式，与替换前口径一致）。
     *
     * @param cell  单元格
     * @param value 值
     */
    private void writeValue(Cell cell, Object value) {
        if (value instanceof CharSequence text) {
            cell.setCellValue(text.toString());
        } else if (value instanceof Boolean bool) {
            cell.setCellValue(bool);
        } else if (value instanceof LocalDateTime dateTime) {
            cell.setCellValue(dateTime);
            cell.setCellStyle(owner.dateTimeStyle());
        } else if (value instanceof LocalDate date) {
            cell.setCellValue(date);
            cell.setCellStyle(owner.dateStyle());
        } else if (value instanceof Date date) {
            cell.setCellValue(date);
            cell.setCellStyle(owner.dateTimeStyle());
        } else if (value instanceof Number number) {
            cell.setCellValue(number.doubleValue());
        } else {
            //枚举等无转换器的类型按名称落格
            cell.setCellValue(String.valueOf(value));
        }
    }

    /**
     * 写入媒体单元格：文本 + 超链接 + 内嵌图片（锚点语义为距单元格四边的像素）。
     *
     * @param cell  单元格
     * @param media 媒体载荷
     */
    private void writeMedia(Cell cell, MediaCell media) {
        if (media.getText() != null) {
            cell.setCellValue(media.getText());
        }
        if (media.getUrl() != null && !media.getUrl().isEmpty()) {
            var helper = owner.rawWorkbook().getCreationHelper();
            var hyperlink = helper.createHyperlink(HyperlinkType.URL);
            hyperlink.setAddress(media.getUrl());
            hyperlink.setFirstRow(cell.getRowIndex());
            hyperlink.setLastRow(cell.getRowIndex());
            hyperlink.setFirstColumn(cell.getColumnIndex());
            hyperlink.setLastColumn(cell.getColumnIndex());
            cell.setHyperlink(hyperlink);
        }
        for (var image : media.getImages()) {
            var pictureIndex = owner.rawWorkbook().addPicture(image.data(), pictureType(image.data()));
            var anchor = new XSSFClientAnchor(
                    Units.toEMU(image.left()), Units.toEMU(image.top()),
                    -Units.toEMU(image.right()), -Units.toEMU(image.bottom()),
                    cell.getColumnIndex(), cell.getRowIndex(),
                    cell.getColumnIndex() + 1, cell.getRowIndex() + 1);
            anchor.setAnchorType(ClientAnchor.AnchorType.MOVE_DONT_RESIZE);
            drawing().createPicture(anchor, pictureIndex);
        }
    }

    /**
     * 图片/批注绘图对象（整表复用同一实例）。
     *
     * @return 绘图对象
     */
    private Drawing<?> drawing() {
        if (drawing == null) {
            drawing = sheet.createDrawingPatriarch();
        }
        return drawing;
    }

    /**
     * 按文件头判定图片类型：仅识别 JPEG，其余按 PNG 处理（与替换前口径一致）。
     *
     * @param data 图片字节
     * @return POI 图片类型
     */
    private static int pictureType(byte[] data) {
        if (data != null && data.length > IMAGE_MARK_LENGTH
                && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8 && (data[2] & 0xFF) == 0xFF) {
            return Workbook.PICTURE_TYPE_JPEG;
        }
        return Workbook.PICTURE_TYPE_PNG;
    }
}

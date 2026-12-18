package com.openloom.core.excel.write;

import com.openloom.core.excel.ExcelColumns;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.util.List;

/**
 * 导出工作簿：封装 {@link SXSSFWorkbook}，按行窗口流式写盘，并集中持有可复用的样式。
 * <p>样式口径：表头为灰底（25% 灰）、四边细边框、加粗宋体、水平垂直居中；
 * 内容为 10 号字、水平垂直居中，边框与填充随默认（无）。</p>
 * <p>样式均在工作簿级创建一次并缓存，避免大表逐格创建样式触发 Excel 的样式数量上限。</p>
 */
public final class ExcelWorkbook implements Closeable {
    /**
     * 内存中保留的行数，超出部分刷入临时文件
     */
    private static final int ROW_ACCESS_WINDOW_SIZE = 200;
    /**
     * 表头字体名称
     */
    private static final String HEAD_FONT_NAME = "宋体";
    /**
     * 内容字体字号（磅）
     */
    private static final int BODY_FONT_SIZE = 10;
    /**
     * 日期时间格式
     */
    private static final String DATE_TIME_FORMAT = "yyyy-MM-dd HH:mm:ss";
    /**
     * 日期格式
     */
    private static final String DATE_FORMAT = "yyyy-MM-dd";
    /**
     * 未声明列宽时的默认列宽（POI 宽度单位，1/256 字符；替换前的固定值）
     */
    public static final int DEFAULT_COLUMN_WIDTH_UNITS = 5_000;

    /**
     * 底层工作簿
     */
    private final SXSSFWorkbook workbook;
    /**
     * 样式参数
     */
    private final ExcelStyles styles;
    /**
     * 表头样式
     */
    private CellStyle headStyle;
    /**
     * 内容基础样式
     */
    private CellStyle bodyStyle;
    /**
     * 内容换行样式
     */
    private CellStyle wrappedBodyStyle;
    /**
     * 内容日期时间样式
     */
    private CellStyle dateTimeStyle;
    /**
     * 内容日期样式
     */
    private CellStyle dateStyle;

    /**
     * @param styles 样式参数
     */
    public ExcelWorkbook(ExcelStyles styles) {
        this.workbook = new SXSSFWorkbook(ROW_ACCESS_WINDOW_SIZE);
        //临时文件压缩：60 万行导出时磁盘占用可控
        this.workbook.setCompressTempFiles(true);
        this.styles = styles == null ? ExcelStyles.defaults() : styles;
    }

    /**
     * 创建按模型类映射列的导出页（表头、列宽、批注取自 {@code @ExcelColumn}/{@code @ExcelNotation}）。
     *
     * @param sheetName           工作表名
     * @param modelClass          导出实体类
     * @param defaultColumnWidth  未声明列宽时的默认列宽（POI 宽度单位，0 表示不设置）
     * @return 导出页
     */
    public ExcelSheet createModelSheet(String sheetName, Class<?> modelClass, int defaultColumnWidth) {
        var columns = ExcelColumns.of(modelClass);
        var headers = columns.stream().map(ExcelColumns.Column::header).toList();
        return new ExcelSheet(this, workbook.createSheet(sheetName), columns, headers, null,
                defaultColumnWidth, List.of(), List.of());
    }

    /**
     * 创建按表头文本导出的数据页（行数据由调用方按列顺序给出）。
     *
     * @param sheetName 工作表名
     * @param headers   表头文本（按列顺序）
     * @return 导出页
     */
    public ExcelSheet createSheet(String sheetName, List<String> headers) {
        return createSheet(sheetName, headers, (List<String>) null, List.of(), List.of());
    }

    /**
     * 创建按表头文本导出并给表头单元格写批注的数据页。
     *
     * @param sheetName      工作表名
     * @param headers        表头文本（按列顺序）
     * @param headerComments 表头批注（按列顺序，null 表示不写；对应项为空或空白时不写批注）
     * @return 导出页
     */
    public ExcelSheet createSheet(String sheetName, List<String> headers, List<String> headerComments) {
        return createSheet(sheetName, headers, headerComments, List.of(), List.of());
    }

    /**
     * 创建按表头文本导出的数据页，并注册工作表级/单元格级写钩子。
     *
     * @param sheetName  工作表名
     * @param headers    表头文本（按列顺序）
     * @param sheetHooks 工作表级写钩子（表头写入前执行，用于设置列宽）
     * @param cellHooks  单元格级写钩子（每格写完后执行）
     * @return 导出页
     */
    public ExcelSheet createSheet(String sheetName, List<String> headers,
                                  List<SheetWriteHook> sheetHooks, List<CellWriteHook> cellHooks) {
        return createSheet(sheetName, headers, null, sheetHooks, cellHooks);
    }

    /**
     * 创建按表头文本导出的数据页，可写表头批注并注册工作表级/单元格级写钩子。
     *
     * @param sheetName      工作表名
     * @param headers        表头文本（按列顺序）
     * @param headerComments 表头批注（按列顺序，null 表示不写；对应项为空或空白时不写批注）
     * @param sheetHooks     工作表级写钩子（表头写入前执行，用于设置列宽）
     * @param cellHooks      单元格级写钩子（每格写完后执行）
     * @return 导出页
     */
    public ExcelSheet createSheet(String sheetName, List<String> headers, List<String> headerComments,
                                  List<SheetWriteHook> sheetHooks, List<CellWriteHook> cellHooks) {
        return new ExcelSheet(this, workbook.createSheet(sheetName), null, headers, headerComments, 0,
                sheetHooks, cellHooks);
    }

    /**
     * 表头样式。
     *
     * @return 表头样式
     */
    public CellStyle headStyle() {
        if (headStyle == null) {
            var style = workbook.createCellStyle();
            style.setWrapText(true);
            style.setVerticalAlignment(VerticalAlignment.CENTER);
            style.setAlignment(HorizontalAlignment.CENTER);
            style.setLocked(true);
            style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            style.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            style.setFillBackgroundColor(IndexedColors.WHITE.getIndex());
            style.setBorderTop(BorderStyle.THIN);
            style.setBorderBottom(BorderStyle.THIN);
            style.setBorderLeft(BorderStyle.THIN);
            style.setBorderRight(BorderStyle.THIN);
            var font = workbook.createFont();
            font.setFontName(HEAD_FONT_NAME);
            font.setFontHeightInPoints((short) styles.getHeadFontSize());
            font.setBold(true);
            style.setFont(font);
            headStyle = style;
        }
        return headStyle;
    }

    /**
     * 内容基础样式。
     *
     * @return 内容样式
     */
    public CellStyle bodyStyle() {
        if (bodyStyle == null) {
            var style = workbook.createCellStyle();
            var font = workbook.createFont();
            font.setFontHeightInPoints((short) BODY_FONT_SIZE);
            style.setFont(font);
            style.setWrapText(styles.isWrapped());
            style.setVerticalAlignment(VerticalAlignment.CENTER);
            style.setAlignment(HorizontalAlignment.CENTER);
            bodyStyle = style;
        }
        return bodyStyle;
    }

    /**
     * 内容换行样式（多文件附件单元格使用，工作簿级复用）。
     *
     * @return 换行样式
     */
    public CellStyle wrappedBodyStyle() {
        if (wrappedBodyStyle == null) {
            var style = workbook.createCellStyle();
            style.cloneStyleFrom(bodyStyle());
            style.setWrapText(true);
            wrappedBodyStyle = style;
        }
        return wrappedBodyStyle;
    }

    /**
     * 内容日期时间样式（{@code yyyy-MM-dd HH:mm:ss}）。
     *
     * @return 日期时间样式
     */
    public CellStyle dateTimeStyle() {
        if (dateTimeStyle == null) {
            dateTimeStyle = dateStyle(DATE_TIME_FORMAT);
        }
        return dateTimeStyle;
    }

    /**
     * 内容日期样式（{@code yyyy-MM-dd}）。
     *
     * @return 日期样式
     */
    public CellStyle dateStyle() {
        if (dateStyle == null) {
            dateStyle = dateStyle(DATE_FORMAT);
        }
        return dateStyle;
    }

    /**
     * 基于内容基础样式追加数据格式。
     *
     * @param format 数据格式
     * @return 样式
     */
    private CellStyle dateStyle(String format) {
        var style = workbook.createCellStyle();
        style.cloneStyleFrom(bodyStyle());
        style.setDataFormat(workbook.createDataFormat().getFormat(format));
        return style;
    }

    /**
     * 底层工作簿（供同包导出页写图片、超链接使用）。
     *
     * @return 底层工作簿
     */
    SXSSFWorkbook rawWorkbook() {
        return workbook;
    }

    /**
     * 写出工作簿（文件）。
     *
     * @param file 目标文件
     * @throws IOException 写出失败
     */
    public void writeTo(File file) throws IOException {
        try (var output = new FileOutputStream(file)) {
            workbook.write(output);
        }
    }

    /**
     * 写出工作簿（输出流）。输出流由调用方负责关闭。
     *
     * @param output 目标输出流
     * @throws IOException 写出失败
     */
    public void writeTo(OutputStream output) throws IOException {
        workbook.write(output);
    }

    /**
     * 释放工作簿并清理临时文件；调用前必须已完成写出。
     */
    @Override
    public void close() {
        try {
            workbook.close();
        } catch (IOException e) {
            //临时文件清理失败不影响已写出的文件，按非受检异常上抛
            throw new UncheckedIOException("清理Excel临时文件失败", e);
        }
    }
}

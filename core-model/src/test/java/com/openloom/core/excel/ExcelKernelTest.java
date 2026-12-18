package com.openloom.core.excel;

import com.openloom.core.excel.annotation.ExcelNotation;
import com.openloom.core.domain.user.Gender;
import com.openloom.core.domain.user.SimpleSysUserDTO;
import com.openloom.core.excel.annotation.ExcelColumn;
import com.openloom.core.excel.converter.ExcelEnumConverter;
import com.openloom.core.excel.converter.ExcelListConverter;
import com.openloom.core.excel.model.MediaCell;
import com.openloom.core.excel.read.ExcelReader;
import com.openloom.core.excel.write.ExcelWorkbook;
import com.openloom.core.excel.ExcelUtils;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Comment;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.util.Units;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFClientAnchor;
import org.apache.poi.xssf.usermodel.XSSFDrawing;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Excel 内核读写用例：xlsx/xls 逐类型读取、模型往返、批注、空行与缺口、分批回调。
 * <p>纯内存夹具，不启动 Solon 容器、不连库、不落磁盘（SXSSF 临时文件由工作簿自行清理）。</p>
 */
class ExcelKernelTest {

    /**
     * 往返模型：覆盖文本/整数/小数/日期/日期时间/布尔/枚举/集合/带批注表头
     */
    public static class RowModel {
        /**
         * 文本列
         */
        @ExcelColumn(value = "用户名", index = 0)
        @ExcelNotation("必填项")
        private String name;
        /**
         * 整数列
         */
        @ExcelColumn(value = "数量", index = 1)
        private Integer count;
        /**
         * 小数列
         */
        @ExcelColumn(value = "金额", index = 2)
        private BigDecimal amount;
        /**
         * 日期列
         */
        @ExcelColumn(value = "日期", index = 3)
        private LocalDate day;
        /**
         * 日期时间列
         */
        @ExcelColumn(value = "时间", index = 4)
        private LocalDateTime time;
        /**
         * 布尔列
         */
        @ExcelColumn(value = "启用", index = 5)
        private Boolean enable;
        /**
         * 枚举列（严格按名称转换）
         */
        @ExcelColumn(value = "颜色", index = 6, converter = ExcelEnumConverter.class)
        private Color color;
        /**
         * 集合列（英文分号分隔）
         */
        @ExcelColumn(value = "标签", index = 7, converter = ExcelListConverter.class)
        private List<String> tags;

        /**
         * 颜色枚举（转换器按名称严格匹配）
         */
        public enum Color {
            /**
             * 红
             */
            RED,
            /**
             * 绿
             */
            GREEN
        }
    }

    @Test
    void modelRoundTripKeepsTypedValues() throws IOException {
        var model = new RowModel();
        model.name = "张三";
        model.count = 1001;
        model.amount = new BigDecimal("12.50");
        model.day = LocalDate.of(2026, 1, 2);
        model.time = LocalDateTime.of(2026, 1, 2, 13, 14, 15);
        model.enable = true;
        model.color = RowModel.Color.GREEN;
        model.tags = List.of("甲", "乙");

        var bytes = write(List.of(model));
        List<RowModel> rows;
        try (var input = new ByteArrayInputStream(bytes)) {
            rows = ExcelReader.read(input, RowModel.class);
        }
        assertEquals(1, rows.size());
        var read = rows.getFirst();
        assertEquals("张三", read.name);
        assertEquals(1001, read.count);
        assertEquals(0, new BigDecimal("12.5").compareTo(read.amount));
        assertEquals(LocalDate.of(2026, 1, 2), read.day);
        assertEquals(LocalDateTime.of(2026, 1, 2, 13, 14, 15), read.time);
        assertEquals(Boolean.TRUE, read.enable);
        assertEquals(RowModel.Color.GREEN, read.color);
        assertEquals(List.of("甲", "乙"), read.tags);
    }

    @Test
    void headRowCarriesNotationComment() throws IOException {
        var model = new RowModel();
        model.name = "张三";
        var bytes = write(List.of(model));
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            var head = workbook.getSheetAt(0).getRow(0).getCell(0);
            Comment comment = head.getCellComment();
            assertTrue(comment != null && "必填项".equals(comment.getString().getString()));
        }
    }

    @Test
    void dynamicHeaderCarriesColumnComments() throws IOException {
        byte[] bytes;
        try (var output = new ByteArrayOutputStream(); var workbook = new ExcelWorkbook(null)) {
            workbook.createSheet("数据", List.of("ID", "名称", "备注", "创建时间"),
                            Arrays.asList("主键", null, " ", "创建人"))
                    .write(List.of(List.of("1", "张三", "a001", "2026-11-12")));
            //批注列表短于表头：越界列不写批注（不抛异常）
            workbook.createSheet("短批注", List.of("A", "B", "C"), List.of("仅A"))
                    .write(List.of(List.of("1", "2", "3")));
            workbook.writeTo(output);
            bytes = output.toByteArray();
        }
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            var head = workbook.getSheetAt(0).getRow(0);
            var idComment = head.getCell(0).getCellComment();
            assertTrue(idComment != null && "主键".equals(idComment.getString().getString()),
                    "动态表头按列顺序写列注释批注");
            assertNull(head.getCell(1).getCellComment(), "未注释列（null）不写批注");
            assertNull(head.getCell(2).getCellComment(), "空白注释不写批注");
            var remarkComment = head.getCell(3).getCellComment();
            assertTrue(remarkComment != null && "创建人".equals(remarkComment.getString().getString()),
                    "注释与表头按列对齐");
            assertNull(workbook.getSheetAt(1).getRow(0).getCell(2).getCellComment(),
                    "批注列表不足时缺省不写，不影响其余列");
        }
    }

    @Test
    void exportStylesKeepBaselineContract() throws IOException {
        var user = new SimpleSysUserDTO();
        user.setId(1001L);
        user.setAccount("a001");
        user.setName("张三");
        user.setGender(Gender.MAN);
        var output = new ByteArrayOutputStream();
        ExcelUtils.exportExcel(output, List.of(user), "基线探针", SimpleSysUserDTO.class);
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(output.toByteArray()))) {
            //样式按工作簿级复用：默认样式 + 表头 + 内容，不随行数增长
            assertEquals(3, workbook.getNumCellStyles());
            assertEquals(3, workbook.getNumberOfFonts());
            var sheet = workbook.getSheetAt(0);
            assertEquals("基线探针1", sheet.getSheetName());
            for (int i = 0; i < 4; i++) {
                assertEquals(ExcelWorkbook.DEFAULT_COLUMN_WIDTH_UNITS, sheet.getColumnWidth(i));
            }
            var header = (XSSFCellStyle) sheet.getRow(0).getCell(0).getCellStyle();
            assertEquals("宋体", header.getFont().getFontName());
            assertEquals(10, header.getFont().getFontHeightInPoints());
            assertTrue(header.getFont().getBold());
            assertEquals(FillPatternType.SOLID_FOREGROUND, header.getFillPattern());
            assertEquals(IndexedColors.GREY_25_PERCENT.getIndex(), header.getFillForegroundColor());
            assertEquals(IndexedColors.WHITE.getIndex(), header.getFillBackgroundColor());
            assertEquals(BorderStyle.THIN, header.getBorderTop());
            assertEquals(BorderStyle.THIN, header.getBorderBottom());
            assertEquals(BorderStyle.THIN, header.getBorderLeft());
            assertEquals(BorderStyle.THIN, header.getBorderRight());
            assertEquals(HorizontalAlignment.CENTER, header.getAlignment());
            assertEquals(VerticalAlignment.CENTER, header.getVerticalAlignment());
            assertTrue(header.getWrapText());
            assertTrue(header.getLocked());

            //长整型 ID 经转换器写为文本，避免被 Excel 截断为 15 位有效数字
            var dataCell = sheet.getRow(1).getCell(0);
            assertEquals(CellType.STRING, dataCell.getCellType());
            assertEquals("1001", dataCell.getStringCellValue());
            var body = (XSSFCellStyle) dataCell.getCellStyle();
            assertEquals("Calibri", body.getFont().getFontName());
            assertEquals(10, body.getFont().getFontHeightInPoints());
            assertEquals(FillPatternType.NO_FILL, body.getFillPattern());
            assertEquals(BorderStyle.NONE, body.getBorderTop());
            assertEquals(HorizontalAlignment.CENTER, body.getAlignment());
            assertTrue(body.getWrapText());
        }
    }

    @Test
    void xlsFixtureReadsTypedCells() throws IOException {
        //xls 上限 65536 行，走 HSSF 全量读取；表头行为索引 0
        var bytes = xlsFixture(1001, LocalDateTime.of(2026, 1, 2, 3, 4, 5));
        var text = ExcelReader.readRawRows(new ByteArrayInputStream(bytes));
        assertEquals(2, text.size());
        assertEquals(List.of("数量", "日期", "启用"), text.get(0));
        assertEquals("1001", text.get(1).get(0));
        assertEquals("2026-01-02 03:04:05", text.get(1).get(1));
        assertEquals("true", text.get(1).get(2));
    }

    @Test
    void xlsxFormulaUsesCachedValue() throws IOException {
        try (var workbook = new XSSFWorkbook(); var output = new ByteArrayOutputStream()) {
            var row = workbook.createSheet("数据").createRow(0);
            row.createCell(0).setCellValue("合计");
            var formula = row.createCell(1);
            formula.setCellFormula("1+1");
            //求值把缓存值写回单元格，事件模型只读 <v> 中的缓存值
            workbook.getCreationHelper().createFormulaEvaluator().evaluateFormulaCell(formula);
            workbook.write(output);
            var rows = ExcelReader.readRawRows(new ByteArrayInputStream(output.toByteArray()));
            //表头与公式同在首行，读回时包含表头行
            assertEquals("2", rows.get(0).get(1));
        }
    }

    @Test
    void rawRowsKeepGapsAndSkipBlankRows() throws IOException {
        try (var workbook = new XSSFWorkbook(); var output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("数据");
            sheet.createRow(0).createCell(0).setCellValue("甲");
            //第 2 行整行空白：读取时跳过
            var second = sheet.createRow(1);
            second.createCell(0).setCellValue("丙");
            second.createCell(2).setCellValue("戊");
            workbook.write(output);
            var rows = ExcelReader.readRawRows(new ByteArrayInputStream(output.toByteArray()));
            assertEquals(List.of("甲"), rows.get(0));
            assertEquals(3, rows.get(1).size());
            assertNull(rows.get(1).get(1));
            assertEquals("戊", rows.get(1).get(2));
        }
    }

    @Test
    void batchReadSplitsBySize() throws IOException {
        var models = new ArrayList<RowModel>();
        for (int i = 1; i <= 5; i++) {
            var model = new RowModel();
            model.name = "用户" + i;
            models.add(model);
        }
        var bytes = write(models);
        var sizes = new ArrayList<Integer>();
        try (var input = new ByteArrayInputStream(bytes)) {
            ExcelReader.read(input, RowModel.class, 2, batch -> sizes.add(batch.size()));
        }
        assertEquals(List.of(2, 2, 1), sizes);
    }

    @Test
    void mediaCellWritesPictureTextAndLink() throws IOException {
        var png = Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");
        var media = MediaCell.ofImagesAndText(
                List.of(new MediaCell.Image(png, 1, 2, 3, 4)), "降级名称", "https://example.com/a");
        var bytes = writeLines(List.of(List.of(media)));
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            var sheet = workbook.getSheetAt(0);
            var cell = sheet.getRow(1).getCell(0);
            assertEquals("降级名称", cell.getStringCellValue());
            assertEquals("https://example.com/a", cell.getHyperlink().getAddress());
            var drawing = (XSSFDrawing) sheet.getDrawingPatriarch();
            assertEquals(1, drawing.getShapes().size());
            var anchor = (XSSFClientAnchor) drawing.getShapes().get(0).getAnchor();
            assertEquals(0, anchor.getCol1());
            assertEquals(1, anchor.getCol2());
            assertEquals(1, anchor.getRow1());
            assertEquals(2, anchor.getRow2());
            //left/top 为距左/上边缘像素，right/bottom 为距右/下边缘像素（写盘后为相对右锚点的负偏移）
            assertEquals(Units.toEMU(1), anchor.getDx1());
            assertEquals(Units.toEMU(2), anchor.getDy1());
            assertEquals(-Units.toEMU(3), anchor.getDx2());
            assertEquals(-Units.toEMU(4), anchor.getDy2());
        }
    }

    @Test
    void textMediaCellKeepsHyperlink() throws IOException {
        var media = MediaCell.ofText("附件.png", "https://example.com/b");
        var bytes = writeLines(List.of(List.of(media)));
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            var cell = workbook.getSheetAt(0).getRow(1).getCell(0);
            assertEquals("附件.png", cell.getStringCellValue());
            assertEquals("https://example.com/b", cell.getHyperlink().getAddress());
        }
    }

    @Test
    void writeSplitsSheetsByPageSize() throws Exception {
        //共 60001 行，按 PAGE_SIZE=60000 拆成 2 个 sheet
        var data = new ArrayList<PlainRow>(60_001);
        for (int i = 0; i < 60_001; i++) {
            var row = new PlainRow();
            row.value = "行" + i;
            data.add(row);
        }
        var output = new ByteArrayOutputStream();
        com.openloom.core.excel.ExcelUtils.exportExcel(output, data, "拆分", PlainRow.class);
        try (var pkg = OPCPackage.open(new ByteArrayInputStream(output.toByteArray()))) {
            var sheets = new XSSFReader(pkg).getSheetsData();
            int count = 0;
            while (sheets.hasNext()) {
                sheets.next().close();
                count++;
            }
            assertEquals(2, count);
        }
    }

    /**
     * 单列导出模型
     */
    public static class PlainRow {
        /**
         * 文本列
         */
        @ExcelColumn(value = "值", index = 0)
        private String value;
    }

    /**
     * 用新内核写出 xlsx。
     *
     * @param rows 数据行
     * @return xlsx 字节
     * @throws IOException 写出失败
     */
    private static byte[] write(List<RowModel> rows) throws IOException {
        try (var output = new ByteArrayOutputStream(); var workbook = new ExcelWorkbook(null)) {
            workbook.createModelSheet("数据", RowModel.class, ExcelWorkbook.DEFAULT_COLUMN_WIDTH_UNITS).write(rows);
            workbook.writeTo(output);
            return output.toByteArray();
        }
    }

    /**
     * 用新内核写出按列顺序排列的行（单列）。
     *
     * @param rows 数据行
     * @return xlsx 字节
     * @throws IOException 写出失败
     */
    private static byte[] writeLines(List<? extends List<?>> rows) throws IOException {
        try (var output = new ByteArrayOutputStream(); var workbook = new ExcelWorkbook(null)) {
            workbook.createSheet("数据", List.of("附件")).write(rows);
            workbook.writeTo(output);
            return output.toByteArray();
        }
    }

    /**
     * 构造最小 xls 夹具（表头 + 一行数据）。
     *
     * @param count 数字列值
     * @param time  日期时间列值
     * @return xls 字节
     * @throws IOException 写出失败
     */
    private static byte[] xlsFixture(int count, LocalDateTime time) throws IOException {
        try (var workbook = new HSSFWorkbook(); var output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("数据");
            var head = sheet.createRow(0);
            head.createCell(0).setCellValue("数量");
            head.createCell(1).setCellValue("日期");
            head.createCell(2).setCellValue("启用");
            var row = sheet.createRow(1);
            row.createCell(0).setCellValue(count);
            var dateCell = row.createCell(1);
            var style = workbook.createCellStyle();
            style.setDataFormat(workbook.createDataFormat().getFormat("yyyy-mm-dd hh:mm:ss"));
            dateCell.setCellStyle(style);
            dateCell.setCellValue(time);
            row.createCell(2).setCellValue(true);
            workbook.write(output);
            return output.toByteArray();
        }
    }
}

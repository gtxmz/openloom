package com.openloom.core.service.impl.ai;

import com.openloom.common.exception.ArgumentException;
import com.openloom.core.domain.ai.AiImageSourceEnum;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.hslf.usermodel.HSLFSlideShow;
import org.apache.poi.hslf.usermodel.HSLFTextBox;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.common.usermodel.PictureType;
import org.apache.poi.sl.usermodel.PictureData;
import org.apache.poi.util.Units;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Rectangle;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文档解析口径的防漂移钉子。
 * <p>背景：知识库编码的入口是对 txt/md/html/docx/doc/xls/xlsx/ppt/pptx/pdf 十格式统一解析为「段落序列 + 图片锚点」。
 * 本测试钉住各格式的段落切分与图片锚定行为（编码兜底、外链/内嵌图片、docx 表格与内嵌图、
 * doc 域指令清理与表格行、Excel 工作表与公式求值、PPT 表格与内嵌图、pdf 文本层缺失与加密判定），
 * 防止解析口径漂移导致知识块内容或配图归属异常。</p>
 */
class AiDocParserTest {
    /**
     * 1x1 透明 PNG（最小合法 PNG 载荷）
     */
    private static final byte[] PNG_BYTES = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");
    /**
     * 1x1 透明 GIF 的 data:base64 前缀（mime 决定扩展名，载荷本身不解码）
     */
    private static final String GIF_DATA_PREFIX = "data:image/gif;base64,R0lGODlhAQABAIAAAP///wAAACH5BAEAAAAALAAAAAABAAEAAAICRAEAOw==";

    /**
     * 不支持的扩展名：抛参数异常
     */
    @Test
    void unsupportedExtThrows() {
        assertThrows(ArgumentException.class, () -> AiDocParser.parse("exe", new byte[]{1}, 10));
    }

    /**
     * txt 解码：UTF-8（含BOM去除）正常读取，非法 UTF-8 按 GBK 兜底
     *
     * @throws IOException 解析失败时抛出（用例内不应发生）
     */
    @Test
    void txtDecodesUtf8AndFallsBackToGbk() throws IOException {
        var utf8 = "\uFEFF第一行\n第二行".getBytes(StandardCharsets.UTF_8);
        var doc = AiDocParser.parse("txt", utf8, 10);
        assertEquals(2, doc.getParagraphs().size());
        assertEquals("第一行", doc.getParagraphs().get(0));
        assertEquals("第二行", doc.getParagraphs().get(1));

        // GBK「中文行」字节，必非法 UTF-8
        var gbk = new byte[]{(byte) 0xD6, (byte) 0xD0, (byte) 0xCE, (byte) 0xC4, (byte) 0xD0, (byte) 0xD0};
        var gbkDoc = AiDocParser.parse("txt", gbk, 10);
        assertEquals("中文行", gbkDoc.getParagraphs().get(0));
    }

    /**
     * md 图片提取：外链记URL、data:base64 解码为内嵌图、相对路径跳过；图片锚点为其所在行
     *
     * @throws IOException 解析失败时抛出（用例内不应发生）
     */
    @Test
    void mdExtractsUrlInlineAndSkipsRelativeImages() throws IOException {
        var dataPng = "data:image/png;base64," + Base64.getEncoder().encodeToString(PNG_BYTES);
        var text = "# 标题\n"
                + "![外链](https://example.com/a.png)\n"
                + "正文一\n"
                + "![内嵌](" + dataPng + ")\n"
                + "相对图 ![相对](images/b.png)";
        var doc = AiDocParser.parse("md", text.getBytes(StandardCharsets.UTF_8), 10);
        assertEquals(5, doc.getParagraphs().size());
        assertEquals(2, doc.getImages().size());
        var url = doc.getImages().get(1).get(0);
        assertEquals(AiImageSourceEnum.URL, url.getSource());
        assertEquals("https://example.com/a.png", url.getUrl());
        assertEquals("外链", url.getName());
        var embed = doc.getImages().get(3).get(0);
        assertEquals(AiImageSourceEnum.EMBED, embed.getSource());
        assertEquals("png", embed.getExt());
        assertEquals("内嵌", embed.getName());
        assertArrayEquals(PNG_BYTES, embed.getData());
    }

    /**
     * html 段落与图片锚点：叶子块元素按文档顺序成为段落；img 锚到所在块，body 直属 img 锚到末段
     *
     * @throws IOException 解析失败时抛出（用例内不应发生）
     */
    @Test
    void htmlBlocksAndImageAnchors() throws IOException {
        var html = "<html><body><h1>标题一</h1>"
                + "<p>段落一 <img src=\"https://example.com/h.png\" alt=\"图一\"></p>"
                + "<p>段落二 <img src=\"" + GIF_DATA_PREFIX + "\" alt=\"图二\"></p>"
                + "<img src=\"https://example.com/tail.png\" alt=\"尾图\">"
                + "</body></html>";
        var doc = AiDocParser.parse("html", html.getBytes(StandardCharsets.UTF_8), 10);
        assertEquals(3, doc.getParagraphs().size());
        assertEquals("标题一", doc.getParagraphs().get(0));
        assertEquals("段落一", doc.getParagraphs().get(1));
        assertEquals("段落二", doc.getParagraphs().get(2));
        assertEquals(1, doc.getImages().get(1).size());
        assertEquals(AiImageSourceEnum.URL, doc.getImages().get(1).get(0).getSource());
        // 末段：先附加段落二的内嵌图，再附加无块可归的 body 直属外链图
        var tailImages = doc.getImages().get(2);
        assertEquals(2, tailImages.size());
        assertEquals(AiImageSourceEnum.EMBED, tailImages.get(0).getSource());
        assertEquals("gif", tailImages.get(0).getExt());
        assertEquals(AiImageSourceEnum.URL, tailImages.get(1).getSource());
        assertEquals("https://example.com/tail.png", tailImages.get(1).getUrl());
    }

    /**
     * docx 段落、表格与内嵌图：按 body 顺序取段落；表格行以竖线拼接；内嵌图锚定所在段落
     *
     * @throws IOException          生成或解析失败时抛出
     * @throws InvalidFormatException 图片格式识别失败时抛出（用例内不应发生）
     */
    @Test
    void docxParagraphsTableAndEmbeddedImage() throws IOException, InvalidFormatException {
        var out = new ByteArrayOutputStream();
        try (var document = new XWPFDocument()) {
            document.createParagraph().createRun().setText("正文一");
            var table = document.createTable(1, 2);
            table.getRow(0).getCell(0).setText("A");
            table.getRow(0).getCell(1).setText("B");
            var pictureParagraph = document.createParagraph();
            var run = pictureParagraph.createRun();
            try (var in = new ByteArrayInputStream(PNG_BYTES)) {
                run.addPicture(in, PictureType.PNG, "pic.png", Units.toEMU(10), Units.toEMU(10));
            }
            document.write(out);
        }
        var doc = AiDocParser.parse("docx", out.toByteArray(), 10);
        assertEquals(3, doc.getParagraphs().size());
        assertEquals("正文一", doc.getParagraphs().get(0));
        assertEquals("A | B", doc.getParagraphs().get(1));
        assertEquals("", doc.getParagraphs().get(2));
        var images = doc.getImages().get(2);
        assertEquals(1, images.size());
        assertEquals(AiImageSourceEnum.EMBED, images.get(0).getSource());
        // POI 以包内 part 名（imageN.ext）回传嵌入图名称，非 addPicture 传入的原始文件名
        assertTrue(images.get(0).getName().endsWith(".png"));
        assertEquals("png", images.get(0).getExt());
        assertArrayEquals(PNG_BYTES, images.get(0).getData());
    }

    /**
     * pdf 有文本层：文本按行成为段落
     *
     * @throws IOException 生成或解析失败时抛出
     */
    @Test
    void pdfWithTextLayerExtractsParagraphs() throws IOException {
        var out = new ByteArrayOutputStream();
        try (var document = new PDDocument()) {
            var page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            try (var content = new PDPageContentStream(document, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                content.newLineAtOffset(50, 700);
                content.showText("Hello PDF Content");
                content.endText();
            }
            document.save(out);
        }
        var doc = AiDocParser.parse("pdf", out.toByteArray(), 10);
        assertTrue(doc.getParagraphs().stream().anyMatch(line -> line.contains("Hello PDF Content")));
    }

    /**
     * pdf 页面图片抽取：页内引用的大图转为内嵌PNG（有文本层时图随文本一起产出）
     *
     * @throws IOException 生成或解析失败时抛出
     */
    @Test
    void pdfPageImagesAreExtracted() throws IOException {
        var out = new ByteArrayOutputStream();
        try (var document = new PDDocument()) {
            var page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            var buffered = new BufferedImage(200, 200, BufferedImage.TYPE_INT_RGB);
            var graphics = buffered.createGraphics();
            graphics.setColor(Color.RED);
            graphics.fillRect(0, 0, 200, 200);
            graphics.dispose();
            try (var content = new PDPageContentStream(document, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                content.newLineAtOffset(50, 700);
                content.showText("Image Page");
                content.endText();
                content.drawImage(LosslessFactory.createFromImage(document, buffered), 50, 400, 200, 200);
            }
            document.save(out);
        }
        var doc = AiDocParser.parse("pdf", out.toByteArray(), 10);
        var images = doc.getImages().values().stream().flatMap(List::stream).toList();
        assertEquals(1, images.size());
        assertEquals(AiImageSourceEnum.EMBED, images.get(0).getSource());
        assertEquals("png", images.get(0).getExt());
    }

    /**
     * pdf 无文本层（扫描件）：抛参数异常提示不支持OCR
     *
     * @throws IOException 生成PDF失败时抛出
     */
    @Test
    void pdfWithoutTextLayerThrows() throws IOException {
        var out = new ByteArrayOutputStream();
        try (var document = new PDDocument()) {
            document.addPage(new PDPage(PDRectangle.A4));
            document.save(out);
        }
        assertThrows(ArgumentException.class, () -> AiDocParser.parse("pdf", out.toByteArray(), 10));
    }

    /**
     * 加密pdf：加载失败按IO异常抛出（编码流程据此转入失败态）
     *
     * @throws IOException 生成PDF失败时抛出
     */
    @Test
    void encryptedPdfFailsWithIOException() throws IOException {
        var out = new ByteArrayOutputStream();
        try (var document = new PDDocument()) {
            document.addPage(new PDPage(PDRectangle.A4));
            var policy = new StandardProtectionPolicy("owner", "user", new AccessPermission());
            policy.setEncryptionKeyLength(128);
            document.protect(policy);
            document.save(out);
        }
        assertThrows(IOException.class, () -> AiDocParser.parse("pdf", out.toByteArray(), 10));
    }

    /**
     * doc 旧版Word段落：段落逐条输出；首段尾随域指令（SEQ CHAPTER）被清理不进入知识文本
     *
     * @throws IOException 解析失败时抛出
     */
    @Test
    void docLegacyWordParagraphsAndFieldCleanup() throws IOException {
        var doc = AiDocParser.parse("doc", loadFixture("hwpf-sample.doc"), 10);
        assertEquals(24, doc.getParagraphs().size());
        assertEquals("My name is Ryan This is a test blahblahblayh This is another test", doc.getParagraphs().get(0));
        assertEquals("", doc.getParagraphs().get(1));
        assertEquals("This Test consists of several paragraphs and other things I am trying to get this to create several FKPs for testing purposes.", doc.getParagraphs().get(2));
    }

    /**
     * doc 旧版Word表格：单元格累积至行结束标记，整行以竖线拼接为段落
     *
     * @throws IOException 解析失败时抛出
     */
    @Test
    void docLegacyWordTableRows() throws IOException {
        var doc = AiDocParser.parse("doc", loadFixture("hwpf-table.doc"), 10);
        assertEquals(4, doc.getParagraphs().size());
        assertTrue(doc.getParagraphs().get(0).startsWith("This is a Word document that was created using Word 97"));
        assertEquals("Cell 1,1 | Cell 1,2 | Cell 1,3", doc.getParagraphs().get(1));
        assertEquals("Cell 2,1 | Cell 2,2 | Cell 2,3", doc.getParagraphs().get(2));
        assertEquals("This text is below the table.", doc.getParagraphs().get(3));
    }

    /**
     * xls 工作簿：工作表头段 + 行内单元格以竖线拼接
     *
     * @throws IOException 生成或解析失败时抛出
     */
    @Test
    void xlsWorkbookRows() throws IOException {
        var out = new ByteArrayOutputStream();
        try (var workbook = new HSSFWorkbook()) {
            var sheet = workbook.createSheet("Sheet1");
            var row = sheet.createRow(0);
            row.createCell(0).setCellValue("甲");
            row.createCell(1).setCellValue(1);
            workbook.write(out);
        }
        var doc = AiDocParser.parse("xls", out.toByteArray(), 10);
        assertEquals(2, doc.getParagraphs().size());
        assertEquals("【工作表】Sheet1", doc.getParagraphs().get(0));
        assertEquals("甲 | 1", doc.getParagraphs().get(1));
    }

    /**
     * xlsx 工作簿：工作表头段、公式求显示值、空单元格保留占位、全空工作表跳过
     *
     * @throws IOException 生成或解析失败时抛出
     */
    @Test
    void xlsxWorkbookSheetsRowsAndFormula() throws IOException {
        var out = new ByteArrayOutputStream();
        try (var workbook = new XSSFWorkbook()) {
            var sheet = workbook.createSheet("数据表");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("名称");
            header.createCell(1).setCellValue("数量");
            var row1 = sheet.createRow(1);
            row1.createCell(0).setCellValue("苹果");
            row1.createCell(1).setCellValue(3);
            var row2 = sheet.createRow(2);
            row2.createCell(0);
            row2.createCell(1).setCellFormula("B2*2");
            workbook.createSheet("空表");
            workbook.write(out);
        }
        var doc = AiDocParser.parse("xlsx", out.toByteArray(), 10);
        assertEquals(List.of("【工作表】数据表", "名称 | 数量", "苹果 | 3", " | 6"), doc.getParagraphs());
    }

    /**
     * ppt 演示文稿：文本框按行成段
     *
     * @throws IOException 生成或解析失败时抛出
     */
    @Test
    void pptSlideText() throws IOException {
        var out = new ByteArrayOutputStream();
        try (var slideShow = new HSLFSlideShow()) {
            var slide = slideShow.createSlide();
            var textBox = new HSLFTextBox();
            textBox.setText("幻灯片文本");
            textBox.setAnchor(new Rectangle(50, 50, 300, 100));
            slide.addShape(textBox);
            slideShow.write(out);
        }
        var doc = AiDocParser.parse("ppt", out.toByteArray(), 10);
        assertEquals(List.of("幻灯片文本"), doc.getParagraphs());
    }

    /**
     * pptx 演示文稿：文本框多段、表格行拼接、内嵌图片锚定当前页末段
     *
     * @throws IOException 生成或解析失败时抛出
     */
    @Test
    void pptxSlideTextTableAndImage() throws IOException {
        var out = new ByteArrayOutputStream();
        try (var slideShow = new XMLSlideShow()) {
            var slide = slideShow.createSlide();
            var textBox = slide.createTextBox();
            textBox.clearText();
            textBox.appendText("行一", false);
            textBox.appendText("行二", true);
            var table = slide.createTable(1, 2);
            table.getCell(0, 0).setText("甲");
            table.getCell(0, 1).setText("乙");
            var pictureData = slideShow.addPicture(PNG_BYTES, PictureData.PictureType.PNG);
            var picture = slide.createPicture(pictureData);
            picture.setAnchor(new Rectangle2D.Double(50, 50, 100, 100));
            slideShow.write(out);
        }
        var doc = AiDocParser.parse("pptx", out.toByteArray(), 10);
        assertEquals(List.of("行一", "行二", "甲 | 乙"), doc.getParagraphs());
        var images = doc.getImages().get(2);
        assertEquals(1, images.size());
        assertEquals(AiImageSourceEnum.EMBED, images.get(0).getSource());
        assertEquals("png", images.get(0).getExt());
        assertArrayEquals(PNG_BYTES, images.get(0).getData());
    }

    /**
     * Office五格式损坏字节：统一抛参数异常并提示文件损坏
     */
    @Test
    void officeFormatsRejectBrokenBytes() {
        for (var ext : List.of("doc", "xls", "xlsx", "ppt", "pptx")) {
            var exception = assertThrows(ArgumentException.class, () -> AiDocParser.parse(ext, new byte[]{0, 1, 2}, 10));
            assertTrue(exception.getMessage().contains("损坏"), "扩展名：" + ext);
        }
    }

    /**
     * 读取测试样例文件
     *
     * @param name 样例文件名（classpath 下 ai/ 目录）
     * @return 样例字节内容
     * @throws IOException 读取失败时抛出
     */
    private static byte[] loadFixture(String name) throws IOException {
        try (var in = AiDocParserTest.class.getResourceAsStream("/ai/" + name)) {
            assertNotNull(in, "测试样例缺失：" + name);
            return in.readAllBytes();
        }
    }
}

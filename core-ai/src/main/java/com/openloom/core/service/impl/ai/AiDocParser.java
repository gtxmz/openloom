package com.openloom.core.service.impl.ai;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.ai.AiImageSourceEnum;
import com.openloom.core.domain.ai.ParsedDoc;
import com.openloom.core.domain.ai.ParsedImage;
import lombok.extern.slf4j.XSlf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.EncryptedDocumentException;
import org.apache.poi.common.usermodel.PictureType;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.sl.usermodel.GroupShape;
import org.apache.poi.sl.usermodel.PictureData;
import org.apache.poi.sl.usermodel.PictureShape;
import org.apache.poi.sl.usermodel.Shape;
import org.apache.poi.sl.usermodel.SlideShowFactory;
import org.apache.poi.sl.usermodel.TableShape;
import org.apache.poi.sl.usermodel.TextShape;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 知识库文档解析工具
 * 支持 txt/md/html/docx/doc/xls/xlsx/ppt/pptx/pdf 十种格式，统一输出「段落序列 + 图片锚点」结构；图片锚点近似为所在段落末尾
 */
@XSlf4j
public class AiDocParser {
    /**
     * 支持解析的扩展名白名单（小写不含点）
     */
    public static final Set<String> SUPPORTED_EXTS = Set.of("txt", "md", "html", "docx", "doc", "xls", "xlsx", "ppt", "pptx", "pdf");
    /**
     * 单张图片的最大字节数（10MB，超过则跳过）
     */
    private static final int MAX_IMAGE_BYTES = 10 * 1024 * 1024;
    /**
     * PDF 页面装饰图过滤的最小宽高（像素）
     */
    private static final int MIN_IMAGE_SIZE = 100;
    /**
     * Markdown 图片语法
     */
    private static final Pattern MD_IMAGE_PATTERN = Pattern.compile("!\\[([^\\]]*)]\\(\\s*([^)\\s]+)");
    /**
     * HTML 段落候选块元素的标签选择器
     */
    private static final String HTML_BLOCK_SELECTOR = "p,h1,h2,h3,h4,h5,h6,li,td,th,pre,blockquote,figcaption,dd,dt";

    private AiDocParser() {
    }

    /**
     * 解析文档内容
     *
     * @param ext       扩展名（小写，不含点）
     * @param data      文档字节内容
     * @param maxImages 图片数量上限（超过的图片跳过）
     * @return 解析结果
     * @throws IOException 文档读取失败时抛出
     */
    public static ParsedDoc parse(String ext, byte[] data, int maxImages) throws IOException {
        var doc = new ParsedDoc();
        var sink = new ImageSink(maxImages);
        var extLower = StringUtils.isEmpty(ext) ? "" : ext.toLowerCase();
        switch (extLower) {
            case "txt" -> parseTxt(data, doc);
            case "md" -> parseMd(data, doc, sink);
            case "html" -> parseHtml(data, doc, sink);
            case "docx" -> parseDocx(data, doc, sink);
            case "pdf" -> parsePdf(data, doc, sink);
            case "doc", "xls", "xlsx", "ppt", "pptx" -> parseOffice(extLower, data, doc, sink);
            default -> throw new ArgumentException("不支持的文件类型[" + ext + "]");
        }
        return doc;
    }

    /**
     * 解析纯文本（按行作为段落）
     *
     * @param data 文档字节内容
     * @param doc  解析结果
     */
    private static void parseTxt(byte[] data, ParsedDoc doc) {
        for (var line : decodeText(data).split("\r\n|\r|\n", -1)) {
            doc.addParagraph(line.stripTrailing());
        }
    }

    /**
     * 解析Markdown（文本行 + 图片语法：外链记URL，data:base64解码存内容，相对路径跳过）
     *
     * @param data 文档字节内容
     * @param doc  解析结果
     * @param sink 图片接收器
     */
    private static void parseMd(byte[] data, ParsedDoc doc, ImageSink sink) {
        for (var line : decodeText(data).split("\r\n|\r|\n", -1)) {
            var matcher = MD_IMAGE_PATTERN.matcher(line);
            while (matcher.find()) {
                var name = matcher.group(1);
                var src = matcher.group(2);
                if (src.startsWith("<") && src.endsWith(">")) {
                    src = src.substring(1, src.length() - 1);
                }
                var image = loadImageSource(src, name, sink);
                if (image != null) {
                    doc.addImage(doc.getParagraphs().size(), image);
                }
            }
            doc.addParagraph(line.stripTrailing());
        }
    }

    /**
     * 解析HTML（jsoup取叶子块元素文本与img标签）
     *
     * @param data 文档字节内容
     * @param doc  解析结果
     * @param sink 图片接收器
     */
    private static void parseHtml(byte[] data, ParsedDoc doc, ImageSink sink) {
        var body = Jsoup.parse(decodeText(data)).body();
        //叶子块元素（后代中不含其他块元素），按文档顺序即段落顺序；jsoup的select包含元素自身，须排除自身命中
        var blocks = body.select(HTML_BLOCK_SELECTOR).stream()
                .filter(element -> element.select(HTML_BLOCK_SELECTOR).stream().noneMatch(inner -> inner != element))
                .toList();
        for (var block : blocks) {
            doc.addParagraph(block.text().stripTrailing());
        }
        var indexMap = new HashMap<Element, Integer>();
        for (var i = 0; i < blocks.size(); i++) {
            indexMap.put(blocks.get(i), i);
        }
        for (var img : body.select("img")) {
            var src = img.attr("src");
            if (StringUtils.isEmpty(src)) {
                //懒加载图片常见写法
                src = img.attr("data-src");
            }
            if (StringUtils.isEmpty(src)) {
                continue;
            }
            var image = loadImageSource(src, img.attr("alt"), sink);
            if (image != null) {
                var anchor = indexMap.get(img.closest(HTML_BLOCK_SELECTOR));
                doc.addImage(anchor == null ? doc.getParagraphs().size() - 1 : anchor, image);
            }
        }
    }

    /**
     * 解析Word文档（按body顺序遍历段落/表格，抽取段落内嵌图片）
     *
     * @param data 文档字节内容
     * @param doc  解析结果
     * @param sink 图片接收器
     * @throws IOException 文档读取失败时抛出
     */
    private static void parseDocx(byte[] data, ParsedDoc doc, ImageSink sink) throws IOException {
        try (var document = new XWPFDocument(new ByteArrayInputStream(data))) {
            for (IBodyElement element : document.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    doc.addParagraph(paragraph.getText().stripTrailing());
                    for (var run : paragraph.getRuns()) {
                        for (var picture : run.getEmbeddedPictures()) {
                            var pictureData = picture.getPictureData();
                            var type = pictureData.getPictureTypeEnum();
                            //跳过emf/wmf等矢量图
                            if (type == PictureType.EMF || type == PictureType.WMF) {
                                continue;
                            }
                            var bytes = pictureData.getData();
                            if (!sink.accept(bytes.length)) {
                                continue;
                            }
                            var image = new ParsedImage();
                            image.setSource(AiImageSourceEnum.EMBED);
                            image.setData(bytes);
                            image.setExt(pictureExt(pictureData.getFileName(), type));
                            image.setName(StringUtils.isEmpty(pictureData.getFileName()) ? "图片." + image.getExt() : pictureData.getFileName());
                            doc.addImage(doc.getParagraphs().size() - 1, image);
                        }
                    }
                } else if (element instanceof XWPFTable table) {
                    //表格按行拼接为段落，单元格以竖线分隔
                    for (var row : table.getRows()) {
                        var text = StringUtils.join(" | ", row.getTableCells().stream().map(cell -> cell.getText().strip()).toList());
                        doc.addParagraph(text);
                    }
                }
            }
        }
    }

    /**
     * 解析Office文档（doc/xls/xlsx/ppt/pptx）
     * 加密与损坏文档的异常在此收口为中文提示，避免英文异常信息直接作为编码失败原因
     *
     * @param ext  扩展名（小写不含点，取值doc/xls/xlsx/ppt/pptx）
     * @param data 文档字节内容
     * @param doc  解析结果
     * @param sink 图片接收器
     */
    private static void parseOffice(String ext, byte[] data, ParsedDoc doc, ImageSink sink) {
        try {
            switch (ext) {
                case "doc" -> parseDoc(data, doc);
                case "xls", "xlsx" -> parseWorkbook(data, doc);
                case "ppt", "pptx" -> parseSlides(data, doc, sink);
                default -> throw new ArgumentException("不支持的文件类型[" + ext + "]");
            }
        } catch (EncryptedDocumentException e) {
            log.warn("加密文档解析失败，扩展名：{}", ext, e);
            throw new ArgumentException("暂不支持加密文档[" + ext + "]，请先取消密码保护后重新上传");
        } catch (ArgumentException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Office文档解析失败，扩展名：{}", ext, e);
            throw new ArgumentException("文档解析失败：文件可能已损坏或格式不受支持，建议另存为docx/xlsx/pptx后重新上传");
        }
    }

    /**
     * 解析旧版Word文档（按段落遍历，表格行以竖线拼接为段落；不抽取内嵌图片）
     *
     * @param data 文档字节内容
     * @param doc  解析结果
     * @throws IOException 文档读取失败时抛出
     */
    private static void parseDoc(byte[] data, ParsedDoc doc) throws IOException {
        try (var document = new HWPFDocument(new ByteArrayInputStream(data))) {
            var range = document.getRange();
            var rowCells = new ArrayList<String>();
            for (var i = 0; i < range.numParagraphs(); i++) {
                var paragraph = range.getParagraph(i);
                var text = cleanDocText(paragraph.text());
                if (!paragraph.isInTable()) {
                    doc.addParagraph(text);
                    continue;
                }
                if (StringUtils.isNotEmpty(text)) {
                    rowCells.add(text);
                }
                //行结束标记段落收行，空行不输出
                if (paragraph.isTableRowEnd() && !rowCells.isEmpty()) {
                    doc.addParagraph(String.join(" | ", rowCells));
                    rowCells.clear();
                }
            }
        }
    }

    /**
     * 清理旧版Word段落文本（去除回车与单元格标记等控制字符，软换行转空格，剔除域指令残留）
     *
     * @param text 段落原始文本
     * @return 清理后的文本
     */
    private static String cleanDocText(String text) {
        if (text == null) {
            return "";
        }
        var sb = new StringBuilder(text.length());
        //\u0013域开始（指令）、\u0015域分隔（结果开始）、\u0014域结束，指令部分不参与知识文本
        var inFieldInstruction = false;
        for (var i = 0; i < text.length(); i++) {
            var c = text.charAt(i);
            if (c == '\u0013') {
                inFieldInstruction = true;
            } else if (c == '\u0015') {
                inFieldInstruction = false;
            } else if (c == '\u0014' || c == '\r' || c == '\u0007' || c == '\u0001') {
                //控制字符丢弃
            } else if (c == '\u000b') {
                sb.append(' ');
            } else if (!inFieldInstruction) {
                sb.append(c);
            }
        }
        return sb.toString().strip();
    }

    /**
     * 解析Excel工作簿（逐工作表按行拼接为段落，空工作表不输出表头；不抽取图片）
     *
     * @param data 文档字节内容
     * @param doc  解析结果
     * @throws IOException 文档读取失败时抛出
     */
    private static void parseWorkbook(byte[] data, ParsedDoc doc) throws IOException {
        try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(data))) {
            var formatter = new DataFormatter();
            var evaluator = workbook.getCreationHelper().createFormulaEvaluator();
            for (var sheetIndex = 0; sheetIndex < workbook.getNumberOfSheets(); sheetIndex++) {
                var sheet = workbook.getSheetAt(sheetIndex);
                var rows = new ArrayList<String>();
                for (var row : sheet) {
                    var cells = new ArrayList<String>();
                    for (var cell : row) {
                        cells.add(formatCellValue(formatter, evaluator, cell));
                    }
                    //去掉行尾空单元格
                    while (!cells.isEmpty() && cells.getLast().isEmpty()) {
                        cells.removeLast();
                    }
                    if (!cells.isEmpty()) {
                        rows.add(String.join(" | ", cells));
                    }
                }
                if (!rows.isEmpty()) {
                    doc.addParagraph("【工作表】" + sheet.getSheetName());
                    rows.forEach(doc::addParagraph);
                }
            }
        }
    }

    /**
     * 取单元格显示文本（公式单元格求值失败时回退缓存值）
     *
     * @param formatter 显示格式器
     * @param evaluator 公式求值器
     * @param cell      单元格
     * @return 单元格显示文本
     */
    private static String formatCellValue(DataFormatter formatter, FormulaEvaluator evaluator, Cell cell) {
        try {
            return formatter.formatCellValue(cell, evaluator).strip();
        } catch (Exception e) {
            log.warn("单元格显示值计算失败回退缓存值，行：{}，列：{}", cell.getRowIndex(), cell.getColumnIndex(), e);
            return formatter.formatCellValue(cell).strip();
        }
    }

    /**
     * 解析演示文稿（ppt/pptx统一按页遍历形状：文本框按行成段、表格按行拼接、内嵌图片锚定页末段）
     *
     * @param data 文档字节内容
     * @param doc  解析结果
     * @param sink 图片接收器
     * @throws IOException 文档读取失败时抛出
     */
    private static void parseSlides(byte[] data, ParsedDoc doc, ImageSink sink) throws IOException {
        try (var slideShow = SlideShowFactory.create(new ByteArrayInputStream(data))) {
            for (var slide : slideShow.getSlides()) {
                parseSlideShapes(slide.getShapes(), doc, sink);
            }
        }
    }

    /**
     * 遍历单页形状（组合形状递归展开，表格/文本/图片分别处理）
     *
     * @param shapes 形状列表
     * @param doc    解析结果
     * @param sink   图片接收器
     */
    private static void parseSlideShapes(List<? extends Shape<?, ?>> shapes, ParsedDoc doc, ImageSink sink) {
        for (var shape : shapes) {
            //表格形状在POI中继承自组合形状（XSLFTable/HSLFTable），须先于组合形状判定
            if (shape instanceof TableShape<?, ?> table) {
                for (var rowIndex = 0; rowIndex < table.getNumberOfRows(); rowIndex++) {
                    var cells = new ArrayList<String>();
                    for (var colIndex = 0; colIndex < table.getNumberOfColumns(); colIndex++) {
                        var cell = table.getCell(rowIndex, colIndex);
                        cells.add(cell == null ? "" : cell.getText().replace("\r\n", " ").replace("\r", " ").replace("\n", " ").strip());
                    }
                    doc.addParagraph(String.join(" | ", cells));
                }
            } else if (shape instanceof GroupShape<?, ?> group) {
                parseSlideShapes(group.getShapes(), doc, sink);
            } else if (shape instanceof TextShape<?, ?> textShape) {
                var text = textShape.getText();
                if (StringUtils.isNotEmpty(text)) {
                    for (var line : text.split("\r\n|\r|\n", -1)) {
                        doc.addParagraph(line.stripTrailing());
                    }
                }
            } else if (shape instanceof PictureShape<?, ?> picture) {
                extractSlideImage(picture, doc, sink);
            }
        }
    }

    /**
     * 抽取演示文稿内嵌图片（跳过矢量图与超限图片，锚定到当前页末尾段落）
     *
     * @param picture 图片形状
     * @param doc     解析结果
     * @param sink    图片接收器
     */
    private static void extractSlideImage(PictureShape<?, ?> picture, ParsedDoc doc, ImageSink sink) {
        var pictureData = picture.getPictureData();
        if (pictureData == null) {
            return;
        }
        var ext = pictureExt(pictureData.getType());
        //emf/wmf/svg等矢量图跳过
        if (StringUtils.isEmpty(ext)) {
            return;
        }
        var bytes = pictureData.getData();
        if (!sink.accept(bytes.length)) {
            return;
        }
        var image = new ParsedImage();
        image.setSource(AiImageSourceEnum.EMBED);
        image.setData(bytes);
        image.setExt(ext);
        image.setName("图片." + ext);
        doc.addImage(doc.getParagraphs().size() - 1, image);
    }

    /**
     * 根据演示文稿图片类型取扩展名
     *
     * @param type POI图片类型
     * @return 扩展名（小写不含点），矢量图等不支持的类型返回空字符串
     */
    private static String pictureExt(PictureData.PictureType type) {
        return switch (type) {
            case PNG -> "png";
            case JPEG -> "jpg";
            case GIF -> "gif";
            case BMP -> "bmp";
            case TIFF -> "tiff";
            default -> "";
        };
    }

    /**
     * 解析PDF（按页取文本与图片；无文本层时抛异常提示不支持OCR）
     *
     * @param data 文档字节内容
     * @param doc  解析结果
     * @param sink 图片接收器
     * @throws IOException 文档读取失败时抛出
     */
    private static void parsePdf(byte[] data, ParsedDoc doc, ImageSink sink) throws IOException {
        try (var document = Loader.loadPDF(data)) {
            var stripper = new PDFTextStripper();
            var hasText = false;
            for (var pageNo = 1; pageNo <= document.getNumberOfPages(); pageNo++) {
                stripper.setStartPage(pageNo);
                stripper.setEndPage(pageNo);
                var pageText = stripper.getText(document);
                if (StringUtils.isNotEmpty(pageText) && !pageText.isBlank()) {
                    hasText = true;
                }
                for (var line : pageText.split("\r\n|\r|\n", -1)) {
                    doc.addParagraph(line.stripTrailing());
                }
                extractPdfPageImages(document.getPage(pageNo - 1), doc, sink);
            }
            if (!hasText) {
                throw new ArgumentException("未能从PDF中提取到文本内容（可能是扫描件，暂不支持OCR识别）");
            }
        }
    }

    /**
     * 抽取PDF单页引用的图片（过滤过小的装饰图，统一转为PNG）
     *
     * @param page PDF页
     * @param doc  解析结果
     * @param sink 图片接收器
     */
    private static void extractPdfPageImages(PDPage page, ParsedDoc doc, ImageSink sink) {
        var resources = page.getResources();
        if (resources == null) {
            return;
        }
        //图片锚定到当前页末尾
        var anchor = doc.getParagraphs().size() - 1;
        for (var name : new LinkedHashSet<>(toList(resources.getXObjectNames()))) {
            try {
                PDXObject xObject = resources.getXObject(name);
                if (!(xObject instanceof PDImageXObject image)) {
                    continue;
                }
                var bufferedImage = image.getImage();
                if (bufferedImage == null || bufferedImage.getWidth() < MIN_IMAGE_SIZE || bufferedImage.getHeight() < MIN_IMAGE_SIZE) {
                    continue;
                }
                var output = new ByteArrayOutputStream();
                ImageIO.write(bufferedImage, "png", output);
                var bytes = output.toByteArray();
                if (!sink.accept(bytes.length)) {
                    continue;
                }
                var parsedImage = new ParsedImage();
                parsedImage.setSource(AiImageSourceEnum.EMBED);
                parsedImage.setData(bytes);
                parsedImage.setExt("png");
                parsedImage.setName("图片.png");
                doc.addImage(anchor, parsedImage);
            } catch (IOException e) {
                log.warn("PDF图片抽取失败，页：{}，资源：{}", page, name, e);
            }
        }
    }

    /**
     * 根据图片地址加载图片（外链记URL，data:base64解码存内容，其他跳过）
     *
     * @param src  图片地址
     * @param name 图片名称
     * @param sink 图片接收器
     * @return 图片，不支持或超限时返回null
     */
    private static ParsedImage loadImageSource(String src, String name, ImageSink sink) {
        if (src.startsWith("http://") || src.startsWith("https://")) {
            if (!sink.accept(0)) {
                return null;
            }
            var image = new ParsedImage();
            image.setSource(AiImageSourceEnum.URL);
            image.setUrl(src);
            image.setName(StringUtils.isEmpty(name) ? urlFileName(src) : name);
            image.setExt(extOf(image.getName()));
            return image;
        }
        if (src.startsWith("data:image/")) {
            var base64Index = src.indexOf(";base64,");
            if (base64Index < 0) {
                return null;
            }
            var mime = src.substring("data:image/".length(), base64Index).toLowerCase();
            var ext = switch (mime) {
                case "jpeg", "jpg" -> "jpg";
                case "png", "gif", "webp", "bmp" -> mime;
                default -> null;
            };
            if (ext == null) {
                //svg等矢量图跳过
                return null;
            }
            byte[] bytes;
            try {
                bytes = Base64.getDecoder().decode(src.substring(base64Index + ";base64,".length()).strip());
            } catch (IllegalArgumentException e) {
                log.warn("Markdown/HTML内嵌图片base64解码失败");
                return null;
            }
            if (!sink.accept(bytes.length)) {
                return null;
            }
            var image = new ParsedImage();
            image.setSource(AiImageSourceEnum.EMBED);
            image.setData(bytes);
            image.setExt(ext);
            image.setName(StringUtils.isEmpty(name) ? "图片." + ext : name);
            return image;
        }
        //相对路径等无法获取的地址跳过
        return null;
    }

    /**
     * 解码文本内容（UTF-8严格解码失败时按GBK兜底）
     *
     * @param data 文档字节内容
     * @return 文本内容
     */
    private static String decodeText(byte[] data) {
        String text;
        try {
            var decoder = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            text = decoder.decode(ByteBuffer.wrap(data)).toString();
        } catch (Exception e) {
            text = new String(data, Charset.forName("GBK"));
        }
        //去除UTF-8 BOM
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        return text;
    }

    /**
     * 从文件名取扩展名（小写不含点）
     *
     * @param fileName 文件名
     * @return 扩展名，无扩展名时返回空字符串
     */
    private static String extOf(String fileName) {
        if (StringUtils.isEmpty(fileName)) {
            return "";
        }
        var dot = fileName.lastIndexOf('.');
        return dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase();
    }

    /**
     * 从链接地址取文件名
     *
     * @param url 链接地址
     * @return 文件名
     */
    private static String urlFileName(String url) {
        var path = url;
        var queryIndex = path.indexOf('?');
        if (queryIndex >= 0) {
            path = path.substring(0, queryIndex);
        }
        var slashIndex = path.lastIndexOf('/');
        var fileName = slashIndex < 0 ? path : path.substring(slashIndex + 1);
        return StringUtils.isEmpty(fileName) ? "图片" : fileName;
    }

    /**
     * 根据文件名与POI图片类型取图片扩展名
     *
     * @param fileName 文件名
     * @param type     POI图片类型（未知类型为 null）
     * @return 扩展名（小写不含点）
     */
    private static String pictureExt(String fileName, PictureType type) {
        var ext = extOf(fileName);
        if (StringUtils.isNotEmpty(ext)) {
            return ext;
        }
        if (type == PictureType.JPEG) {
            return "jpg";
        }
        if (type == PictureType.GIF) {
            return "gif";
        }
        if (type == PictureType.BMP) {
            return "bmp";
        }
        if (type == PictureType.TIFF) {
            return "tiff";
        }
        return "png";
    }

    /**
     * 将可迭代对象转为列表
     *
     * @param iterable 可迭代对象
     * @return 列表
     */
    private static java.util.List<org.apache.pdfbox.cos.COSName> toList(Iterable<org.apache.pdfbox.cos.COSName> iterable) {
        var list = new java.util.ArrayList<org.apache.pdfbox.cos.COSName>();
        iterable.forEach(list::add);
        return list;
    }

    /**
     * 图片接收器（控制单文档图片数量与单图大小上限）
     */
    private static class ImageSink {
        private final int maxImages;
        private int count = 0;

        private ImageSink(int maxImages) {
            this.maxImages = Math.max(maxImages, 0);
        }

        /**
         * 判断图片是否可以接收（数量未超限且大小未超限）
         *
         * @param sizeBytes 图片字节大小（外链图片传0）
         * @return 是否接收
         */
        private boolean accept(int sizeBytes) {
            if (count >= maxImages) {
                if (count == maxImages) {
                    log.warn("文档图片数量已达上限[{}]，超出的图片将被跳过", maxImages);
                    count++;
                }
                return false;
            }
            if (sizeBytes > MAX_IMAGE_BYTES) {
                log.warn("图片大小[{}]字节超过上限[{}]字节，跳过", sizeBytes, MAX_IMAGE_BYTES);
                return false;
            }
            count++;
            return true;
        }
    }
}

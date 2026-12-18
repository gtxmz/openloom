package com.openloom.core.excel.read;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.exception.ArgumentException;
import com.openloom.core.excel.ExcelColumns;
import com.openloom.core.excel.converter.ExcelConverter;
import com.openloom.core.excel.model.ExcelCell;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.exceptions.OpenXML4JException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.poifs.filesystem.FileMagic;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.FormulaError;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.model.SharedStrings;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.xmlbeans.XmlException;
import org.noear.solon.Solon;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.WorkbookDocument;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.parsers.SAXParserFactory;
import java.io.BufferedInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Constructor;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.zip.ZipFile;

/**
 * Excel 读取器：xlsx 走事件模型逐行解析（不整体载入），xls 走 HSSF 全量读取（受 65536 行上限约束）。
 * <p>读取第一个工作表，第 0 行视为表头；整行空白的行跳过。行映射严格按 {@code @ExcelColumn.index}，
 * 空单元格不覆盖字段默认值，与替换前的导入口径一致。</p>
 */
public final class ExcelReader {
    /**
     * 日期时间展示格式（与既有导出/读取口径一致）
     */
    private static final DateTimeFormatter DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    /**
     * 日期展示格式
     */
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    /**
     * 构造器缓存（避免逐行反射查找）
     */
    private static final Map<Class<?>, Constructor<?>> CONSTRUCTORS = new ConcurrentHashMap<>();

    /**
     * 工具类禁止实例化
     */
    private ExcelReader() {
    }

    /**
     * xls 单文件大小上限：OLE2 格式需整本载入内存，超过该阈值的导入应转存为 xlsx（事件模型流式读取）
     */
    private static final long MAX_XLS_BYTES = 32L * 1024 * 1024;
    /**
     * xlsx 导入字节数上限默认值（20MB）：按实际读取字节计数，与 xls 同口径
     */
    private static final long DEFAULT_MAX_BYTES = 20L * 1024 * 1024;
    /**
     * 压缩包条目数上限默认值
     */
    private static final int DEFAULT_MAX_ZIP_ENTRIES = 10_000;
    /**
     * 单条目解压后大小上限默认值（256MB）
     */
    private static final long DEFAULT_MAX_ENTRY_BYTES = 256L * 1024 * 1024;
    /**
     * 压缩包总解压大小上限默认值（512MB）
     */
    private static final long DEFAULT_MAX_UNCOMPRESSED_BYTES = 512L * 1024 * 1024;
    /**
     * 压缩比（解压后/压缩后）上限默认值：超过视为疑似压缩炸弹
     */
    private static final double DEFAULT_MAX_EXPAND_RATIO = 100d;
    /**
     * 共享字符串表条目数上限默认值
     */
    private static final int DEFAULT_MAX_SHARED_STRINGS = 1_000_000;
    /**
     * 导入行数上限默认值（100 万行）
     */
    private static final int DEFAULT_MAX_ROWS = 1_000_000;
    /**
     * POI 的最小压缩比（压缩后/解压后）：低于该值的条目在解压时直接失败，防 zip bomb
     */
    private static final double MIN_INFLATE_RATIO = 0.001d;
    /**
     * POI 的 zip 护栏是否已初始化（进程内只设置一次）
     */
    private static final AtomicBoolean ZIP_GUARD_READY = new AtomicBoolean(false);

    /**
     * 行回调：一行内非空单元格（列号 -> 单元格）
     */
    @FunctionalInterface
    public interface RowConsumer {
        /**
         * 处理一行。
         *
         * @param cells 该行的非空单元格
         */
        void accept(Map<Integer, ExcelCell> cells);
    }

    /**
     * 读取为对象列表（适合数据量不大的场景）。
     *
     * @param input 输入流
     * @param clazz 目标类型
     * @param <T>   目标类型
     * @return 对象列表
     */
    public static <T> List<T> read(InputStream input, Class<T> clazz) {
        var columns = ExcelColumns.of(clazz);
        var result = new ArrayList<T>();
        readRows(input, false, cells -> result.add(mapRow(clazz, columns, cells)));
        return result;
    }

    /**
     * 分批读取（适合大数据量导入）。
     *
     * @param input     输入流
     * @param clazz     目标类型
     * @param batchSize 每批条数
     * @param consumer  批次回调
     * @param <T>       目标类型
     */
    public static <T> void read(InputStream input, Class<T> clazz, int batchSize, Consumer<List<T>> consumer) {
        var columns = ExcelColumns.of(clazz);
        var batch = new ArrayList<T>(Math.max(1, batchSize));
        readRows(input, false, cells -> {
            batch.add(mapRow(clazz, columns, cells));
            if (batch.size() >= batchSize) {
                consumer.accept(new ArrayList<>(batch));
                batch.clear();
            }
        });
        if (!batch.isEmpty()) {
            consumer.accept(batch);
        }
    }

    /**
     * 读取为字符串二维表（含表头行，空单元格为 null，整行空白跳过）。
     * <p>用于无对象映射的通用预览/转存场景。</p>
     *
     * @param input 输入流
     * @return 行集合
     */
    public static List<List<String>> readRawRows(InputStream input) {
        var result = new ArrayList<List<String>>();
        readRows(input, true, cells -> result.add(toRow(cells)));
        return result;
    }

    /**
     * 流式读取为字符串行（含表头行，空单元格为 null，整行空白跳过）：逐行回调，不整体载入内存。
     * <p>用于大文件导入：是否跳过首行表头由调用方决定。</p>
     *
     * @param input    输入流（由调用方关闭）
     * @param consumer 行回调
     */
    public static void readRawRows(InputStream input, Consumer<List<String>> consumer) {
        readRows(input, true, cells -> consumer.accept(toRow(cells)));
    }

    /**
     * 单元格映射转按列顺序的字符串行。
     *
     * @param cells 该行的非空单元格
     * @return 字符串行
     */
    private static List<String> toRow(Map<Integer, ExcelCell> cells) {
        int width = 0;
        for (var column : cells.keySet()) {
            width = Math.max(width, column + 1);
        }
        var row = new ArrayList<String>(width);
        for (int i = 0; i < width; i++) {
            var cell = cells.get(i);
            row.add(cell == null || cell.isEmpty() ? null : cell.getStringValue());
        }
        return row;
    }

    /**
     * 按文件魔数分派读取，逐行回调。
     *
     * @param input         输入流
     * @param includeHeadRow 是否把表头行也回调
     * @param consumer      行回调
     */
    private static void readRows(InputStream input, boolean includeHeadRow, RowConsumer consumer) {
        try {
            var buffered = input instanceof BufferedInputStream stream ? stream : new BufferedInputStream(input);
            buffered.mark(8);
            var magic = FileMagic.valueOf(buffered);
            buffered.reset();
            if (magic == FileMagic.OOXML) {
                readXlsx(buffered, includeHeadRow, consumer);
            } else if (magic == FileMagic.OLE2) {
                readXls(limitXlsSize(buffered), includeHeadRow, consumer);
            } else {
                throw new IllegalArgumentException("不是有效的Excel文件");
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * 读取 xlsx：先按实际字节落地并校验压缩包（条目数/解压大小/压缩比/共享字符串），再 OPCPackage + XSSFReader + 自写 SAX。
     *
     * @param input          输入流
     * @param includeHeadRow 是否包含表头行
     * @param consumer       行回调
     */
    private static void readXlsx(InputStream input, boolean includeHeadRow, RowConsumer consumer) {
        var maxBytes = configLong(ConfigKey.EXCEL_MAX_BYTES, DEFAULT_MAX_BYTES);
        ensureZipGuard();
        Path tempFile = null;
        try {
            tempFile = copyToTemp(input, maxBytes);
            validateXlsxPackage(tempFile);
            try (var source = new BufferedInputStream(Files.newInputStream(tempFile));
                 var pkg = OPCPackage.open(source)) {
                var reader = new XSSFReader(pkg);
                var sharedStrings = reader.getSharedStringsTable();
                var styles = reader.getStylesTable();
                boolean date1904 = readDate1904(reader);
                var sheets = reader.getSheetsData();
                if (!sheets.hasNext()) {
                    return;
                }
                try (var sheetStream = sheets.next()) {
                    var xmlReader = newXmlReader();
                    xmlReader.setContentHandler(new XlsxSheetHandler(sharedStrings, styles, date1904, includeHeadRow,
                            configInt(ConfigKey.EXCEL_MAX_ROWS, DEFAULT_MAX_ROWS), consumer));
                    xmlReader.parse(new InputSource(sheetStream));
                }
            }
        } catch (InvalidFormatException e) {
            throw new IllegalArgumentException("Excel文件格式非法：" + e.getMessage(), e);
        } catch (OpenXML4JException e) {
            throw new IllegalArgumentException("Excel文件格式非法：" + e.getMessage(), e);
        } catch (SAXException e) {
            if (e.getException() instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new IllegalArgumentException("Excel解析失败：" + e.getMessage(), e);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            deleteQuietly(tempFile);
        }
    }

    /**
     * 把输入流按实际读取字节落地为临时文件（超过上限立即拒绝，不依赖 Content-Length）。
     *
     * @param input    输入流
     * @param maxBytes 字节上限
     * @return 临时文件路径
     * @throws IOException 写入失败
     */
    private static Path copyToTemp(InputStream input, long maxBytes) throws IOException {
        var tempFile = Files.createTempFile("openloom-excel-import-", ".xlsx");
        try (var out = Files.newOutputStream(tempFile)) {
            var buffer = new byte[8192];
            long total = 0;
            int read;
            while ((read = input.read(buffer)) > 0) {
                total += read;
                if (total > maxBytes) {
                    throw new ArgumentException("Excel文件超过 " + (maxBytes / 1024 / 1024) + "MB 上限，已拒绝导入");
                }
                out.write(buffer, 0, read);
            }
            return tempFile;
        } catch (IOException | RuntimeException e) {
            deleteQuietly(tempFile);
            throw e;
        }
    }

    /**
     * 解析前校验 xlsx 压缩包：条目数、单条目解压大小、总解压大小、压缩比与共享字符串数量。
     *
     * @param tempFile 落地后的 xlsx 文件
     * @throws IOException 压缩包读取失败
     */
    private static void validateXlsxPackage(Path tempFile) throws IOException {
        var maxEntries = configInt(ConfigKey.EXCEL_MAX_ZIP_ENTRIES, DEFAULT_MAX_ZIP_ENTRIES);
        var maxEntryBytes = configLong(ConfigKey.EXCEL_MAX_ENTRY_BYTES, DEFAULT_MAX_ENTRY_BYTES);
        var maxUncompressed = configLong(ConfigKey.EXCEL_MAX_UNCOMPRESSED_BYTES, DEFAULT_MAX_UNCOMPRESSED_BYTES);
        var maxRatio = configDouble(ConfigKey.EXCEL_MAX_EXPAND_RATIO, DEFAULT_MAX_EXPAND_RATIO);
        try (var zip = new ZipFile(tempFile.toFile())) {
            var entries = zip.entries();
            int count = 0;
            long totalUncompressed = 0;
            long totalCompressed = 0;
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                if (++count > maxEntries) {
                    throw new ArgumentException("Excel文件压缩包条目数超过上限[" + maxEntries + "]，已拒绝导入");
                }
                if (entry.isDirectory()) {
                    continue;
                }
                long size = entry.getSize();
                long compressed = entry.getCompressedSize();
                if (size > maxEntryBytes) {
                    throw new ArgumentException("Excel文件条目[" + entry.getName() + "]解压后超过上限["
                            + (maxEntryBytes / 1024 / 1024) + "MB]，已拒绝导入");
                }
                if (size > 0 && compressed > 0 && size / (double) compressed > maxRatio) {
                    throw new ArgumentException("Excel文件条目[" + entry.getName() + "]压缩比异常，疑似恶意文件，已拒绝导入");
                }
                if (size > 0) {
                    totalUncompressed += size;
                    if (totalUncompressed > maxUncompressed) {
                        throw new ArgumentException("Excel文件解压后总大小超过上限["
                                + (maxUncompressed / 1024 / 1024) + "MB]，已拒绝导入");
                    }
                }
                if (compressed > 0) {
                    totalCompressed += compressed;
                }
            }
            if (totalCompressed > 0 && totalUncompressed / (double) totalCompressed > maxRatio) {
                throw new ArgumentException("Excel文件整体压缩比异常，疑似恶意文件，已拒绝导入");
            }
            checkSharedStringsCount(zip);
        }
    }

    /**
     * 共享字符串数量校验：流式扫描 sharedStrings.xml 统计 &lt;si 节点数，超限即拒绝（不整表驻留）。
     *
     * @param zip 已打开的压缩包
     * @throws IOException 条目读取失败
     */
    private static void checkSharedStringsCount(ZipFile zip) throws IOException {
        var entry = zip.getEntry("xl/sharedStrings.xml");
        if (entry == null) {
            return;
        }
        int max = configInt(ConfigKey.EXCEL_MAX_SHARED_STRINGS, DEFAULT_MAX_SHARED_STRINGS);
        int count = 0;
        byte previous = 0;
        byte beforePrevious = 0;
        try (var in = zip.getInputStream(entry)) {
            var buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) {
                for (int i = 0; i < read; i++) {
                    byte current = buffer[i];
                    //统计 "<si" 出现次数（<si> 与 <si/> 均计入），跨缓冲区用前两字节衔接
                    if (current == 'i' && previous == 's' && beforePrevious == '<' && ++count > max) {
                        throw new ArgumentException("Excel共享字符串数量超过上限[" + max + "]，已拒绝导入");
                    }
                    beforePrevious = previous;
                    previous = current;
                }
            }
        }
    }

    /**
     * 统一设置 POI 的 zip 解压护栏（进程内仅一次）：压缩比与条目大小超限的条目在解压时直接失败。
     */
    private static void ensureZipGuard() {
        if (!ZIP_GUARD_READY.compareAndSet(false, true)) {
            return;
        }
        try {
            ZipSecureFile.setMinInflateRatio(MIN_INFLATE_RATIO);
            var maxEntryBytes = configLong(ConfigKey.EXCEL_MAX_ENTRY_BYTES, DEFAULT_MAX_ENTRY_BYTES);
            ZipSecureFile.setMaxEntrySize(maxEntryBytes);
            ZipSecureFile.setMaxTextSize(maxEntryBytes);
            ZipSecureFile.setMaxFileCount(configLong(ConfigKey.EXCEL_MAX_ZIP_ENTRIES, DEFAULT_MAX_ZIP_ENTRIES));
        } catch (Throwable e) {
            //护栏设置失败不阻断读取（读取入口仍有字节数、条目数与压缩比校验）
        }
    }

    /**
     * 删除临时文件（失败仅忽略）。
     *
     * @param path 临时文件路径，可为 null
     */
    private static void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (Throwable ignore) {
            //临时文件交由系统临时目录清理
        }
    }

    /**
     * 读取正整数配置（缺失、非法或非正数时取默认值）。
     *
     * @param key          配置键
     * @param defaultValue 默认值
     * @return 生效值
     */
    private static long configLong(String key, long defaultValue) {
        var text = configText(key);
        if (text == null) {
            return defaultValue;
        }
        try {
            var value = Long.parseLong(text);
            return value > 0 ? value : defaultValue;
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /**
     * 读取正整数配置（缺失、非法或非正数时取默认值）。
     *
     * @param key          配置键
     * @param defaultValue 默认值
     * @return 生效值
     */
    private static int configInt(String key, int defaultValue) {
        var value = configLong(key, defaultValue);
        return value > Integer.MAX_VALUE ? defaultValue : (int) value;
    }

    /**
     * 读取正小数配置（缺失、非法或非正数时取默认值）。
     *
     * @param key          配置键
     * @param defaultValue 默认值
     * @return 生效值
     */
    private static double configDouble(String key, double defaultValue) {
        var text = configText(key);
        if (text == null) {
            return defaultValue;
        }
        try {
            var value = Double.parseDouble(text);
            return value > 0 ? value : defaultValue;
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /**
     * 读取配置文本（读取失败返回 null）。
     *
     * @param key 配置键
     * @return 配置文本
     */
    private static String configText(String key) {
        try {
            var text = Solon.cfg().get(key);
            return text == null || text.isBlank() ? null : text.trim();
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * 读取工作簿是否使用 1904 日期系统。
     *
     * @param reader xlsx 读取器
     * @return true 表示 1904 日期系统
     */
    private static boolean readDate1904(XSSFReader reader) {
        try (var input = reader.getWorkbookData()) {
            if (input == null) {
                return false;
            }
            var document = WorkbookDocument.Factory.parse(input);
            var workbook = document.getWorkbook();
            return workbook != null && workbook.isSetWorkbookPr() && workbook.getWorkbookPr().getDate1904();
        } catch (IOException | InvalidFormatException | XmlException | RuntimeException e) {
            return false;
        }
    }

    /**
     * xls 读取流大小护栏：整本载入前先卡住字节数，超限立即报错提示转存 xlsx。
     *
     * @param input 原始输入流
     * @return 计数限流输入流
     */
    private static InputStream limitXlsSize(InputStream input) {
        return new FilterInputStream(input) {
            private long readBytes;

            private void count(long n) {
                readBytes += n;
                if (readBytes > MAX_XLS_BYTES) {
                    throw new IllegalArgumentException("xls 文件超过 " + (MAX_XLS_BYTES / 1024 / 1024)
                            + "MB 上限，请转存为 xlsx 后导入");
                }
            }

            @Override
            public int read() throws IOException {
                int b = super.read();
                if (b >= 0) {
                    count(1);
                }
                return b;
            }

            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException {
                int n = super.read(buffer, offset, length);
                if (n > 0) {
                    count(n);
                }
                return n;
            }

            @Override
            public long skip(long n) throws IOException {
                long skipped = super.skip(n);
                if (skipped > 0) {
                    count(skipped);
                }
                return skipped;
            }
        };
    }

    /**
     * 读取 xls：HSSF 全量（BIFF8 行数上限内内存可控）。
     *
     * @param input          输入流
     * @param includeHeadRow 是否包含表头行
     * @param consumer       行回调
     */
    private static void readXls(InputStream input, boolean includeHeadRow, RowConsumer consumer) throws IOException {        try (var workbook = WorkbookFactory.create(input)) {
            if (workbook.getNumberOfSheets() == 0) {
                return;
            }
            var sheet = workbook.getSheetAt(0);
            var maxRows = configInt(ConfigKey.EXCEL_MAX_ROWS, DEFAULT_MAX_ROWS);
            int firstRow = includeHeadRow ? 0 : 1;
            int consumedRows = 0;
            for (int rowIndex = firstRow; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
                var row = sheet.getRow(rowIndex);
                if (row == null) {
                    continue;
                }
                var cells = new LinkedHashMap<Integer, ExcelCell>();
                for (int columnIndex = 0; columnIndex < row.getLastCellNum(); columnIndex++) {
                    var cell = row.getCell(columnIndex);
                    if (cell == null) {
                        continue;
                    }
                    var parsed = toCell(cell, rowIndex, columnIndex);
                    if (parsed != null && parsed.getType() != ExcelCell.Type.EMPTY) {
                        cells.put(columnIndex, parsed);
                    }
                }
                if (!cells.isEmpty()) {
                    if (++consumedRows > maxRows) {
                        throw new ArgumentException("Excel行数超过上限[" + maxRows + "]，已拒绝导入");
                    }
                    consumer.accept(cells);
                }
            }
        }
    }

    /**
     * xls 单元格转统一点模型。
     *
     * @param cell        POI 单元格
     * @param rowIndex    行号
     * @param columnIndex 列号
     * @return 单元格数据，空值返回 null
     */
    private static ExcelCell toCell(Cell cell, int rowIndex, int columnIndex) {
        var type = cell.getCellType();
        if (type == CellType.FORMULA) {
            type = cell.getCachedFormulaResultType();
        }
        return switch (type) {
            case STRING -> new ExcelCell(rowIndex, columnIndex, ExcelCell.Type.STRING,
                    cell.getStringCellValue(), cell.getStringCellValue());
            case NUMERIC -> numericCell(cell, rowIndex, columnIndex);
            case BOOLEAN -> new ExcelCell(rowIndex, columnIndex, ExcelCell.Type.BOOLEAN,
                    cell.getBooleanCellValue(), String.valueOf(cell.getBooleanCellValue()));
            case ERROR -> new ExcelCell(rowIndex, columnIndex, ExcelCell.Type.ERROR, null,
                    FormulaError.forInt(cell.getErrorCellValue()).getString());
            default -> null;
        };
    }

    /**
     * 数值单元格转统一点模型（含日期判定）。
     *
     * @param cell        POI 单元格
     * @param rowIndex    行号
     * @param columnIndex 列号
     * @return 单元格数据
     */
    private static ExcelCell numericCell(Cell cell, int rowIndex, int columnIndex) {
        if (DateUtil.isCellDateFormatted(cell)) {
            var dateTime = cell.getLocalDateTimeCellValue();
            var format = cell.getCellStyle() == null ? null : cell.getCellStyle().getDataFormatString();
            return new ExcelCell(rowIndex, columnIndex, ExcelCell.Type.DATE, dateTime, dateText(dateTime, format));
        }
        var number = BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros();
        return new ExcelCell(rowIndex, columnIndex, ExcelCell.Type.NUMBER, number, number.toPlainString());
    }

    /**
     * xlsx 工作表事件处理器：保留原始值类型，公式只取缓存值。
     */
    private static final class XlsxSheetHandler extends DefaultHandler {
        /**
         * 共享字符串表
         */
        private final SharedStrings sharedStrings;
        /**
         * 样式表（可能为 null）
         */
        private final StylesTable styles;
        /**
         * 是否 1904 日期系统
         */
        private final boolean date1904;
        /**
         * 是否包含表头行
         */
        private final boolean includeHeadRow;
        /**
         * 行数上限（读取过程中超限即中断）
         */
        private final int maxRows;
        /**
         * 行回调
         */
        private final RowConsumer consumer;
        /**
         * 已消费行数（含表头行）
         */
        private int consumedRows;
        /**
         * 当前行非空单元格
         */
        private final Map<Integer, ExcelCell> cells = new HashMap<>();
        /**
         * 当前行号（从 0 开始）
         */
        private int rowIndex = -1;
        /**
         * 当前列号
         */
        private int columnIndex = -1;
        /**
         * 上一列号（用于缺失 r 属性时递推）
         */
        private int lastColumnIndex = -1;
        /**
         * 单元格类型属性 t
         */
        private String cellType;
        /**
         * 样式索引
         */
        private int styleIndex = -1;
        /**
         * &lt;v&gt; 原文
         */
        private final StringBuilder raw = new StringBuilder();
        /**
         * &lt;is&gt;&lt;t&gt; 原文
         */
        private final StringBuilder inline = new StringBuilder();
        /**
         * 是否处于 &lt;v&gt;
         */
        private boolean inValue;
        /**
         * 是否处于 &lt;is&gt;
         */
        private boolean inInline;
        /**
         * 是否处于内联文本 &lt;t&gt;
         */
        private boolean inInlineText;

        /**
         * @param sharedStrings  共享字符串表
         * @param styles         样式表
         * @param date1904       是否 1904 日期系统
         * @param includeHeadRow 是否包含表头行
         * @param maxRows        行数上限
         * @param consumer       行回调
         */
        private XlsxSheetHandler(SharedStrings sharedStrings, StylesTable styles, boolean date1904,
                                 boolean includeHeadRow, int maxRows, RowConsumer consumer) {
            this.sharedStrings = sharedStrings;
            this.styles = styles;
            this.date1904 = date1904;
            this.includeHeadRow = includeHeadRow;
            this.maxRows = maxRows;
            this.consumer = consumer;
        }

        @Override
        public void startElement(String uri, String localName, String qName, Attributes attributes) {
            switch (localName) {
                case "row" -> {
                    rowIndex = intValue(attributes.getValue("r"), rowIndex + 2) - 1;
                    lastColumnIndex = -1;
                    cells.clear();
                }
                case "c" -> {
                    columnIndex = columnIndex(attributes.getValue("r"), lastColumnIndex + 1);
                    lastColumnIndex = columnIndex;
                    cellType = attributes.getValue("t");
                    styleIndex = intValue(attributes.getValue("s"), -1);
                    raw.setLength(0);
                    inline.setLength(0);
                }
                case "v" -> inValue = true;
                case "is" -> inInline = true;
                case "t" -> inInlineText = inInline;
                default -> {
                }
            }
        }

        @Override
        public void characters(char[] chars, int start, int length) {
            if (inValue) {
                raw.append(chars, start, length);
            } else if (inInlineText) {
                inline.append(chars, start, length);
            }
        }

        @Override
        public void endElement(String uri, String localName, String qName) {
            switch (localName) {
                case "v" -> inValue = false;
                case "t" -> inInlineText = false;
                case "is" -> inInline = false;
                case "c" -> {
                    if (columnIndex >= 0) {
                        var cell = buildCell();
                        if (cell.getType() != ExcelCell.Type.EMPTY) {
                            cells.put(columnIndex, cell);
                        }
                    }
                }
                case "row" -> {
                    if (rowIndex >= 0 && ++consumedRows > maxRows) {
                        throw new ArgumentException("Excel行数超过上限[" + maxRows + "]，已拒绝导入");
                    }
                    if (rowIndex >= 0 && (includeHeadRow || rowIndex > 0) && !cells.isEmpty()) {
                        consumer.accept(new LinkedHashMap<>(cells));
                    }
                    cells.clear();
                }
                default -> {
                }
            }
        }

        /**
         * 按 t 属性构造单元格数据。
         *
         * @return 单元格数据
         */
        private ExcelCell buildCell() {
            var text = raw.toString();
            if ("s".equals(cellType)) {
                var value = sharedStrings == null ? "" : sharedStrings.getItemAt(Integer.parseInt(text)).getString();
                return value.isEmpty() ? ExcelCell.empty(rowIndex, columnIndex)
                        : new ExcelCell(rowIndex, columnIndex, ExcelCell.Type.STRING, value, value);
            }
            if ("inlineStr".equals(cellType)) {
                var value = inline.toString();
                return value.isEmpty() ? ExcelCell.empty(rowIndex, columnIndex)
                        : new ExcelCell(rowIndex, columnIndex, ExcelCell.Type.STRING, value, value);
            }
            if ("str".equals(cellType)) {
                return text.isEmpty() ? ExcelCell.empty(rowIndex, columnIndex)
                        : new ExcelCell(rowIndex, columnIndex, ExcelCell.Type.STRING, text, text);
            }
            if ("b".equals(cellType)) {
                boolean value = "1".equals(text);
                //与既有读取口径一致：布尔文本取小写 true/false
                return new ExcelCell(rowIndex, columnIndex, ExcelCell.Type.BOOLEAN, value, String.valueOf(value));
            }
            if ("e".equals(cellType)) {
                return new ExcelCell(rowIndex, columnIndex, ExcelCell.Type.ERROR, null, text);
            }
            if ("d".equals(cellType)) {
                var dateTime = parseIsoDateTime(text);
                return dateTime == null ? ExcelCell.empty(rowIndex, columnIndex)
                        : new ExcelCell(rowIndex, columnIndex, ExcelCell.Type.DATE, dateTime,
                                dateText(dateTime, formatString(styleIndex)));
            }
            if (text.isEmpty()) {
                return ExcelCell.empty(rowIndex, columnIndex);
            }
            var number = new BigDecimal(text);
            if (isDateFormat(styleIndex)) {
                var dateTime = DateUtil.getLocalDateTime(number.doubleValue(), date1904);
                return new ExcelCell(rowIndex, columnIndex, ExcelCell.Type.DATE, dateTime,
                        dateText(dateTime, formatString(styleIndex)));
            }
            return new ExcelCell(rowIndex, columnIndex, ExcelCell.Type.NUMBER, number,
                    number.stripTrailingZeros().toPlainString());
        }

        /**
         * 样式是否为日期格式。
         *
         * @param index 样式索引
         * @return true 表示日期格式
         */
        private boolean isDateFormat(int index) {
            if (styles == null || index < 0 || index >= styles.getNumCellStyles()) {
                return false;
            }
            var style = styles.getStyleAt(index);
            int formatIndex = style.getDataFormat();
            if (formatIndex == 0) {
                return false;
            }
            return DateUtil.isADateFormat(formatIndex, style.getDataFormatString());
        }

        /**
         * 样式对应的数据格式串（缺省返回 null）。
         *
         * @param index 样式索引
         * @return 格式串
         */
        private String formatString(int index) {
            if (styles == null || index < 0 || index >= styles.getNumCellStyles()) {
                return null;
            }
            return styles.getStyleAt(index).getDataFormatString();
        }
    }

    /**
     * 解析单元格引用（如 B5）的列号。
     *
     * @param reference   单元格引用
     * @param defaultValue 缺省值
     * @return 列号（从 0 开始）
     */
    private static int columnIndex(String reference, int defaultValue) {
        if (reference == null || reference.isEmpty()) {
            return defaultValue;
        }
        int column = 0;
        for (int i = 0; i < reference.length(); i++) {
            char ch = reference.charAt(i);
            if (ch < 'A' || ch > 'Z') {
                break;
            }
            column = column * 26 + (ch - 'A' + 1);
        }
        return column - 1;
    }

    /**
     * 解析整数属性。
     *
     * @param text         文本
     * @param defaultValue 缺省值
     * @return 整数
     */
    private static int intValue(String text, int defaultValue) {
        if (text == null || text.isEmpty()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /**
     * 创建禁用外部实体的 XML 解析器。
     *
     * @return XML 读取器
     */
    private static XMLReader newXmlReader() {
        try {
            var factory = SAXParserFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            return factory.newSAXParser().getXMLReader();
        } catch (Exception e) {
            throw new IllegalStateException("初始化Excel解析器失败", e);
        }
    }

    /**
     * 映射一行到对象。
     *
     * @param clazz   目标类型
     * @param columns 列元数据
     * @param cells   行单元格
     * @param <T>     目标类型
     * @return 对象
     */
    private static <T> T mapRow(Class<T> clazz, List<ExcelColumns.Column> columns, Map<Integer, ExcelCell> cells) {
        @SuppressWarnings("unchecked") var target = (T) newInstance(clazz);
        for (var column : columns) {
            var cell = cells.get(column.index());
            if (cell == null || cell.isEmpty()) {
                continue;
            }
            var value = convert(cell, column);
            if (value == null) {
                continue;
            }
            try {
                column.field().set(target, value);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("写入字段[" + column.field().getName() + "]失败", e);
            }
        }
        return target;
    }

    /**
     * 实例化目标类型（构造器已缓存）。
     *
     * @param clazz 目标类型
     * @return 实例
     */
    private static Object newInstance(Class<?> clazz) {
        var constructor = CONSTRUCTORS.computeIfAbsent(clazz, type -> {
            try {
                var declared = type.getDeclaredConstructor();
                declared.setAccessible(true);
                return declared;
            } catch (NoSuchMethodException e) {
                throw new IllegalArgumentException("类[" + type.getName() + "]缺少无参构造", e);
            }
        });
        try {
            return constructor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("实例化类[" + clazz.getName() + "]失败", e);
        }
    }

    /**
     * 单元格转字段值：优先使用列注解指定的转换器，否则按字段类型自动转换。
     *
     * @param cell   单元格
     * @param column 列元数据
     * @return 字段值
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object convert(ExcelCell cell, ExcelColumns.Column column) {
        var field = column.field();
        if (column.converter() != null) {
            return ((ExcelConverter<Object>) column.converter()).read(cell, field);
        }
        var type = field.getType();
        if (type == String.class) {
            return cell.getStringValue();
        }
        if (type == Long.class || type == long.class) {
            var number = number(cell);
            return number == null ? null : number.longValueExact();
        }
        if (type == Integer.class || type == int.class) {
            var number = number(cell);
            return number == null ? null : number.intValueExact();
        }
        if (type == Short.class || type == short.class) {
            var number = number(cell);
            return number == null ? null : number.shortValueExact();
        }
        if (type == Byte.class || type == byte.class) {
            var number = number(cell);
            return number == null ? null : number.byteValueExact();
        }
        if (type == Double.class || type == double.class) {
            var number = number(cell);
            return number == null ? null : number.doubleValue();
        }
        if (type == Float.class || type == float.class) {
            var number = number(cell);
            return number == null ? null : number.floatValue();
        }
        if (type == BigDecimal.class) {
            return number(cell);
        }
        if (type == BigInteger.class) {
            var number = number(cell);
            return number == null ? null : number.toBigIntegerExact();
        }
        if (type == Boolean.class || type == boolean.class) {
            return bool(cell);
        }
        if (type == LocalDateTime.class) {
            return dateTime(cell);
        }
        if (type == LocalDate.class) {
            var dateTime = dateTime(cell);
            return dateTime == null ? null : dateTime.toLocalDate();
        }
        if (type == LocalTime.class) {
            var dateTime = dateTime(cell);
            return dateTime == null ? null : dateTime.toLocalTime();
        }
        if (type == Date.class) {
            var dateTime = dateTime(cell);
            return dateTime == null ? null : Date.from(dateTime.atZone(ZoneId.systemDefault()).toInstant());
        }
        if (type.isEnum()) {
            return Enum.valueOf((Class<? extends Enum>) type.asSubclass(Enum.class), cell.getStringValue());
        }
        return cell.getStringValue();
    }

    /**
     * 单元格转数字。
     *
     * @param cell 单元格
     * @return 数字，无法转换返回 null
     */
    private static BigDecimal number(ExcelCell cell) {
        var value = cell.getNumberValue();
        if (value != null) {
            return value;
        }
        var text = cell.getStringValue().trim();
        if (text.isEmpty()) {
            return null;
        }
        return new BigDecimal(text);
    }

    /**
     * 单元格转布尔。
     *
     * @param cell 单元格
     * @return 布尔值
     */
    private static Boolean bool(ExcelCell cell) {
        if (cell.getType() == ExcelCell.Type.BOOLEAN) {
            return (Boolean) cell.getValue();
        }
        var number = number(cell);
        if (number != null) {
            return number.signum() != 0;
        }
        return Boolean.parseBoolean(cell.getStringValue().trim());
    }

    /**
     * 单元格转日期时间（日期单元格直接取原始值，文本按常见格式解析）。
     *
     * @param cell 单元格
     * @return 日期时间，无法解析返回 null
     */
    private static LocalDateTime dateTime(ExcelCell cell) {
        var value = cell.getDateValue();
        if (value != null) {
            return value;
        }
        var text = cell.getStringValue().trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return LocalDateTime.parse(text, DATE_TIME_FORMATTER);
        } catch (DateTimeParseException ignored) {
            //继续尝试其他格式
        }
        try {
            return LocalDate.parse(text, DATE_FORMATTER).atStartOfDay();
        } catch (DateTimeParseException ignored) {
            //继续尝试其他格式
        }
        try {
            return LocalDateTime.parse(text);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("无法解析日期[" + text + "]", e);
        }
    }

    /**
     * 解析 ISO 8601 日期时间（t="d" 的单元格）。
     *
     * @param text 文本
     * @return 日期时间，无法解析返回 null
     */
    private static LocalDateTime parseIsoDateTime(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        try {
            return LocalDateTime.parse(text);
        } catch (DateTimeParseException ignored) {
            //继续尝试日期格式
        }
        try {
            return LocalDate.parse(text).atStartOfDay();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /**
     * 日期时间格式化为展示文本：按单元格数据格式判断是否含时间部分，与替换前的读取口径一致
     * （日期时间格式输出 {@code yyyy-MM-dd HH:mm:ss}，纯日期格式输出 {@code yyyy-MM-dd}）。
     *
     * @param dateTime 日期时间
     * @param format   单元格数据格式串（可为 null）
     * @return 文本
     */
    private static String dateText(LocalDateTime dateTime, String format) {
        if (dateTime == null) {
            return "";
        }
        return hasTimePart(format) ? DATE_TIME_FORMATTER.format(dateTime) : DATE_FORMATTER.format(dateTime);
    }

    /**
     * 数据格式是否包含时间部分（忽略引号内与转义字符）。
     *
     * @param format 数据格式串
     * @return true 表示含时间部分；格式串为空时按日期时间处理
     */
    private static boolean hasTimePart(String format) {
        if (format == null || format.isEmpty()) {
            return true;
        }
        boolean quoted = false;
        for (int i = 0; i < format.length(); i++) {
            char ch = format.charAt(i);
            if (ch == '"') {
                quoted = !quoted;
                continue;
            }
            if (ch == '\\' || ch == '_' || ch == '*') {
                i++;
                continue;
            }
            if (!quoted && (ch == 'h' || ch == 'H' || ch == 's' || ch == 'S')) {
                return true;
            }
        }
        return false;
    }
}

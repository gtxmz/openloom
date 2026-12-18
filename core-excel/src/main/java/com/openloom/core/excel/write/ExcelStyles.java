package com.openloom.core.excel.write;

/**
 * 导出样式参数。
 * <p>只描述样式参数，实际的 {@link org.apache.poi.ss.usermodel.CellStyle} 由
 * {@link ExcelWorkbook} 在每个工作簿内创建并缓存，避免样式数量超上限。</p>
 */
public final class ExcelStyles {
    /**
     * 默认表头字号
     */
    private static final int DEFAULT_HEAD_FONT_SIZE = 10;
    /**
     * 表头字号
     */
    private final int headFontSize;
    /**
     * 内容单元格是否自动换行
     */
    private final boolean wrapped;

    /**
     * @param headFontSize 表头字号
     * @param wrapped      内容单元格是否自动换行
     */
    public ExcelStyles(int headFontSize, boolean wrapped) {
        this.headFontSize = headFontSize;
        this.wrapped = wrapped;
    }

    /**
     * 系统默认样式（表头 10 号字、内容自动换行）。
     *
     * @return 样式参数
     */
    public static ExcelStyles defaults() {
        return new ExcelStyles(DEFAULT_HEAD_FONT_SIZE, true);
    }

    /**
     * 表头字号。
     *
     * @return 字号（磅）
     */
    public int getHeadFontSize() {
        return headFontSize;
    }

    /**
     * 内容单元格是否自动换行。
     *
     * @return true 表示换行
     */
    public boolean isWrapped() {
        return wrapped;
    }
}

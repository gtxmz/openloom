package com.openloom.core.excel.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 读取到的单元格数据：保留原始类型与展示文本。
 * <p>xlsx 由 SAX 直接解析 {@code <c>} 节点得到，xls 由 HSSF 单元格得到；展示文本已按
 * "数字去尾零、日期格式化"的既有口径归一，供转换器直接使用。</p>
 */
public final class ExcelCell {
    /**
     * 单元格数据类型
     */
    public enum Type {
        /**
         * 文本
         */
        STRING,
        /**
         * 数字
         */
        NUMBER,
        /**
         * 布尔
         */
        BOOLEAN,
        /**
         * 日期/时间
         */
        DATE,
        /**
         * 错误值
         */
        ERROR,
        /**
         * 空
         */
        EMPTY
    }

    /**
     * 数据类型
     */
    private final Type type;
    /**
     * 原始值：String / BigDecimal / Boolean / LocalDateTime，空单元格为 null
     */
    private final Object value;
    /**
     * 展示文本
     */
    private final String text;
    /**
     * 行号（从 0 开始，含表头行）
     */
    private final int rowIndex;
    /**
     * 列号（从 0 开始）
     */
    private final int columnIndex;

    /**
     * @param rowIndex    行号
     * @param columnIndex 列号
     * @param type        数据类型
     * @param value       原始值
     * @param text        展示文本
     */
    public ExcelCell(int rowIndex, int columnIndex, Type type, Object value, String text) {
        this.rowIndex = rowIndex;
        this.columnIndex = columnIndex;
        this.type = type;
        this.value = value;
        this.text = text == null ? "" : text;
    }

    /**
     * 构造空单元格。
     *
     * @param rowIndex    行号
     * @param columnIndex 列号
     * @return 空单元格
     */
    public static ExcelCell empty(int rowIndex, int columnIndex) {
        return new ExcelCell(rowIndex, columnIndex, Type.EMPTY, null, "");
    }

    /**
     * 数据类型。
     *
     * @return 类型
     */
    public Type getType() {
        return type;
    }

    /**
     * 原始值。
     *
     * @return String / BigDecimal / Boolean / LocalDateTime，可能为 null
     */
    public Object getValue() {
        return value;
    }

    /**
     * 展示文本（数值去尾零、布尔小写、日期按固定格式）。
     *
     * @return 文本，永不为 null
     */
    public String getStringValue() {
        return text;
    }

    /**
     * 行号。
     *
     * @return 行号（从 0 开始，含表头行）
     */
    public int getRowIndex() {
        return rowIndex;
    }

    /**
     * 列号。
     *
     * @return 列号（从 0 开始）
     */
    public int getColumnIndex() {
        return columnIndex;
    }

    /**
     * 是否空单元格（无值或文本为空）。
     *
     * @return true 表示空
     */
    public boolean isEmpty() {
        return type == Type.EMPTY || text.isEmpty();
    }

    /**
     * 数字原始值。
     *
     * @return 数字，非数字类型返回 null
     */
    public BigDecimal getNumberValue() {
        return value instanceof BigDecimal number ? number : null;
    }

    /**
     * 日期原始值。
     *
     * @return 日期时间，非日期类型返回 null
     */
    public LocalDateTime getDateValue() {
        return value instanceof LocalDateTime dateTime ? dateTime : null;
    }
}

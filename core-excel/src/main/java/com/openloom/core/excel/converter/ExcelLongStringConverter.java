package com.openloom.core.excel.converter;

import com.openloom.common.utils.StringUtils;
import com.openloom.core.excel.model.ExcelCell;

import java.lang.reflect.Field;

/**
 * Long 与字符串互转。
 * <p>写出为文本单元格，避免雪花 ID 被 Excel 按数值截断为 15 位有效数字。</p>
 */
public class ExcelLongStringConverter implements ExcelConverter<Long> {
    /**
     * 单元格文本转 Long。
     *
     * @param cell  单元格
     * @param field 目标字段
     * @return Long 值（空单元格返回 null）
     */
    @Override
    public Long read(ExcelCell cell, Field field) {
        var text = cell.getStringValue();
        if (StringUtils.isEmpty(text)) {
            return null;
        }
        return Long.parseLong(text.trim());
    }

    /**
     * Long 转单元格文本。
     *
     * @param value Long 值（可能为 null）
     * @param field 源字段
     * @return 文本
     */
    @Override
    public Object write(Long value, Field field) {
        return value == null ? "" : String.valueOf(value);
    }
}

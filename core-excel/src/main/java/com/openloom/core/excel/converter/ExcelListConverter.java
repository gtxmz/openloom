package com.openloom.core.excel.converter;

import com.openloom.common.utils.ReflectUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.excel.model.ExcelCell;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 字符串与 List 互转，以英文分号为分隔符。
 */
public class ExcelListConverter implements ExcelConverter<List<?>> {
    /**
     * 元素分隔符
     */
    private static final String SEPARATOR = ";";

    /**
     * 单元格文本转 List。
     *
     * @param cell  单元格
     * @param field 目标字段（用于取元素泛型）
     * @return List 值（空单元格返回 null）
     */
    @Override
    public List<?> read(ExcelCell cell, Field field) {
        var text = cell.getStringValue();
        if (StringUtils.isEmpty(text)) {
            return null;
        }
        var elementType = ReflectUtils.getGenericType(field);
        var result = new ArrayList<>();
        for (var part : text.split(SEPARATOR)) {
            result.add(element(elementType, part.trim()));
        }
        return result;
    }

    /**
     * List 转单元格文本。
     *
     * @param value List 值（可能为 null）
     * @param field 源字段
     * @return 以英文分号拼接的文本
     */
    @Override
    public Object write(List<?> value, Field field) {
        return value == null ? "" : StringUtils.join(SEPARATOR, value);
    }

    /**
     * 单段文本按元素类型转换（未声明泛型时按文本处理）。
     *
     * @param type 元素类型
     * @param text 已去除首尾空白的文本
     * @return 元素值
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object element(Class<?> type, String text) {
        if (type == null || type == Object.class || type == String.class) {
            return text;
        }
        if (type == Long.class) {
            return Long.valueOf(text);
        }
        if (type == Integer.class) {
            return Integer.valueOf(text);
        }
        if (type == BigDecimal.class) {
            return new BigDecimal(text);
        }
        if (type.isEnum()) {
            return Enum.valueOf((Class<? extends Enum>) type.asSubclass(Enum.class), text);
        }
        throw new IllegalArgumentException("不支持的List元素类型：" + type.getName());
    }
}

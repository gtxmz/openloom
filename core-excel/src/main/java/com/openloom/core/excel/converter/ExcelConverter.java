package com.openloom.core.excel.converter;

import com.openloom.core.excel.model.ExcelCell;

import java.lang.reflect.Field;

/**
 * Excel 单元格与 Java 值互转接口。
 * <p>实现类通过 {@code @ExcelColumn(converter = XxxConverter.class)} 绑定到字段；
 * 无参构造由框架实例化并复用。</p>
 *
 * @param <T> Java 值类型
 */
public interface ExcelConverter<T> {
    /**
     * 单元格转 Java 值。
     *
     * @param cell  单元格数据（空单元格不会调用本方法）
     * @param field 目标字段（用于取类型与泛型）
     * @return Java 值
     */
    T read(ExcelCell cell, Field field);

    /**
     * Java 值转单元格数据。
     *
     * @param value Java 值（可能为 null）
     * @param field 源字段（用于取类型与泛型）
     * @return 单元格数据
     */
    Object write(T value, Field field);

    /**
     * 自动转换哨兵：仅用于注解默认值，运行期永不实例化调用。
     */
    final class Auto implements ExcelConverter<Object> {
        /**
         * 禁用实例化。
         */
        private Auto() {
        }

        @Override
        public Object read(ExcelCell cell, Field field) {
            throw new UnsupportedOperationException("自动转换哨兵不可直接调用");
        }

        @Override
        public Object write(Object value, Field field) {
            throw new UnsupportedOperationException("自动转换哨兵不可直接调用");
        }
    }
}

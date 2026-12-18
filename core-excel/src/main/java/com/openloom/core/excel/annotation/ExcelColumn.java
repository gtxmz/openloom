package com.openloom.core.excel.annotation;

import com.openloom.core.excel.converter.ExcelConverter;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Excel 列映射注解。
 * <p>只标注需要参与导入导出的字段；未标注的字段不参与映射，可另用 {@link ExcelIgnore} 显式声明忽略。</p>
 */
@Documented
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface ExcelColumn {
    /**
     * 表头标题
     *
     * @return 表头文本
     */
    String value() default "";

    /**
     * 列序号（从 0 开始）。
     * <p>未指定时按字段声明顺序占用剩余的最小列号；指定后以本值为准。</p>
     *
     * @return 列序号，负数表示未指定
     */
    int index() default -1;

    /**
     * 列宽（字符宽，1 字符≈7 像素）。
     *
     * @return 列宽，0 表示未指定（使用默认列宽）
     */
    int width() default 0;

    /**
     * 值转换器。
     *
     * @return 转换器类型，默认表示按字段类型自动转换
     */
    Class<? extends ExcelConverter<?>> converter() default ExcelConverter.Auto.class;
}

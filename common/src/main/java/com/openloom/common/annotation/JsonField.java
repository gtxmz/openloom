package com.openloom.common.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * JSON 字段语义注解（与具体 JSON 库无关）。
 *
 * <p>由 {@code OpenloomAnnotationIntrospector} 翻译为底层库的元数据：</p>
 * <ul>
 *     <li>{@link #name()}：序列化/反序列化使用的字段名；</li>
 *     <li>{@link #encode()}：为 false 时只读不写（序列化剔除、反序列化仍可写入）；</li>
 *     <li>{@link #ignore()}：为 true 时完全忽略该属性；</li>
 *     <li>{@link #format()}：日期时间格式，如 {@code yyyy-MM-dd HH:mm:ss}。</li>
 * </ul>
 *
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.METHOD})
public @interface JsonField {

    /**
     * JSON 字段名，空串表示沿用属性名。
     */
    String name() default "";

    /**
     * 是否参与序列化输出。
     */
    boolean encode() default true;

    /**
     * 是否完全忽略该属性。
     */
    boolean ignore() default false;

    /**
     * 日期时间格式。
     */
    String format() default "";
}
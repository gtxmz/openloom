package com.openloom.core.annotation;

import java.lang.annotation.*;

/**
 * 忽略Json转换，用于数据库实体类
 */
@Target({ElementType.FIELD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface JsonConvertIgnore {
}

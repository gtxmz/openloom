package com.openloom.common.annotation;

import java.lang.annotation.*;

/**
 * 当源对象有该注解的字段时赋值到目标对象时会忽略该字段（仅限使用com.openloom.system.utils.bean.BeanUtils）
 */
@Target({ElementType.FIELD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface BeanCopyIgnore {
}

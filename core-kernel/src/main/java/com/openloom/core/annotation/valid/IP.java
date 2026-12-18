package com.openloom.core.annotation.valid;

import java.lang.annotation.*;

/**
 * 校验IP地址的注解
 */
@Target({ElementType.PARAMETER,ElementType.FIELD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface IP {
}

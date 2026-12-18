package com.openloom.core.annotation.valid;

import java.lang.annotation.*;

/**
 * 校验身份证号的注解
 */
@Target({ElementType.PARAMETER,ElementType.FIELD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface IdCard {
}

package com.openloom.core.annotation.auth;

import java.lang.annotation.*;

/**
 * 用在托管类或其方法上，用于指定该方法只能由公司/租户级管理员访问
 */
@Target({ElementType.TYPE,ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Admin {
}

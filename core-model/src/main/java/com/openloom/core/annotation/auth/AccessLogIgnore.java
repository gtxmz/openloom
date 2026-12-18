package com.openloom.core.annotation.auth;

import java.lang.annotation.*;

/**
 * 被该注解标识的Controller或者方法，将不会记录访问日志
 */
@Target({ElementType.TYPE,ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface AccessLogIgnore {
}

package com.openloom.core.annotation.auth;

import java.lang.annotation.*;

/**
 * 角色权限校验（根据角色编码），多个的话以英文逗号分隔
 * 仅能用于Controller或者其方法上
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface AuthRole {
    String value();
}

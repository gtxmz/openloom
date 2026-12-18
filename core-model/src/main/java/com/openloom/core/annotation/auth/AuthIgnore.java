package com.openloom.core.annotation.auth;

import java.lang.annotation.*;

/**
 * 用于Controller的方法或Controller上，用于标识该方法或该Controller下所有方法都无须token
 * 注意，不认证token的情况下同时也就没有了compId，访问带有compId的数据库表时会报错，需要手动指定compId（LoginInfoUtils.setCompId(xxx)）
 * 建议若是用于给第三方系统提供API，则同时加上@IpLimit限制下ip，避免网络安全问题
 */
@Target({ElementType.TYPE,ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface AuthIgnore {
}

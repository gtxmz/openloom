package com.openloom.core.annotation.auth;

import java.lang.annotation.*;

/**
 * 限定当前请求的IP必须为指定的IP（通过正则匹配）
 * 仅能用于Controller或者其方法上
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface IpLimit {
    /**
     * ConfigKey中的某个key，其配置值应当是一个正则表达式或某个ip地址
     */
    String value();

    /**
     * 严格模式：配置值为空或客户端IP不可解析时一律拒绝，且回环地址不再无条件放行。
     * 默认false保持登录IP限制的既有语义（未配置即不限制）；
     * 免登录接口必须置为true，否则漏配白名单等同于对全网开放，
     * 且伪造X-Forwarded-For为回环地址即可绕过限制
     *
     * @return 是否启用严格模式
     */
    boolean strict() default false;
}

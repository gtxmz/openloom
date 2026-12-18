package com.openloom.core.domain.security;

import lombok.Getter;

/**
 * 接口限流的维度枚举（注册制：新增限流维度在此登记，同时补充RateLimitScene中该维度的默认桶参数）
 */
@Getter
public enum RateLimitDim {
    /**
     * 按访问者IP限流
     */
    IP("ip"),
    /**
     * 按设备指纹（browserId请求头）限流
     */
    DEVICE("dev"),
    /**
     * 按登录账号限流（仅能在解密出明文账号的服务内代码式检查，拦截器层忽略该维度）
     */
    ACCOUNT("acc");

    /**
     * 维度标识：同时用作缓存key的维度段与配置key的中缀（如open-loom.ratelimit.login.ip-capacity）
     */
    private final String infix;

    RateLimitDim(String infix) {
        this.infix = infix;
    }
}

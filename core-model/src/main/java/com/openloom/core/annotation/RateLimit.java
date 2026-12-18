package com.openloom.core.annotation;

import com.openloom.core.domain.security.RateLimitDim;
import com.openloom.core.domain.security.RateLimitScene;

import java.lang.annotation.*;

/**
 * 接口令牌桶限流注解，可以在方法上加，也可以在类上加
 * <p>
 * 由全局路由拦截器统一处理：按声明的维度逐一取令牌，任一维度拒绝则以429状态码返回。
 * IP/设备维度在拦截器层检查；ACCOUNT维度无法在拦截器层解析（登录接口的账号是RSA密文），
 * 需在服务内解密后调用RateLimitService.checkAccount检查，拦截器会忽略注解中声明的ACCOUNT维度。
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RateLimit {
    /**
     * 限流场景（决定桶参数的配置key与默认值）
     *
     * @return 场景枚举
     */
    RateLimitScene scene();

    /**
     * 参与限流的维度
     *
     * @return 维度数组
     */
    RateLimitDim[] dims() default {RateLimitDim.IP, RateLimitDim.DEVICE};
}

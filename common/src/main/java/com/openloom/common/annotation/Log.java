package com.openloom.common.annotation;

import com.openloom.common.domain.common.BusinessType;

import java.lang.annotation.*;

/**
 * 业务日志记录（写入主数据库中），用于Controller的action中，放在其他函数上不生效（检测当前函数有无@Mapping注解并且当前类有无@Controller注解）
 * 尽量用于重要的接口，如增删改以及重要的查询，因为已经有全局接口日志记录功能了，这2个功能有重复，全局接口日志记录因为内容多因而保存时间短并且有可能不开启
 * 这个日志保存的时间可以更长些
 */
@Target({ ElementType.METHOD })
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Log {
    /**
     * 模块，支持从函数参数中读取变量，例如 lock:user:{userId}，则从函数入参查找userId的变量
     * 支持变量的字段属性，例如lock:user:{user.id}
     */
    String module() default "";

    /**
     * 业务类型
     */
    BusinessType businessType() default BusinessType.OTHER;

    /**
     * 是否域控单点登录接口（该接口的日志记录逻辑有区别）
     */
    boolean isAdSsoLogin() default false;
}

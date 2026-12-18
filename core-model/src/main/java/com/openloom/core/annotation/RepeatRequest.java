package com.openloom.core.annotation;

import java.lang.annotation.*;

/**
 * 防止接口重复请求，可以在方法上加，也可以在类上加
 */
@Target({ElementType.TYPE,ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RepeatRequest {
    int interval() default  5000;//间隔时间(ms)，小于此时间并且提交的内容相同则视为重复提交
    String message() default  "不允许重复请求，请稍后再试";//提示消息
}

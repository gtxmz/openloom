package com.openloom.common.annotation;

import com.openloom.common.constant.LockConfig;
import com.openloom.common.domain.common.LockType;

import java.lang.annotation.*;

/**
 * 锁注解
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Lock {
    /**
     * 若在使用注解时不指定value的值则该注解不生效，因为获取锁的时候需要指定一个key
     * 可以使用函数参数或参数的属性，例：lock:user:${userId}  lock:user:${user.id}
     */
    String value();

    /**
     * 业务名，若未获取到锁，会告知前端该业务名
     */
    String name() default "";

    /**
     * 尝试等待上锁的时间，超过该时间仍未能成功上锁则抛出异常（数据××被××锁定），单位：秒，小于或等于0则表示一直等待
     */
    int time() default (int) LockConfig.DEFAULT_TIME;

    /**
     * 锁的类型
     */
    LockType type() default LockType.NORMAL;

    /**
     * 是否分布式锁（集群模式下有效）
     */
    boolean distributed() default true;
}

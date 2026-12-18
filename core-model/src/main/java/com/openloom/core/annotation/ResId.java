package com.openloom.core.annotation;

import java.lang.annotation.*;

/**
 * 用于数据库表对应的实体类上，标记该字段为资源ID
 * 在进行增删改查时会自动根据当前用户权限进行过滤
 */
@Target({ElementType.FIELD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface ResId {
}

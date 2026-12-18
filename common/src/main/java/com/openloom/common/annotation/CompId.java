package com.openloom.common.annotation;

import java.lang.annotation.*;

/**
 * 用于数据库表对应的实体类上，标记该字段为公司/租户ID
 * 在进行增删改查时会自动根据当前公司/租户ID进行过滤
 * 一般无需使用本注解，实体类直接继承自CompEntity等带Comp的基类即可自动实现过滤
 * 但是有些比如日志等不需要Entity类里的那些createTime createBy等等的字段但是又有compId的筛选需求，可以手动使用本注解
 */
@Target({ElementType.FIELD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface CompId {
}

package com.openloom.common.annotation;

import java.lang.annotation.*;

/**
 * 后端的树形结构一般是id，parentId，这样的，但是前端是id,childrenList这样的，结构不同
 * 本注解是用于该类数据结构的一个转换，表示该字段用于储存转换后的childrenList数据
 */
@Target({ElementType.FIELD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface TreeChildrenList {
}

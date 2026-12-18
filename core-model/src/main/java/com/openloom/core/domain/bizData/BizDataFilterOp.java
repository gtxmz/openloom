package com.openloom.core.domain.bizData;

/**
 * 业务数据筛选算子
 * <p>fset：多值命中（单值或逗号串列，值集合任一命中）；jset：JSON 数组命中（值集合任一命中）</p>
 */
public enum BizDataFilterOp {
    eq, ne, like, gt, ge, lt, le, in, notIn, between, isNull, isNotNull, fset, jset
}

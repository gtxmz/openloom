package com.openloom.core.kernel.dynamicTable.dialect;

/**
 * 分页语法形态：调用方据此选择分页 SQL 模板与参数绑定顺序
 */
public enum PagingStyle {
    /**
     * {@code limit ? offset ?}
     */
    LIMIT_OFFSET,
    /**
     * {@code offset ? rows fetch next ? rows only}
     */
    OFFSET_FETCH,
    /**
     * rownum 双层包装（先绑上限 offset+limit，再绑行号下界 offset）
     */
    ROWNUM
}

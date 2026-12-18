package com.openloom.core.domain.bizDesign;

import lombok.Data;

/**
 * 视图输出列的取值来源（{@link ViewBranch#mapping} 的 value）。
 */
@Data
public class ViewColumnSource {
    /**
     * 来源类型：column=源表列 / const=常量 / null=空值
     */
    private String kind;
    /**
     * kind=column：源表列名
     */
    private String column;
    /**
     * kind=const：常量值（按输出列的 {@link ViewColumn#getType()} 转字面量）
     */
    private Object value;
}

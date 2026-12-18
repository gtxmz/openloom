package com.openloom.core.domain.bizDesign;

import lombok.Data;

import java.util.Map;

/**
 * 数据库视图的数据分支（{@link ViewConfig#branches} 元素）：一张源表贡献一部分行，
 * 分支间 UNION ALL 合成视图数据。
 */
@Data
public class ViewBranch {
    /**
     * 源表物理表名（视图与源表同库，不加 schema 前缀）
     */
    private String table;
    /**
     * 分支过滤条件（field 为源表列名；为空表示不过滤，取全表）
     */
    private ViewFilterGroup filter;
    /**
     * 列映射：key = 输出列名（{@link ViewColumn#getName()}），
     * value = 取值来源；未覆盖的输出列视为空值（kind=null，与 UI 预填口径一致）
     */
    private Map<String, ViewColumnSource> mapping;
}

package com.openloom.core.domain.bizDesign;

import lombok.Data;

/**
 * 数据库视图的输出列定义（{@link ViewConfig#columns} 元素）。
 * <p>type/length/scale 沿用数据模型字段类型词汇（TEXT/INTEGER/DECIMAL/DATETIME/BOOLEAN/ID 等），
 * 由 {@link com.openloom.core.domain.bizDesign.DynamicViewSqlBuilder} 翻译为字面量与 CAST。</p>
 */
@Data
public class ViewColumn {
    /**
     * 输出列名（即字段 fieldKey，字母开头仅字母/数字/下划线，须包含 id 列）
     */
    private String name;
    /**
     * 显示名（同步对账时补新增字段行的名称）
     */
    private String label;
    /**
     * 字段类型（与数据模型字段类型词汇一致）
     */
    private String type;
    /**
     * 长度（TEXT/DECIMAL 等使用）
     */
    private Integer length;
    /**
     * 小数位数（DECIMAL 使用，不能超过 length）
     */
    private Integer scale;
    /**
     * 描述（同步对账时补新增字段行的描述）
     */
    private String description;
}

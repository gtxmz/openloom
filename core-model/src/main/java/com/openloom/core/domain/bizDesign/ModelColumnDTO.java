package com.openloom.core.domain.bizDesign;

import lombok.Data;

/**
 * 数据模型的物理列（供索引配置选择列使用）
 */
@Data
public class ModelColumnDTO {
    /**
     * 物理列名（DDL/索引中使用的列名）
     */
    private String column;
    /**
     * 展示名（模型字段的名称，内置列为其中文说明）
     */
    private String label;
    /**
     * 是否可建索引（按当前数据库方言判定：大对象列、不支持索引的方言、确信超限的方言为 false）
     */
    private Boolean indexable;
    /**
     * 不可建索引的原因（indexable=false 时有值，与 warning 互斥）
     */
    private String reason;
    /**
     * 按保守估算超出方言键长上限的提示（indexable=true 时才可能有值，只提示不拦）
     */
    private String warning;
    /**
     * 该列在索引键中占用的字节数估算；无法估算（大对象列、dbType 写死物理类型、方言未识别）时为 null。
     * <p>下发字节数而不是让前端自己按类型猜，是因为换算系数随方言变化，前端没有方言概念</p>
     */
    private Integer indexKeyBytes;
}

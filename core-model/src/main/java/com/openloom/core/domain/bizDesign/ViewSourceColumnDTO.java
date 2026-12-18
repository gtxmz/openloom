package com.openloom.core.domain.bizDesign;

import lombok.Data;

/**
 * 物理表的列清单（供数据库视图配置的分支列映射与过滤条件选择源列使用）
 */
@Data
public class ViewSourceColumnDTO {
    /**
     * 物理列名
     */
    private String column;
    /**
     * 展示名（列注释，无注释时取列名）
     */
    private String label;
    /**
     * 平台业务类型（与数据模型字段类型同词汇，如 TEXT/INTEGER/BOOLEAN）；类型无法映射时为 null
     */
    private String type;
    /**
     * 长度（TEXT=最大长度 / DECIMAL=总长度）；类型无法映射时为 null
     */
    private Integer length;
    /**
     * 小数位数（DECIMAL 类型时有值）
     */
    private Integer scale;
}

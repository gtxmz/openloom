package com.openloom.core.domain.bizDesign;

import lombok.Data;

/**
 * 从已有数据库表导入：可选物理表清单行（IBizDesignService#listImportTables() 返回值）
 */
@Data
public class ImportTableDTO {
    /**
     * 物理表名
     */
    private String tableName;
    /**
     * 表注释
     */
    private String tableComment;
    /**
     * 是否已被数据模型绑定
     */
    private Boolean bound;
    /**
     * 绑定的模型名称（bound 为 true 时有值）
     */
    private String boundModelName;
}

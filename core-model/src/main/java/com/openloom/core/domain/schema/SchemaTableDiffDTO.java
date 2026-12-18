package com.openloom.core.domain.schema;

import lombok.Data;

import java.util.List;

/**
 * 单表结构差异（含实体类与全部差异项）
 */
@Data
public class SchemaTableDiffDTO {
    /**
     * 数据源名称：master 主库 / log 日志库
     */
    private String dsName;
    /**
     * 物理表名
     */
    private String table;
    /**
     * 实体全名
     */
    private String entityClass;
    /**
     * 实体简单类名（列表展示用）
     */
    private String entityName;
    /**
     * 物理表是否存在
     */
    private boolean tableExists;
    /**
     * 差异项数量
     */
    private int diffCount;
    /**
     * 破坏性差异项数量
     */
    private int destructiveCount;
    /**
     * 降级说明（元数据读不到等），展示在差异清单顶部
     */
    private List<String> notices;
    /**
     * 逐项差异
     */
    private List<SchemaDiffItemDTO> items;
}

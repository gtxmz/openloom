package com.openloom.core.domain.schema;

import lombok.Data;

import java.util.List;

/**
 * 单个数据源的表结构扫描结果
 */
@Data
public class SchemaDataSourceDiffDTO {
    /**
     * 数据源名称：master 主库 / log 日志库
     */
    private String dsName;
    /**
     * 数据源展示名
     */
    private String dsLabel;
    /**
     * 数据源说明（如日志表与主库同库）
     */
    private String notice;
    /**
     * 扫描的表数量
     */
    private int tableCount;
    /**
     * 存在差异的表数量
     */
    private int diffTableCount;
    /**
     * 逐表扫描结果
     */
    private List<SchemaTableDiffDTO> tables;
}

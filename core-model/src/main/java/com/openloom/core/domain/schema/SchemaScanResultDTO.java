package com.openloom.core.domain.schema;

import lombok.Data;

import java.util.List;

/**
 * 平台系统表结构扫描结果（按数据源分组）
 */
@Data
public class SchemaScanResultDTO {
    /**
     * 各数据源扫描结果
     */
    private List<SchemaDataSourceDiffDTO> dataSources;
    /**
     * 扫描表总数
     */
    private int tableCount;
    /**
     * 存在差异的表数
     */
    private int diffTableCount;
    /**
     * 差异项总数
     */
    private int diffItemCount;
    /**
     * 破坏性差异项总数
     */
    private int destructiveItemCount;
    /**
     * 本次扫描耗时（毫秒）
     */
    private long costMs;
    /**
     * 扫描时间（yyyy-MM-dd HH:mm:ss）
     */
    private String scannedAt;
}

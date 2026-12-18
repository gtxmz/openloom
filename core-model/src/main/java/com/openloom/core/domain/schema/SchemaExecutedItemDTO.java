package com.openloom.core.domain.schema;

import lombok.Data;

/**
 * 单条 DDL 执行结果
 */
@Data
public class SchemaExecutedItemDTO {
    /**
     * 所属差异项结构指纹
     */
    private String key;
    /**
     * 差异对象类别
     */
    private String category;
    /**
     * 对象名
     */
    private String objectName;
    /**
     * 实际执行的 SQL
     */
    private String sql;
    /**
     * 执行状态：SUCCESS / FAILED
     */
    private String status;
    /**
     * 失败原因（成功时为 null）
     */
    private String message;
    /**
     * 本条 SQL 耗时（毫秒）
     */
    private long costMs;
}

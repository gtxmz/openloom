package com.openloom.core.domain.dydatasource;

import lombok.Data;

/**
 * 自定义 JDBC 驱动列表筛选条件
 */
@Data
public class JdbcDriverQuery {
    /**
     * 数据库类型配置ID（可选）
     */
    private Long configId;
    /**
     * 驱动名称（模糊匹配，可选）
     */
    private String name;
}

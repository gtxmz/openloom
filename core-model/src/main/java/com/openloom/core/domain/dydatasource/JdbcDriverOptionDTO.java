package com.openloom.core.domain.dydatasource;

import lombok.Data;

/**
 * 数据源表单的驱动选项（内置/自定义驱动下拉）
 */
@Data
public class JdbcDriverOptionDTO {
    private Long driverId;
    private String name;
    private String driverClassName;
    private String driverVersion;
}

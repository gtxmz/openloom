package com.openloom.core.domain.dydatasource;

import lombok.Data;

/**
 * 自定义 JDBC 驱动文件（详情展示用）
 */
@Data
public class JdbcDriverFileDTO {
    private Long id;
    private String fileName;
    private Long fileSize;
    private String sha256;
    private Boolean mainJar;
    private Integer sort;
}

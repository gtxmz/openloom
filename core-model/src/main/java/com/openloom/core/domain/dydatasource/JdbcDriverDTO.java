package com.openloom.core.domain.dydatasource;

import com.easy.query.solon.integration.option.DatabaseEnum;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 自定义 JDBC 驱动（列表与详情共用）
 */
@Data
public class JdbcDriverDTO {
    private Long id;
    /**
     * 驱动名称（同一数据库类型下唯一）
     */
    private String name;
    /**
     * 数据库类型配置ID（sys_dynamic_datasource_config.id）
     */
    private Long configId;
    /**
     * 数据库类型（冗余自配置行）
     */
    private DatabaseEnum dbType;
    /**
     * 数据库类型展示名
     */
    private String dbTypeName;
    /**
     * 默认驱动类名
     */
    private String driverClassName;
    /**
     * 解析出的 Driver 实现类名列表
     */
    private List<String> classNames;
    /**
     * JAR MANIFEST 中的驱动版本（可为空）
     */
    private String driverVersion;
    private Integer fileCount;
    private Long totalSize;
    private String checksum;
    private Boolean enable;
    private String remark;
    private LocalDateTime createTime;
    /**
     * 文件清单（仅详情接口填充）
     */
    private List<JdbcDriverFileDTO> files;
}

package com.openloom.core.domain.dydatasource;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.easy.query.solon.integration.option.DatabaseEnum;
import com.openloom.core.domain.dydatasource.proxy.SysJdbcDriverEntityProxy;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 自定义 JDBC 驱动（系统配置，全局共用，故不需要compId）
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_jdbc_driver", comment = "自定义JDBC驱动")
@TableIndex(name = "idx_jdbc_driver_config", fields = {"configId", "enable"}, comment = "按类型配置与启用状态检索驱动")
@EasyAlias("jdbcDriver")
@EntityFileProxy
public class SysJdbcDriverEntity extends Entity implements ProxyEntityAvailable<SysJdbcDriverEntity, SysJdbcDriverEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "驱动名称")
    private String name;
    @TableColumn(kind = DynamicColumnKind.ID, comment = "数据库类型配置ID（sys_dynamic_datasource_config.id）")
    private Long configId;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "数据库类型，冗余自类型配置")
    private DatabaseEnum dbType;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 30, comment = "数据库类型名称，冗余自类型配置")
    private String dbTypeName;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 200, comment = "默认驱动类名")
    private String driverClassName;
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "解析出的java.sql.Driver实现类名JSON数组")
    private String classNames;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "驱动版本（JAR MANIFEST Implementation-Version）")
    private String driverVersion;
    @TableColumn(kind = DynamicColumnKind.INT, comment = "文件数")
    private Integer fileCount;
    @TableColumn(kind = DynamicColumnKind.ID, comment = "文件总字节数")
    private Long totalSize;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "全部JAR拼接的SHA-256")
    private String checksum;
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用")
    private Boolean enable;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "备注")
    private String remark;
}

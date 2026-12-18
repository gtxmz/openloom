package com.openloom.core.domain.dydatasource;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.dydatasource.proxy.SysJdbcDriverFileEntityProxy;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 自定义 JDBC 驱动文件（一个驱动可包含主 JAR 与多个依赖 JAR）
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_jdbc_driver_file", comment = "自定义JDBC驱动文件")
@TableIndex(name = "idx_jdbc_driver_file_driver", fields = {"driverId"}, comment = "按驱动记录检索文件")
@EasyAlias("jdbcDriverFile")
@EntityFileProxy
public class SysJdbcDriverFileEntity extends Entity implements ProxyEntityAvailable<SysJdbcDriverFileEntity, SysJdbcDriverFileEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.ID, comment = "驱动ID（sys_jdbc_driver.id）")
    private Long driverId;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 255, comment = "原始文件名")
    private String fileName;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 1000, comment = "历史落盘绝对路径（兼容旧数据，新记录为空）")
    private String path;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "统一存储键（IStorageBackend 相对路径）")
    private String storageKey;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "文件SHA-256")
    private String sha256;
    @TableColumn(kind = DynamicColumnKind.ID, comment = "文件字节数")
    private Long fileSize;
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否主JAR")
    private Boolean mainJar;
    @TableColumn(kind = DynamicColumnKind.INT, comment = "排序号")
    private Integer sort;
}

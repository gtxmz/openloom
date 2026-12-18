package com.openloom.core.domain.dydatasource;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.easy.query.solon.integration.option.DatabaseEnum;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.dydatasource.proxy.SysDynamicDataSourceConfigEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_dynamic_datasource_config", comment = "动态数据源类型配置")
@EasyAlias("dsc")
@EntityFileProxy
public class SysDynamicDataSourceConfigEntity extends Entity implements ProxyEntityAvailable<SysDynamicDataSourceConfigEntity, SysDynamicDataSourceConfigEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.STRING, length = 30, comment = "数据库类型的名称")
    private String dbTypeName;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "数据库类型，对应DatabaseEnum")
    private DatabaseEnum dbType;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "JDBC驱动的类名")
    private String driverClassName;
    @TableColumn(kind = DynamicColumnKind.STRING, comment = "JDBC URL模板")
    private String jdbcUrlTemplate;
}

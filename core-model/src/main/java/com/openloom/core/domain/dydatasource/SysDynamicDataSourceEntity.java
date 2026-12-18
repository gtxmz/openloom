package com.openloom.core.domain.dydatasource;

import com.easy.query.core.annotation.*;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.easy.query.solon.integration.option.DatabaseEnum;
import com.easy.query.solon.integration.option.NameConversionEnum;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.dydatasource.proxy.SysDynamicDataSourceEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.strategy.AESEncryptionStrategy;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 动态数据源，动态数据源全公司/租户下通用，故不需要compId
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_dynamic_datasource", comment = "动态数据源（全公司/租户下通用）")
@TableIndex(name = "idx_dds_name", fields = {"name"}, comment = "按数据源名称检索")
@EasyAlias("ds")
@EntityFileProxy
public class SysDynamicDataSourceEntity extends Entity implements ProxyEntityAvailable<SysDynamicDataSourceEntity, SysDynamicDataSourceEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "数据源名称")
    private String name;
    @Encryption(strategy = AESEncryptionStrategy.class)//在数据库中加密储存，不支持Like查询
    @TableColumn(kind = DynamicColumnKind.STRING, length = 2000, comment = "JDBC连接的URL（加密存储，明文上限2000）")
    private String jdbcUrl;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "驱动的类名")
    private String driverClassName;
    @Encryption(strategy = AESEncryptionStrategy.class)//在数据库中加密储存，不支持Like查询
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "数据库账号（加密存储，明文上限100）")
    private String username;
    @Encryption(strategy = AESEncryptionStrategy.class)//在数据库中加密储存，不支持Like查询
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "数据库密码（加密存储，明文上限100）")
    private String password;
    @TableColumn(kind = DynamicColumnKind.INT, comment = "数据库连接池的最大连接数")
    private Integer maxPoolSize;
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用")
    private Boolean enable;
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "事务排除")
    private Boolean untransaction;
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "数据库类型")
    private DatabaseEnum dbType;//数据库类型
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "物理删除时是否抛出异常")
    private Boolean deleteThrow;//物理删除时是否抛出异常
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "实体属性名与数据库字段的对照关系")
    private NameConversionEnum nameConversion;//实体属性名与数据库字段的对照关系
    @TableColumn(kind = DynamicColumnKind.INT, comment = "限制一次数据至多多少条（超出报错，避免筛选条件问题导致OOM）")
    private Integer resultSizeLimit;//限制一次数据至多多少条（超出报错，避免筛选条件问题导致OOM）
    /**
     * 数据库类型配置ID（sys_dynamic_datasource_config.id）
     * <p>标识新增时选中的类型模板：同一方言可对应多个类型（如 SAP HANA 借用 Oracle 方言），
     * 只有记录配置行ID才能把「用户选的类型」与「easy-query 方言枚举」区分开；
     * 内置数据源与历史数据为空，展示时按方言+驱动类名回退匹配。</p>
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "数据库类型配置ID（sys_dynamic_datasource_config.id）")
    private Long configId;
    /**
     * 自定义驱动ID（sys_jdbc_driver.id）
     * <p>为空表示使用内置驱动（driverClassName 指定）；非空时由自定义驱动文件加载类并包装 DataSource 建池，
     * driverClassName 取所选驱动记录中解析出的类名。</p>
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "自定义驱动ID（sys_jdbc_driver.id，为空表示内置驱动）")
    private Long driverId;
    public SysDynamicDataSourceDTO toDTO() {
        var dto = BeanUtils.copyProperties(this, SysDynamicDataSourceDTO.class);
        //密码不给前端
        dto.setPassword(null);
        return dto;
    }
}

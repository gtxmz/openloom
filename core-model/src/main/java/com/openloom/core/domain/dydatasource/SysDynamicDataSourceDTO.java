package com.openloom.core.domain.dydatasource;

import com.easy.query.solon.integration.option.DatabaseEnum;
import com.easy.query.solon.integration.option.NameConversionEnum;
import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import org.noear.solon.validation.annotation.Length;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

@Data
public class SysDynamicDataSourceDTO {
    private Long id;
    @NotBlank(message = "数据连接名不能为空")
    @Length(max = 50, message = "数据连接名长度不能超过50")
    private String name;
    @NotBlank(message = "数据连接地址不能为空")
    @Length(max = 2000, message = "数据连接地址长度不能超过2000")
    private String jdbcUrl;
    @NotBlank(message = "数据连接驱动不能为空")
    @Length(max = 100, message = "数据连接驱动长度不能超过100")
    private String driverClassName;
    @Length(max = 100, message = "数据连接用户名长度不能超过100")
    private String username;
    @Length(max = 100, message = "数据连接密码长度不能超过100")
    private String password;
    private Integer maxPoolSize;
    @NotNull(message = "`是否启用`不能为空")
    private Boolean enable;
    @NotNull(message = "`事务排除`不能为空")
    private Boolean untransaction;
    @NotNull(message = "数据库类型不能为空")
    private DatabaseEnum dbType;//数据库类型
    @NotNull(message = "物理删除时是否抛出异常不能为空")
    private Boolean deleteThrow;//物理删除时是否抛出异常
    @NotNull(message = "实体属性名与数据库字段的对照关系不能为空")
    private NameConversionEnum nameConversion;//实体属性名与数据库字段的对照关系
    @NotNull(message = "单次查询数据条数限制不能为空")
    private Integer resultSizeLimit;//限制一次查询数据至多多少条（超出报错，避免筛选条件问题导致OOM）
    /**
     * 数据库类型配置ID（sys_dynamic_datasource_config.id），标识新增时选中的类型模板
     * <p>可为空：内置数据源与历史数据没有该值，展示时按 dbType + driverClassName 回退匹配。</p>
     */
    private Long configId;
    /**
     * 自定义驱动ID（sys_jdbc_driver.id），为空表示使用内置驱动
     */
    private Long driverId;
    /**
     * 自定义驱动展示名（出参专用，按 driverId 精确匹配；驱动停用后仍返回名称用于回显）
     */
    private String driverName;
    /**
     * 数据库类型展示名（出参专用，按 configId 精确匹配，为空时按 dbType + driverClassName 回退）
     */
    private String dbTypeName;
    //是否是默认数据源
    private boolean defaults = false;
    //是否是内置数据源（代码里配置的）
    private boolean buildIn = false;
    //空闲连接数量
    private Integer idleConnections;
    //活动连接数量
    private Integer activeConnections;
    //连接池中的总连接数
    private Integer totalConnections;
    //等待连接的线程数量
    private Integer threadsAwaitingConnection;
    public SysDynamicDataSourceEntity toEntity(){
        return BeanUtils.copyProperties(this, SysDynamicDataSourceEntity.class);
    }
}

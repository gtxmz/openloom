package com.openloom.core.service.impl.dydatasource;

import com.easy.query.solon.integration.option.DatabaseEnum;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.dydatasource.SysDynamicDataSourceConfigEntity;
import com.openloom.core.domain.dydatasource.SysDynamicDataSourceEntity;
import com.zaxxer.hikari.HikariDataSource;

import java.util.List;
import java.util.Objects;

/**
 * 动态数据源纯计算辅助：类型名解析、内置驱动探测、配置指纹、驱动比较与连接池创建
 */
final class DynamicDataSourceSupport {
    private DynamicDataSourceSupport() {
    }

    /**
     * 解析数据库类型展示名
     * <p>优先按类型配置ID精确匹配；配置ID为空（内置数据源、历史数据）时先按方言过滤，
     * 同方言多行（Oracle 与 SAP HANA 共用 ORACLE、SQL92 与 PI 共用 SQL92）再用驱动类名定位，
     * 仍无法区分取第一条；配置里没有对应方言时回退方言枚举名。</p>
     *
     * @param configs         类型配置全集
     * @param configId        类型配置ID（可空）
     * @param dbType          方言枚举（可空）
     * @param driverClassName 驱动类名（可空）
     * @return 类型展示名；方言为空且无配置时返回 null
     */
    static String resolveDbTypeName(List<SysDynamicDataSourceConfigEntity> configs, Long configId,
                                    DatabaseEnum dbType, String driverClassName) {
        if (configId != null) {
            for (var config : configs) {
                if (configId.equals(config.getId())) {
                    return config.getDbTypeName();
                }
            }
        }
        var sameType = configs.stream().filter(config -> config.getDbType() == dbType).toList();
        if (sameType.size() > 1 && StringUtils.isNotEmpty(driverClassName)) {
            for (var config : sameType) {
                if (driverClassName.equals(config.getDriverClassName())) {
                    return config.getDbTypeName();
                }
            }
        }
        if (!sameType.isEmpty()) {
            return sameType.getFirst().getDbTypeName();
        }
        return dbType == null ? null : dbType.name();
    }

    /**
     * 判断类型配置的内置驱动类是否可由平台类加载器加载
     *
     * @param driverClassName 内置驱动类名
     * @return 可加载返回 true
     */
    static boolean builtInDriverAvailable(String driverClassName) {
        if (StringUtils.isEmpty(driverClassName)) {
            return false;
        }
        try {
            Class.forName(driverClassName, false, DynamicDataSourceSupport.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    /**
     * 计算动态数据源配置指纹：任一影响连接池的配置变化都会触发运行态重建
     */
    static String fingerprint(SysDynamicDataSourceEntity entity) {
        return String.join("\u0002",
                nvl(entity.getName()),
                nvl(entity.getJdbcUrl()),
                nvl(entity.getUsername()),
                nvl(entity.getPassword()),
                entity.getDriverId() == null ? "" : entity.getDriverId().toString(),
                nvl(entity.getDriverClassName()),
                entity.getDbType() == null ? "" : entity.getDbType().name(),
                entity.getDeleteThrow() == null ? "" : entity.getDeleteThrow().toString(),
                entity.getNameConversion() == null ? "" : entity.getNameConversion().name(),
                entity.getResultSizeLimit() == null ? "" : entity.getResultSizeLimit().toString(),
                entity.getMaxPoolSize() == null ? "" : entity.getMaxPoolSize().toString(),
                entity.getUntransaction() == null ? "" : entity.getUntransaction().toString()
        );
    }

    private static String nvl(String value) {
        return value == null ? "" : value;
    }

    /**
     * 判断已注册连接池与实体配置是否使用同一个驱动
     *
     * @param hikari 已注册的连接池
     * @param entity 库中的实体配置
     * @return 一致返回 true
     */
    static boolean sameDriver(HikariDataSource hikari, SysDynamicDataSourceEntity entity) {
        var dataSource = hikari.getDataSource();
        if (dataSource instanceof DriverConnectionDataSource custom) {
            return entity.getDriverId() != null && Objects.equals(custom.driverId(), entity.getDriverId());
        }
        return entity.getDriverId() == null && Objects.equals(hikari.getDriverClassName(), entity.getDriverClassName());
    }

    /**
     * 按实体配置构建连接池（自定义驱动必须包装 Driver 建池）
     */
    static HikariDataSource createHikari(SysDynamicDataSourceEntity dsEntity, JdbcDriverRuntimeRegistry driverRuntimeRegistry) {
        HikariDataSource ds = new HikariDataSource();
        if (dsEntity.getDriverId() == null) {
            ds.setJdbcUrl(dsEntity.getJdbcUrl());
            ds.setDriverClassName(dsEntity.getDriverClassName());
        } else {
            //自定义驱动：Hikari 在 dataSource 非空时跳过 driverClassName 的立即实例化校验，必须包装 Driver 建池
            var driver = driverRuntimeRegistry.driverOf(dsEntity.getDriverId(), dsEntity.getDriverClassName());
            ds.setDataSource(new DriverConnectionDataSource(dsEntity.getDriverId(), driver, dsEntity.getJdbcUrl(),
                    dsEntity.getUsername(), dsEntity.getPassword()));
            //url 仅用于连接池展示与启停一致性比较，实际连接由上方 DataSource 建立
            ds.setJdbcUrl(dsEntity.getJdbcUrl());
        }
        if (StringUtils.isNotEmpty(dsEntity.getUsername())) {
            ds.setUsername(dsEntity.getUsername());
        }
        if (StringUtils.isNotEmpty(dsEntity.getPassword())) {
            ds.setPassword(dsEntity.getPassword());
        }
        if (dsEntity.getMaxPoolSize() != null) {
            ds.setMaximumPoolSize(dsEntity.getMaxPoolSize());
        }
        return ds;
    }
}

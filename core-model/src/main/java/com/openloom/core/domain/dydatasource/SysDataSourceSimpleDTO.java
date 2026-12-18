package com.openloom.core.domain.dydatasource;

import com.easy.query.solon.integration.option.DatabaseEnum;
import lombok.Data;

/**
 * 动态数据源精简信息：仅供内部模块做数据源选择与展示使用，
 * 不包含连接地址、账号、密码与连接池指标，禁止直接暴露到管理端接口。
 */
@Data
public class SysDataSourceSimpleDTO {
    /**
     * 数据源ID，系统内置数据源没有ID
     */
    private Long id;
    /**
     * 数据源名称
     */
    private String name;
    /**
     * 数据库类型
     */
    private DatabaseEnum dbType;
    /**
     * 数据库类型展示名（取所选类型配置的名称，同一方言可对应多个类型）
     */
    private String dbTypeName;
    /**
     * 是否启用
     */
    private Boolean enable;
    /**
     * 是否系统内置数据源（代码中配置）
     */
    private boolean buildIn = false;
    /**
     * 是否默认数据源
     */
    private boolean defaults = false;
}

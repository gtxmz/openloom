package com.openloom.core.service.log;

import java.util.Collection;

/**
 * 日志库表清单提供者：可选业务模块实现本接口，把模块自有日志表纳入启动同步与表结构差异扫描。
 */
public interface ILogTableProvider {
    /**
     * 模块需要同步到日志数据源的表实体
     *
     * @return 日志表实体类型集合
     */
    Collection<Class<?>> tables();
}

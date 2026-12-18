package com.openloom.core.kernel.dynamicTable;

/**
 * 启动表结构同步清单提供者：由持有实体的 Service 实现，{@code TableSchemaSyncInitializer} 在
 * {@code AppBeanLoadEndEvent} 期收集全部实现并统一执行建表/补列/索引比对。
 * <p>跨模块（如 openloom-standalone）通过容器发现自动纳入，core 不反向依赖具体模块。</p>
 */
public interface TableSyncProvider {

    /**
     * 本服务负责启动同步的实体清单
     *
     * @return 实体类清单
     */
    Class<?>[] syncTables();

    /**
     * 同步失败是否阻断启动；反向引用表等辅助表返回 false（仅记录错误并继续）
     *
     * @return 阻断启动返回 true
     */
    default boolean fatalOnFailure() {
        return true;
    }
}

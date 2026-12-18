package com.openloom.core.service;

/**
 * 每日集中清理扩展任务：可选业务模块实现本接口，由每日集中清理服务串行调度执行。
 */
public interface ILogCleanupTask {
    /**
     * 步骤名称（用于日志定位）
     *
     * @return 步骤名称
     */
    String name();

    /**
     * 执行清理（异常由调度方隔离，不影响后续步骤）
     */
    void cleanup();
}

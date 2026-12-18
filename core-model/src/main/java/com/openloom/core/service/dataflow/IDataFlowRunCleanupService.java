package com.openloom.core.service.dataflow;

/**
 * 数据流运行记录过期清理入口：按保留天数物理删除过期运行实例与明细。
 * <p>供平台定时清理任务跨模块调用，实现留在业务模块。</p>
 */
public interface IDataFlowRunCleanupService {
    /**
     * 清理过期运行记录（保留天数取配置，运行中的实例不清理）
     */
    void clearExpiredRuns();
}

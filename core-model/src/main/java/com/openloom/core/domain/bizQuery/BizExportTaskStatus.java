package com.openloom.core.domain.bizQuery;

/**
 * 业务导出任务状态。
 * <p>异步导出任务的终态只有完成与失败两种；运行期进度由缓存快照承担，本状态落库用于历史与孤儿清扫。</p>
 */
public enum BizExportTaskStatus {
    /**
     * 导出中
     */
    RUNNING,
    /**
     * 已完成
     */
    DONE,
    /**
     * 失败
     */
    FAILED
}

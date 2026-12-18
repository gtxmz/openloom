package com.openloom.core.domain.log;

/**
 * 进程日志导出任务状态
 */
public enum LogExportTaskStatus {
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
    FAILED;

    /**
     * 是否为终态
     *
     * @return true=终态
     */
    public boolean terminal() {
        return this != RUNNING;
    }
}

package com.openloom.core.constant;

/**
 * 定时任务单次触发记录状态
 */
public enum JobFireStatus {
    /**
     * 已登记计划，等待认领
     */
    PENDING,
    /**
     * 已被节点认领
     */
    CLAIMED,
    /**
     * 正在执行
     */
    RUNNING,
    /**
     * 执行成功
     */
    SUCCESS,
    /**
     * 执行失败且重试耗尽
     */
    FAILED,
    /**
     * 未执行（并发保护或非 leader）
     */
    SKIPPED,
    /**
     * 漏执行（停机期间未认领）
     */
    MISSED,
    /**
     * 失败等待重试
     */
    RETRY,
    /**
     * 认领节点失联且无法判定结果
     */
    STALE
}

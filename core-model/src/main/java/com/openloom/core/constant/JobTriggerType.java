package com.openloom.core.constant;

/**
 * 定时任务触发来源
 */
public enum JobTriggerType {
    /**
     * cron 计划触发
     */
    CRON,
    /**
     * 界面手动触发一次
     */
    MANUAL,
    /**
     * 执行失败自动重试
     */
    RETRY,
    /**
     * 停机期间的漏执行补记（仅标记，不自动执行）
     */
    MISFIRE,
    /**
     * 管理员对历史执行记录补跑
     */
    REPLAY
}

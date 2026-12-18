package com.openloom.dataflow.spi;

/**
 * 数据流触发类型
 *
 * @since 0.0.1
 */
public enum DfTriggerTypeEnum {
    /**
     * 手动/试运行触发（当前操作用户）
     */
    MANUAL,
    /**
     * 动态 API 入口触发（调用方身份，仅审计）
     */
    API,
    /**
     * 定时任务触发（任务配置的运行人，可空）
     */
    CRON
}

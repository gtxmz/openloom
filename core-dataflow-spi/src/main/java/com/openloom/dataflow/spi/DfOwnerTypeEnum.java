package com.openloom.dataflow.spi;

/**
 * 数据处理流宿主类型：数据流不独立存在，运行记录按宿主归属。
 */
public enum DfOwnerTypeEnum {
    /**
     * 动态接口（sys_dynamic_api，API 类型=数据处理流）
     */
    API,
    /**
     * 定时任务（sys_task，任务类型=数据处理流）
     */
    TASK
}

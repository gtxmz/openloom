package com.openloom.core.constant;

public class JobName {
    public static final String CLEAR_LOCK_KEY_CACHE = "清除同步锁缓存";
    public static final String CLEAR_EXPIRED_FILE = "清除过期文件";
    public static final String UPDATE_WORK_ID_EXPIRED = "更新机器ID过期时间";
    public static final String MONITOR_COLLECT = "采集系统监控数据";
    public static final String BIZ_QUERY_METRIC_FLUSH = "刷新业务查询监控计数";
    public static final String DAILY_CLEANUP = "每日集中清理";
    public static final String DATAFLOW_RUN_RECLAIM = "回收中断的数据流运行";
    public static final String PLUGIN_FILE_CLEANUP = "清理插件失效版本文件";
    public static final String PLUGIN_RECONCILE = "插件期望态对账";
    public static final String JOB_MISFIRE_SCAN = "定时任务补偿扫描";
    public static final String NODE_LIVENESS_SCAN = "节点存活扫描";
    public static final String STORAGE_MIGRATION = "迁移存量文件到共享存储";
    public static final String TASK_RECONCILE = "定时任务期望态对账";
    public static final String DYNAMIC_DATASOURCE_RECONCILE = "动态数据源运行态对账";
}

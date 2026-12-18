package com.openloom.core.service.task;

import com.openloom.core.constant.JobName;
import com.openloom.core.constant.JobScheduleMode;
import com.openloom.core.domain.flow.FlowConst;
import lombok.extern.slf4j.XSlf4j;

import java.util.Map;

/**
 * 调度语义解析：任务行优先，内置任务按固定映射，执行范围按语义派生。
 */
@XSlf4j
public final class JobScheduleModes {
    /**
     * 全集群共用的执行范围标识（CLUSTER_SINGLE 与 LEADER_ONLY）
     */
    public static final String SCOPE_ALL = "*";

    private static final JobScheduleMode DEFAULT_MODE = JobScheduleMode.CLUSTER_SINGLE;

    /**
     * 内置任务的调度语义：只在本节点本地维护的按节点执行，全局数据维护的只在 leader 执行
     */
    private static final Map<String, JobScheduleMode> BUILTIN_MODES = Map.ofEntries(
            Map.entry(JobName.CLEAR_LOCK_KEY_CACHE, JobScheduleMode.ALL_NODES),
            Map.entry(JobName.PLUGIN_FILE_CLEANUP, JobScheduleMode.ALL_NODES),
            Map.entry(JobName.PLUGIN_RECONCILE, JobScheduleMode.ALL_NODES),
            Map.entry(JobName.UPDATE_WORK_ID_EXPIRED, JobScheduleMode.ALL_NODES),
            Map.entry(JobName.MONITOR_COLLECT, JobScheduleMode.ALL_NODES),
            Map.entry(JobName.BIZ_QUERY_METRIC_FLUSH, JobScheduleMode.ALL_NODES),
            Map.entry(JobName.JOB_MISFIRE_SCAN, JobScheduleMode.ALL_NODES),
            Map.entry(JobName.CLEAR_EXPIRED_FILE, JobScheduleMode.LEADER_ONLY),
            Map.entry(JobName.STORAGE_MIGRATION, JobScheduleMode.LEADER_ONLY),
            Map.entry(JobName.DAILY_CLEANUP, JobScheduleMode.LEADER_ONLY),
            Map.entry(JobName.NODE_LIVENESS_SCAN, JobScheduleMode.LEADER_ONLY),
            Map.entry(JobName.DATAFLOW_RUN_RECLAIM, JobScheduleMode.LEADER_ONLY),
            Map.entry(JobName.TASK_RECONCILE, JobScheduleMode.ALL_NODES),
            Map.entry(JobName.DYNAMIC_DATASOURCE_RECONCILE, JobScheduleMode.ALL_NODES),
            Map.entry(FlowConst.JOB_TIMEOUT_SCAN, JobScheduleMode.LEADER_ONLY));

    private JobScheduleModes() {
    }

    /**
     * 解析任务行上的调度语义；为空取默认，非法值告警后取默认
     *
     * @param value 列值
     * @return 调度语义
     */
    public static JobScheduleMode parse(String value) {
        if (value == null || value.isBlank()) {
            return DEFAULT_MODE;
        }
        try {
            return JobScheduleMode.valueOf(value);
        } catch (IllegalArgumentException e) {
            log.warn("无法识别的调度语义[{}]，按 {} 处理", value, DEFAULT_MODE);
            return DEFAULT_MODE;
        }
    }

    /**
     * 内置任务的调度语义；未登记的内置任务按全集群一次处理
     *
     * @param jobKey 内置任务名
     * @return 调度语义
     */
    public static JobScheduleMode builtin(String jobKey) {
        return BUILTIN_MODES.getOrDefault(jobKey, DEFAULT_MODE);
    }

    /**
     * 是否为内置任务保留名：内置任务的执行入口与集群调度语义由代码固定，不允许被同名自定义任务覆盖
     *
     * @param jobKey 任务名
     * @return 是否内置任务名
     */
    public static boolean isBuiltin(String jobKey) {
        return jobKey != null && BUILTIN_MODES.containsKey(jobKey);
    }

    /**
     * 派生执行范围标识
     *
     * @param mode   调度语义
     * @param nodeId 当前节点ID
     * @return ALL_NODES 返回节点ID，其余返回 {@link #SCOPE_ALL}
     */
    public static String scope(JobScheduleMode mode, String nodeId) {
        return mode == JobScheduleMode.ALL_NODES ? nodeId : SCOPE_ALL;
    }
}

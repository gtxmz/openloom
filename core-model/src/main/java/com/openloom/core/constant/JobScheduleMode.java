package com.openloom.core.constant;

/**
 * 定时任务调度语义（集群模式下由协调层按此口径认领）
 */
public enum JobScheduleMode {
    /**
     * 每次 fireTime 全集群只执行一次（用户任务默认）
     */
    CLUSTER_SINGLE,
    /**
     * 每个在线节点各执行一次（节点本地维护类任务）
     */
    ALL_NODES,
    /**
     * 仅当前 leader 执行，故障转移后由新 leader 接管
     */
    LEADER_ONLY
}

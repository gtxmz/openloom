package com.openloom.core.service.task;

import com.openloom.core.constant.JobScheduleMode;
import com.openloom.core.constant.JobTriggerType;

import java.time.LocalDateTime;

/**
 * 一次计划触发的意图：由拦截器在 Quartz 到点（或人工触发）时构造，用于向协调层申请执行权。
 *
 * @param jobKey        任务标识（用户任务为任务名，内置任务为 job key）
 * @param taskId        用户任务ID（内置任务为空）
 * @param fireTime      计划触发时刻（秒级）
 * @param scheduleMode  调度语义
 * @param triggerType   触发来源
 * @param nodeScope     执行范围标识：CLUSTER_SINGLE/LEADER_ONLY 为 "*"，ALL_NODES 为节点ID
 */
public record JobTrigger(
        String jobKey,
        Long taskId,
        LocalDateTime fireTime,
        JobScheduleMode scheduleMode,
        JobTriggerType triggerType,
        String nodeScope) {
}

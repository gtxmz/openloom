package com.openloom.core.service.task;

import com.openloom.core.constant.JobScheduleMode;
import com.openloom.core.constant.JobTriggerType;

import java.time.LocalDateTime;

/**
 * 认领成功后的执行凭证；收尾时必须回传同一凭证，防止失联节点覆盖他人的结果。
 *
 * @param fireId      协调行ID（单机模式为空）
 * @param jobKey      任务标识
 * @param taskId      用户任务ID（内置任务为空）
 * @param fireTime    计划触发时刻
 * @param nodeScope   执行范围标识
 * @param scheduleMode 调度语义
 * @param triggerType 触发来源
 * @param attempt     本次是第几次尝试（从 1 开始）
 * @param maxAttempts 最大尝试次数
 * @param nodeKey     认领节点的稳定身份
 * @param fencingEpoch 认领时的主节点任期（单机模式为 0），收尾/续租校验任期防止旧任期覆盖新任期结果
 */
public record JobClaim(
        Long fireId,
        String jobKey,
        Long taskId,
        LocalDateTime fireTime,
        String nodeScope,
        JobScheduleMode scheduleMode,
        JobTriggerType triggerType,
        int attempt,
        int maxAttempts,
        String nodeKey,
        long fencingEpoch) {
}

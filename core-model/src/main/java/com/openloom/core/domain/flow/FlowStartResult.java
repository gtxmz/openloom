package com.openloom.core.domain.flow;

/**
 * 流程发起结果
 *
 * @param instanceId      流程实例ID
 * @param initiatorTaskId 发起人待办任务ID（仅 {@link FlowStartMode#PENDING_INITIATOR} 模式生成，
 *                        其余模式为 null）
 */
public record FlowStartResult(Long instanceId, Long initiatorTaskId) {
}

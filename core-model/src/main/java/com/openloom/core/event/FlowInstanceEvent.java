package com.openloom.core.event;

import com.openloom.common.domain.common.BusinessType;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * 流程实例变动事件（实例创建/重新提交/退回至发起人/到达终态等实例级动作，动作语义见 action）
 *
 * @param type       事件粗粒度类型（BUSINESS_TYPE 常规取 ADD=创建、UPDATE=变动）
 * @param action     动作常量：start(创建)/submit(重新提交)/skip(无审批人按配置跳过)/force_jump(强制跳转)/
 *                   force_end(强制结束)/cancel(流程被删除且业务数据保留)，实例终态时为状态常量 APPROVED/REJECTED/VOIDED/FORCE_FINISHED/FAILED
 * @param instanceId 流程实例ID
 * @param title      流程标题
 * @param modelId    数据模型ID（关联业务表单）
 * @param dataId     业务数据ID（动态表主键）
 * @param state      事件后实例状态（FlowConst.STATE_*：RUNNING/REJECTED/APPROVED/VOIDED/FORCE_FINISHED/FAILED）
 * @param operatorId 操作人ID（系统动作为 null，如超时自动通过）
 * @param compId     租户公司ID
 */
public record FlowInstanceEvent(@NonNull BusinessType type, @NonNull String action, @NonNull Long instanceId,
                                @Nullable String title, @Nullable Long modelId, @Nullable Long dataId,
                                @Nullable String state, @Nullable Long operatorId, @Nullable Long compId) {
}

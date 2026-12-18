package com.openloom.core.event;

import com.openloom.common.domain.common.BusinessType;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * 流程任务变动事件（待办到达/办结/转办/加签/抄送/暂存/超时提醒等任务级动作，动作语义见 action）
 *
 * @param type       事件粗粒度类型（BUSINESS_TYPE 常规取 ADD=任务到达、UPDATE=任务变动）
 * @param action     动作常量：arrived(待办到达)/approve(同意)/reject(退回)/transfer(转办)/addSign(加签)/
 *                   cc(抄送)/save(暂存)/submit(重新提交)，超时提醒为 notify
 * @param instanceId 所属流程实例ID
 * @param taskId     任务ID（动作对象；实例级到达通知等无任务场景为 null）
 * @param nodeName   动作发生时所在节点名称
 * @param assigneeId 任务当前办理人ID（转办后为新办理人；超时提醒为原办理人）
 * @param operatorId 操作人ID（系统动作为 null，如超时自动通过）
 * @param compId     租户公司ID
 */
public record FlowTaskEvent(@NonNull BusinessType type, @NonNull String action, @NonNull Long instanceId,
                            @Nullable Long taskId, @Nullable String nodeName, @Nullable Long assigneeId,
                            @Nullable Long operatorId, @Nullable Long compId) {
}

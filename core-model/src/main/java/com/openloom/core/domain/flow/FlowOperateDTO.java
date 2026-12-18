package com.openloom.core.domain.flow;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;
import java.util.Map;

/**
 * 流程操作入参（同意/退回/转办/加签/抄送/暂存/作废/重提交共用，各接口按需校验字段）
 */
@Data
public class FlowOperateDTO {
    /**
     * 待办任务ID（基于任务的操作必传）
     */
    @NotNull(message = "任务ID不能为空")
    private Long taskId;
    /**
     * 流程实例ID（实例级并发锁用，必须与任务所属实例一致）
     */
    @NotNull(message = "实例ID不能为空")
    private Long instanceId;
    /**
     * 处理意见（退回/作废必填，其余可选）
     */
    private String comment;
    /**
     * 表单数据（同意/暂存/重提交时保存，key=列名）。
     * <p>前端只提交相对加载时基线发生变化的字段，因此载荷里的 key 即用户的修改意图；
     * 可写范围再由节点字段权限或 formFields 白名单收敛。</p>
     */
    private Map<String, Object> data;
    /**
     * 乐观锁基线版本号（加载表单时由 FlowFormDataDTO.version 下发，提交时原样带回）。
     * <p>不放进 {@link #data}：data 要过模型字段白名单，而 version 是服务端管理的内置列。
     * 仅在实际要写业务数据时校验非空，退回/转办/抄送等不落业务数据的操作无需传。</p>
     */
    private Long version;
    /**
     * 目标人员ID列表（转办=单人；加签/抄送=多人）
     */
    private List<Long> assigneeIds;
    /**
     * 下一人工节点预指定处理人（nodeId→用户ID列表）。
     * <p>提交时探测接口发现的下游「由上一节点指定人员」节点，由操作人弹窗选择随本次请求携带；
     * 引擎在令牌推进到达对应节点时一次性消费（不落库），节点未到达或未命中则不生效。</p>
     */
    private Map<String, List<Long>> nextAssignees;
    /**
     * 本次操作时已从表单移除的附件ID；仅在实际写入业务数据的操作中生效，审批生效后才清理
     */
    private List<Long> removedFileIds;
    /**
     * 退回目标节点ID（仅退回时使用，可空）。
     * <p>候选目标由任务详情 {@code rejectTargets} 下发：候选唯一时可不传，候选多于一个时必须传，
     * 且必须命中候选集合，否则拒绝本次退回。</p>
     */
    private String targetNodeId;
}

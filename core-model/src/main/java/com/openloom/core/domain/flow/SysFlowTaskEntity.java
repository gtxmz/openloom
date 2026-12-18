package com.openloom.core.domain.flow;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.flow.proxy.SysFlowTaskEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 工作流待办任务（人工节点按审批人集合生成，一人一条；或签均可操作，会签按完成条件判定）
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_flow_task", comment = "工作流待办任务")
@TableIndex(name = "idx_flow_task_state_due_time", fields = {"state", "dueTime"}, comment = "超时扫描按状态+截止时间")
@TableIndex(name = "idx_flow_task_assignee_state", fields = {"assigneeId", "state"}, comment = "待办/已办主路径")
@TableIndex(name = "idx_flow_task_inst_assignee", fields = {"instanceId", "assigneeId"}, comment = "参与判定")
@TableIndex(name = "idx_flow_task_node_inst", fields = {"nodeInstanceId"}, comment = "会签/加签/退回派生查询")
@EasyAlias("flowTask")
@EntityFileProxy
@FieldNameConstants
public class SysFlowTaskEntity extends Entity implements ProxyEntityAvailable<SysFlowTaskEntity, SysFlowTaskEntityProxy> {
    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "所属流程实例ID")
    private Long instanceId;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "所属节点执行记录ID")
    private Long nodeInstanceId;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, notNull = BoolDefault.TRUE, comment = "节点ID")
    private String nodeId;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "节点名称")
    private String nodeName;

    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE, comment = "办理人用户ID")
    private Long assigneeId;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, notNull = BoolDefault.TRUE, comment = "状态：PENDING待办/DONE已办/CANCELLED已取消")
    private String state;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, notNull = BoolDefault.TRUE, comment = "任务类型：NORMAL常规/ADD_SIGN加签派生/TRANSFER转办派生")
    private String taskKind;

    @TableColumn(kind = DynamicColumnKind.ID, comment = "转办/加签来源任务ID")
    private Long sourceTaskId;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "办理动作：approve同意/reject退回/transfer转办/void作废/submit重提交等")
    private String action;

    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "处理意见（富文本HTML，写入前统一经ContentSanitizer净化）")
    private String comment;

    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "超时截止时间（节点配置了超时才有值）")
    private LocalDateTime dueTime;

    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "超时动作（冗余节点配置）：auto_pass自动通过/auto_reject自动退回/notify仅提醒")
    private String timeoutAction;

    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "超时提醒是否已发送（防重复）")
    private Boolean timeoutNotified;

    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "办结时间")
    private LocalDateTime finishTime;

    @TableColumn(kind = DynamicColumnKind.BOOLEAN, notNull = BoolDefault.TRUE, comment = "是否已查看（流程中心：待办NEW标记）")
    // 新建任务即未读；数据库列由 codefirst 生成且无 DEFAULT，所有 insert 依赖此初值
    private Boolean isRead = false;

    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "查看时间（流程中心标记）")
    private LocalDateTime readTime;
}

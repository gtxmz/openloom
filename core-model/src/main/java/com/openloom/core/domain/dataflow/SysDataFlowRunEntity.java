package com.openloom.core.domain.dataflow;

import com.openloom.dataflow.spi.DfOwnerTypeEnum;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import com.openloom.dataflow.spi.DfTriggerTypeEnum;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.dataflow.proxy.SysDataFlowRunEntityProxy;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 数据处理流运行实例：一次完整执行一行；按宿主（动态接口/定时任务）归属，compId 取触发上下文。
 *
 * @since 0.0.1
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_data_flow_run", comment = "数据处理流运行实例")
@TableIndex(name = "idx_dfr_owner", fields = {"ownerType", "ownerId", "startedAt"}, comment = "按宿主查运行历史")
@TableIndex(name = "idx_dfr_status", fields = {"status", "startedAt"}, comment = "状态筛选")
@EasyAlias("dataFlowRun")
@EntityFileProxy
@FieldNameConstants
public class SysDataFlowRunEntity extends CompEntity implements ProxyEntityAvailable<SysDataFlowRunEntity, SysDataFlowRunEntityProxy> {
    /**
     * 宿主类型（API=动态接口；TASK=定时任务）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "宿主类型（API=动态接口；TASK=定时任务）", notNull = BoolDefault.TRUE)
    private DfOwnerTypeEnum ownerType;
    /**
     * 宿主记录ID（sys_dynamic_api.id / sys_task.id）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "宿主记录ID（动态接口ID/定时任务ID）", notNull = BoolDefault.TRUE)
    private Long ownerId;
    /**
     * 宿主版本号（接口为发布版本号；定时任务无版本，为空）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "宿主版本号（接口发布版本；任务为空）")
    private Integer ownerVersion;
    /**
     * 触发类型（MANUAL/API/CRON）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "触发类型（MANUAL/API/CRON）")
    private DfTriggerTypeEnum triggerType;
    /**
     * 运行状态（RUNNING/SUCCESS/FAILED/CANCELED）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "运行状态（RUNNING/SUCCESS/FAILED/CANCELED）")
    private DfRunStatusEnum status;
    /**
     * 开始时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, length = 3, comment = "开始时间")
    private LocalDateTime startedAt;
    /**
     * 结束时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, length = 3, comment = "结束时间")
    private LocalDateTime endedAt;
    /**
     * 总耗时（毫秒）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "总耗时（毫秒）")
    private Integer durationMs;
    /**
     * 运行身份用户ID（API=调用方；CRON=任务配置人，可空；MANUAL=当前用户）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "运行身份用户ID（仅审计）")
    private Long operatorId;
    /**
     * 运行身份用户名称快照
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "运行身份用户名称快照")
    private String operatorName;
    /**
     * 触发来源IP
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "触发来源IP")
    private String triggerIp;
    /**
     * 触发入参快照（JSON：入参变量 → 值）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "触发入参快照（JSON）")
    private String inputParams;
    /**
     * 输出摘要（JSON：按「接口输出」节点裁剪后的结果）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "输出摘要（JSON）")
    private String outputSummary;
    /**
     * 大正文转存ID（输出摘要超阈值时正文落盘，PayloadStore）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "大正文转存ID（PayloadStore）")
    private Long payloadId;
    /**
     * 关联定时任务日志ID（sys_task_log，CRON 触发时）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "定时任务日志ID（CRON触发时）")
    private Long taskLogId;
    /**
     * 数据读取总行数
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "数据读取总行数")
    private Long rowsRead;
    /**
     * 数据写入总行数
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "数据写入总行数")
    private Long rowsWritten;
    /**
     * 错误信息（首个失败节点摘要）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "错误信息")
    private String errorMessage;
    /**
     * 失败节点ID（定位用）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "失败节点ID")
    private String failNodeId;
    /**
     * 当前执行节点ID（运行中实时更新）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "当前执行节点ID（运行中）")
    private String currentNodeId;
    /**
     * 当前执行节点显示名（运行中实时更新）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 200, comment = "当前执行节点显示名（运行中）")
    private String currentNodeName;
    /**
     * 最近活动时间（运行中心跳，用于失联判定）
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, length = 3, comment = "最近活动时间（运行中心跳）")
    private LocalDateTime heartbeatAt;
    /**
     * 运行定义图快照（JSON：节点/连线，仅渲染所需字段，不含节点配置大文本）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "运行定义图快照（JSON）")
    private String graphSnapshot;
    /**
     * 上下文变量快照（JSON，按单值与整包上限截断）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "上下文变量快照（JSON）")
    private String varsSnapshot;
    /**
     * 实际走通连线ID（JSON 数组；条件分支未选中与跳过边不记录）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "实际走通连线ID（JSON 数组）")
    private String activeEdgeIds;
}

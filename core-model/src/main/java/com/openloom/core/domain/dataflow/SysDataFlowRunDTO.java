package com.openloom.core.domain.dataflow;

import com.openloom.dataflow.spi.DfOwnerTypeEnum;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import com.openloom.dataflow.spi.DfTriggerTypeEnum;
import com.openloom.common.annotation.JsonField;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 数据处理流运行记录 DTO（列表行/详情）。
 *
 * @since 0.0.1
 */
@Data
public class SysDataFlowRunDTO {
    /**
     * 运行实例ID
     */
    private Long id;
    /**
     * 宿主类型（API=动态接口；TASK=定时任务）
     */
    private DfOwnerTypeEnum ownerType;
    /**
     * 宿主记录ID
     */
    private Long ownerId;
    /**
     * 宿主名称（动态接口名/任务名，联查展示）
     */
    private String ownerName;
    /**
     * 宿主版本号（接口发布版本；任务为空）
     */
    private Integer ownerVersion;
    /**
     * 触发类型（MANUAL/API/CRON）
     */
    private DfTriggerTypeEnum triggerType;
    /**
     * 运行状态
     */
    private DfRunStatusEnum status;
    /**
     * 开始时间
     */
    @JsonField(format = "yyyy-MM-dd HH:mm:ss.SSS")
    private LocalDateTime startedAt;
    /**
     * 结束时间
     */
    @JsonField(format = "yyyy-MM-dd HH:mm:ss.SSS")
    private LocalDateTime endedAt;
    /**
     * 总耗时（毫秒）
     */
    private Integer durationMs;
    /**
     * 运行身份用户名称
     */
    private String operatorName;
    /**
     * 触发来源IP
     */
    private String triggerIp;
    /**
     * 数据读取总行数
     */
    private Long rowsRead;
    /**
     * 数据写入总行数
     */
    private Long rowsWritten;
    /**
     * 错误信息
     */
    private String errorMessage;
    /**
     * 失败节点ID
     */
    private String failNodeId;
    /**
     * 当前执行节点ID（运行中）
     */
    private String currentNodeId;
    /**
     * 当前执行节点显示名（运行中）
     */
    private String currentNodeName;
    /**
     * 最近活动时间（运行中心跳）
     */
    @JsonField(format = "yyyy-MM-dd HH:mm:ss.SSS")
    private LocalDateTime heartbeatAt;
    /**
     * 运行定义图快照（JSON；仅详情返回）
     */
    private String graphSnapshot;
    /**
     * 上下文变量快照（JSON；仅详情返回）
     */
    private String varsSnapshot;
    /**
     * 实际走通连线ID（JSON 数组；仅详情返回）
     */
    private String activeEdgeIds;
    /**
     * 触发入参快照（详情返回）
     */
    private String inputParams;
    /**
     * 输出摘要（详情返回；超阈值时为摘要）
     */
    private String outputSummary;
    /**
     * 大正文转存ID（输出摘要超阈值时正文落盘）
     */
    private Long payloadId;
}

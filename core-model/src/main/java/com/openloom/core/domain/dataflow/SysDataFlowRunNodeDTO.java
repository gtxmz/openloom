package com.openloom.core.domain.dataflow;

import com.openloom.dataflow.spi.DfNodeRunStatusEnum;
import com.openloom.common.annotation.JsonField;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 节点级运行记录 DTO（运行记录页节点时间轴）。
 *
 * @since 0.0.1
 */
@Data
public class SysDataFlowRunNodeDTO {
    /**
     * 记录ID
     */
    private Long id;
    /**
     * 运行实例ID
     */
    private Long runId;
    /**
     * 节点ID
     */
    private String nodeId;
    /**
     * 节点类型（如 builtin:dbRead）
     */
    private String nodeType;
    /**
     * 节点名称
     */
    private String nodeName;
    /**
     * 执行序号（拓扑序）
     */
    private Integer seq;
    /**
     * 节点状态
     */
    private DfNodeRunStatusEnum status;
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
     * 节点耗时（毫秒）
     */
    private Integer durationMs;
    /**
     * 输入行数
     */
    private Long rowsIn;
    /**
     * 输出行数
     */
    private Long rowsOut;
    /**
     * 已尝试次数（含首次）
     */
    private Integer attempt;
    /**
     * 错误信息
     */
    private String errorMessage;
    /**
     * 样例数据转存ID（试运行为空则无样例）
     */
    private Long samplePayloadId;
}

package com.openloom.core.domain.dataflow;

import com.openloom.dataflow.spi.DfLogLevelEnum;
import com.openloom.common.annotation.JsonField;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 数据处理流运行日志 DTO（运行详情页日志页签）。
 *
 * @since 0.0.1
 */
@Data
public class SysDataFlowRunLogDTO {
    /**
     * 日志ID（增量拉取的游标）
     */
    private Long id;
    /**
     * 运行实例ID
     */
    private Long runId;
    /**
     * 节点ID（系统级日志为空）
     */
    private String nodeId;
    /**
     * 节点名称
     */
    private String nodeName;
    /**
     * 日志级别
     */
    private DfLogLevelEnum level;
    /**
     * 日志正文
     */
    private String message;
    /**
     * 日志发生时间
     */
    @JsonField(format = "yyyy-MM-dd HH:mm:ss.SSS")
    private LocalDateTime createdAt;
}

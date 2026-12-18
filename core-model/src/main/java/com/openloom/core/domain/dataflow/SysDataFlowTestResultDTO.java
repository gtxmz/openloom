package com.openloom.core.domain.dataflow;

import com.openloom.dataflow.spi.DfRunStatusEnum;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 数据处理流试运行结果：节点级状态/行数/耗时/列类型/样例 + 运行日志 + 变量快照与类型。
 *
 * @since 0.0.1
 */
@Data
public class SysDataFlowTestResultDTO {
    /**
     * 运行状态
     */
    private DfRunStatusEnum status;
    /**
     * 错误信息（首个失败节点摘要）
     */
    private String errorMessage;
    /**
     * 失败节点ID
     */
    private String failNodeId;
    /**
     * 总耗时（毫秒）
     */
    private Long durationMs;
    /**
     * 数据读取总行数
     */
    private Long rowsRead;
    /**
     * 数据写入总行数
     */
    private Long rowsWritten;
    /**
     * 节点级结果（按执行序号）
     */
    private List<SysDataFlowRunNodeDTO> nodes;
    /**
     * 叶子节点样例数据（节点ID → 样例 JSON 文本；超阈值样例仅落盘，不内联）
     */
    private Map<String, String> samples;
    /**
     * 运行日志
     */
    private List<String> logs;
    /**
     * 变量通道快照
     */
    private Map<String, Object> vars;
    /**
     * 每节点输出列结构（节点ID → 首输出端口列；无输出的节点不出现；closeAll 前采集）
     */
    private Map<String, List<SysDataFlowPreviewResultDTO.PreviewColumn>> nodeColumns;
    /**
     * 变量通道快照的运行时类型（变量名 → 值的 Java 简单类名；null 值不出现）
     */
    private Map<String, String> varTypes;
}

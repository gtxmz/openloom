package com.openloom.core.domain.dataflow;

import com.openloom.dataflow.spi.DfRunStatusEnum;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 数据处理流运行结果：运行实例标识 + 主输出数据 + 变量通道快照（API 入口响应组装用）。
 *
 * @since 0.0.1
 */
@Data
public class SysDataFlowRunResultDTO {
    /**
     * 运行实例ID
     */
    private Long runId;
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
     * 主输出数据（按输出定义裁剪行数与列；变量模式与无输出定义时为 null）
     */
    private List<Map<String, Object>> output;
    /**
     * 输出模式（DATA=数据行；VARS=上下文变量；null=宿主无输出定义）
     */
    private String outputMode;
    /**
     * 变量模式返回的变量名清单
     */
    private List<String> outputVars;
    /**
     * 变量通道快照
     */
    private Map<String, Object> vars;
}

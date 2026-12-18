package com.openloom.dataflow.engine;

import com.openloom.dataflow.spi.DfNodeRunStatusEnum;

import java.time.LocalDateTime;

/**
 * 节点执行结果（引擎产出，服务层映射落库 sys_data_flow_run_node）。
 *
 * @param nodeId        节点ID
 * @param nodeType      节点类型
 * @param nodeName      节点名称
 * @param seq           执行序号（拓扑序）
 * @param status        节点状态
 * @param startedAt     开始时间
 * @param endedAt       结束时间
 * @param durationMs    耗时（毫秒）
 * @param rowsIn        输入行数（-1=未知）
 * @param rowsOut       输出/写入行数（-1=未知）
 * @param attempt       已尝试次数（含首次）
 * @param errorMessage  错误信息
 * @param samplePayloadId 样例数据转存ID（试运行时）
 * @since 0.0.1
 */
public record NodeRunState(String nodeId, String nodeType, String nodeName, int seq, DfNodeRunStatusEnum status,
                           LocalDateTime startedAt, LocalDateTime endedAt, Integer durationMs,
                           long rowsIn, long rowsOut, int attempt, String errorMessage, Long samplePayloadId) {
}

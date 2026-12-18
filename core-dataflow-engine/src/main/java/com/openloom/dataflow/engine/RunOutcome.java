package com.openloom.dataflow.engine;

import com.openloom.dataflow.spi.DfRunStatusEnum;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.List;

/**
 * 一次运行的汇总结果：引擎产出，服务层据此落库运行实例与节点记录。
 *
 * @since 0.0.1
 */
@Getter
@RequiredArgsConstructor
public class RunOutcome {
    /**
     * 运行状态
     */
    private final DfRunStatusEnum status;
    /**
     * 错误信息（首个失败节点摘要）
     */
    private final String errorMessage;
    /**
     * 失败节点ID
     */
    private final String failNodeId;
    /**
     * 节点级结果（按执行顺序）
     */
    private final List<NodeRunState> nodeStates;
    /**
     * 数据读取总行数
     */
    private final long rowsRead;
    /**
     * 数据写入总行数
     */
    private final long rowsWritten;
}

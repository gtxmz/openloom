package com.openloom.core.service.impl.task;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import com.openloom.core.domain.dataflow.SysDataFlowRunResultDTO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 定时任务的数据流失败传播：运行结果 FAILED/CANCELED 必须转为异常，使任务日志与数据流记录口径一致。
 *
 * @since 0.0.1
 */
class TaskServiceDataFlowFailureTest {

    /**
     * 构造运行结果
     *
     * @param status       状态
     * @param runId        运行记录
     * @param errorMessage 错误信息
     * @param failNodeId   失败节点
     * @return 运行结果
     */
    private static SysDataFlowRunResultDTO result(DfRunStatusEnum status, Long runId, String errorMessage,
                                                  String failNodeId) {
        var dto = new SysDataFlowRunResultDTO();
        dto.setStatus(status);
        dto.setRunId(runId);
        dto.setErrorMessage(errorMessage);
        dto.setFailNodeId(failNodeId);
        return dto;
    }

    @Test
    void failedThrowsWithMessageNodeAndRunId() {
        var dto = result(DfRunStatusEnum.FAILED, 7L,
                "You have an error in your SQL syntax near 'describe'", "node-2");
        var error = assertThrows(BusinessException.class, () -> TaskService.assertDataFlowRunSucceeded(dto));
        assertEquals("数据处理流执行失败：You have an error in your SQL syntax near 'describe'"
                + "（节点：node-2，运行记录：7）", error.getMessage());
    }

    @Test
    void failedWithoutDetailShowsPlaceholder() {
        var dto = result(DfRunStatusEnum.FAILED, 8L, null, " ");
        var error = assertThrows(BusinessException.class, () -> TaskService.assertDataFlowRunSucceeded(dto));
        assertEquals("数据处理流执行失败：-（节点：-，运行记录：8）", error.getMessage());
    }

    @Test
    void canceledThrowsWithRunId() {
        var dto = result(DfRunStatusEnum.CANCELED, 9L, null, null);
        var error = assertThrows(BusinessException.class, () -> TaskService.assertDataFlowRunSucceeded(dto));
        assertEquals("数据处理流执行被取消（运行记录：9）", error.getMessage());
    }

    @Test
    void successDoesNotThrow() {
        assertDoesNotThrow(() -> TaskService.assertDataFlowRunSucceeded(
                result(DfRunStatusEnum.SUCCESS, 1L, null, null)));
    }

    @Test
    void nullResultOrStatusDoesNotThrow() {
        assertDoesNotThrow(() -> TaskService.assertDataFlowRunSucceeded(null));
        assertDoesNotThrow(() -> TaskService.assertDataFlowRunSucceeded(new SysDataFlowRunResultDTO()));
    }
}

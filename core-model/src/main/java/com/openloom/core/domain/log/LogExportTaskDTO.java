package com.openloom.core.domain.log;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 进程日志导出任务快照/出参（缓存进度与历史共用）
 */
@Data
public class LogExportTaskDTO implements Serializable {
    private Long taskId;
    private Long userId;
    private String userName;
    private String account;
    private String mode;
    private String dateFrom;
    private String dateTo;
    private LogExportTaskStatus status;
    private LogExportStage stage;
    private Long processedBytes;
    private Long totalBytes;
    private Long processedLines;
    private Integer nodeCount;
    private Integer emptyNodeCount;
    private String nodeIds;
    private String fileName;
    private Long fileSize;
    private Integer percent;
    private Boolean expired;
    private String error;
    private LocalDateTime createTime;
    private LocalDateTime finishTime;
    private LocalDateTime expireTime;

    /**
     * 由持久化实体转换
     *
     * @param row 任务行
     * @return 任务快照
     */
    public static LogExportTaskDTO from(SysLogExportTaskEntity row) {
        var dto = new LogExportTaskDTO();
        dto.setTaskId(row.getId());
        dto.setUserId(row.getUserId());
        dto.setUserName(row.getUserName());
        dto.setAccount(row.getAccount());
        dto.setMode(row.getMode());
        dto.setDateFrom(row.getDateFrom());
        dto.setDateTo(row.getDateTo());
        dto.setStatus(row.getStatus());
        dto.setStage(row.getStage());
        dto.setProcessedBytes(nvl(row.getProcessedBytes()));
        dto.setTotalBytes(nvl(row.getTotalBytes()));
        dto.setProcessedLines(nvl(row.getProcessedLines()));
        dto.setNodeCount(row.getNodeCount());
        dto.setEmptyNodeCount(row.getEmptyNodeCount());
        dto.setNodeIds(row.getNodeIds());
        dto.setFileName(row.getFileName());
        dto.setFileSize(row.getFileSize());
        dto.setError(row.getError());
        dto.setCreateTime(row.getCreateTime());
        dto.setFinishTime(row.getFinishTime());
        dto.setExpireTime(row.getExpireTime());
        dto.setPercent(computePercent(dto.getStatus(), dto.getStage(), dto.getProcessedBytes(), dto.getTotalBytes()));
        dto.setExpired(row.getExpireTime() != null && LocalDateTime.now().isAfter(row.getExpireTime()));
        return dto;
    }

    /**
     * 计算单调进度百分比
     *
     * @param status         状态
     * @param stage          阶段
     * @param processedBytes 已处理字节
     * @param totalBytes     总字节
     * @return 进度百分比（0-100）
     */
    public static int computePercent(LogExportTaskStatus status, LogExportStage stage,
                                     long processedBytes, long totalBytes) {
        if (status == LogExportTaskStatus.DONE) {
            return 100;
        }
        if (status == LogExportTaskStatus.FAILED) {
            return 0;
        }
        if (stage == LogExportStage.SAVING) {
            return 95;
        }
        if (stage != LogExportStage.MERGING || totalBytes <= 0) {
            return 0;
        }
        return (int) Math.min(94L, processedBytes * 100L / totalBytes);
    }

    private static long nvl(Long value) {
        return value == null ? 0L : value;
    }
}

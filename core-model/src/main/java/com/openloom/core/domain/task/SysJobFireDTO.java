package com.openloom.core.domain.task;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 任务触发协调记录（计划 vs 实际）
 */
@Data
public class SysJobFireDTO {
    /**
     * 记录ID
     */
    private Long id;
    /**
     * 任务标识
     */
    private String jobKey;
    /**
     * 用户任务ID（内置任务为空）
     */
    private Long taskId;
    /**
     * 计划触发时刻
     */
    private LocalDateTime fireTime;
    /**
     * 执行范围标识
     */
    private String nodeScope;
    /**
     * 调度语义
     */
    private String scheduleMode;
    /**
     * 触发来源
     */
    private String triggerType;
    /**
     * 执行状态
     */
    private String status;
    /**
     * 认领节点ID
     */
    private String nodeId;
    /**
     * 已尝试次数
     */
    private Integer attempts;
    /**
     * 最大尝试次数
     */
    private Integer maxAttempts;
    /**
     * 下次重试时间
     */
    private LocalDateTime nextRetryTime;
    /**
     * 完成时间
     */
    private LocalDateTime finishTime;
    /**
     * 失败原因
     */
    private String error;
    /**
     * 结果引用（任务日志ID）
     */
    private Long resultRef;
}

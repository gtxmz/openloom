package com.openloom.core.domain.monitor;

import lombok.Data;

import java.math.BigDecimal;

/**
 * leader 透明转发指标快照（入口节点视角，随系统监控明细落库）
 */
@Data
public class MonitorForwardDTO {
    /**
     * 转发尝试总数（重试按每次尝试累计）
     */
    private long total;
    /**
     * 成功次数
     */
    private long success;
    /**
     * 失败次数
     */
    private long failed;
    /**
     * 失败率（%）
     */
    private BigDecimal failureRate;
    /**
     * 触发重试次数
     */
    private long retried;
    /**
     * 平均转发时延（毫秒）
     */
    private BigDecimal avgLatencyMs;
    /**
     * 最大转发时延（毫秒）
     */
    private long maxLatencyMs;
    /**
     * 平均跳数
     */
    private BigDecimal avgHops;
}

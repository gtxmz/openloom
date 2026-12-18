package com.openloom.core.domain.monitor;

import lombok.Data;
import com.openloom.common.annotation.JsonField;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 系统监控历史曲线点（服务端按桶聚合后的标量指标）
 */
@Data
public class MonitorSeriesPointDTO {
    /**
     * 采样时间（桶内首条时间）
     */
    @JsonField(format = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime time;
    /**
     * 采样时间戳（毫秒），便于前端趋势图横轴
     */
    private Long timeMillis;
    /**
     * 整机CPU使用率（%）
     */
    private BigDecimal cpuUsage;
    /**
     * 物理内存使用率（%）
     */
    private BigDecimal memUsage;
    /**
     * 全部物理磁盘聚合使用率（%）
     */
    private BigDecimal diskUsage;
    /**
     * JVM堆已用（bytes）
     */
    private BigDecimal heapUsed;
    /**
     * JVM非堆已用（bytes）
     */
    private BigDecimal nonHeapUsed;
    /**
     * 元空间已用（bytes）
     */
    private BigDecimal metaspaceUsed;
    /**
     * 全部收集器累计GC次数（取桶内最后一条）
     */
    private BigDecimal gcCount;
    /**
     * 全部收集器累计GC耗时（毫秒，取桶内最后一条）
     */
    private BigDecimal gcTime;
    /**
     * 老年代/Full收集器累计GC次数（取桶内最后一条）
     */
    private BigDecimal oldGcCount;
    /**
     * 老年代/Full收集器累计GC耗时（毫秒，取桶内最后一条）
     */
    private BigDecimal oldGcTime;
}

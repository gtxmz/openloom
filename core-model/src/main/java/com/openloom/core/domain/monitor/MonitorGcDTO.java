package com.openloom.core.domain.monitor;

import lombok.Data;

import java.math.BigDecimal;

/**
 * GC收集器明细
 */
@Data
public class MonitorGcDTO {
    /**
     * 收集器名称（如 G1 Young Generation、G1 Old Generation）
     */
    private String name;
    /**
     * 累计GC次数（-1表示不支持统计，落库为null）
     */
    private BigDecimal count;
    /**
     * 累计GC耗时（毫秒，-1表示不支持统计，落库为null）
     */
    private BigDecimal time;
    /**
     * 是否老年代/Full收集器（G1 Old、PS MarkSweep、CMS、分代ZGC Old 等）
     */
    private Boolean old;
}

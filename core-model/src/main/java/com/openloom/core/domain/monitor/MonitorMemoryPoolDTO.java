package com.openloom.core.domain.monitor;

import lombok.Data;

import java.math.BigDecimal;

/**
 * JVM内存池明细
 */
@Data
public class MonitorMemoryPoolDTO {
    /**
     * 内存池名称（如 G1 Eden Space、Metaspace、Compressed Class Space、Code Cache）
     */
    private String name;
    /**
     * 所属区域：HEAP 或 NON_HEAP
     */
    private String type;
    /**
     * 已用（bytes）
     */
    private BigDecimal used;
    /**
     * 已提交（bytes）
     */
    private BigDecimal committed;
    /**
     * 上限（bytes，-1表示不限）
     */
    private BigDecimal max;
}

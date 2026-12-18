package com.openloom.core.domain.monitor;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 磁盘挂载点明细
 */
@Data
public class MonitorDiskDTO {
    /**
     * 挂载点/盘符（如 /、/data、C:\）
     */
    private String name;
    /**
     * 卷标
     */
    private String label;
    /**
     * 文件系统类型（如 ext4、NTFS）
     */
    private String type;
    /**
     * 总容量（bytes）
     */
    private BigDecimal total;
    /**
     * 已用（bytes）
     */
    private BigDecimal used;
    /**
     * 使用率（%）
     */
    private BigDecimal usage;
    /**
     * 该挂载点数据的采集时刻
     */
    private LocalDateTime time;
}

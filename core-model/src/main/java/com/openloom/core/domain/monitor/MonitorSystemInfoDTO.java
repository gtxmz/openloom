package com.openloom.core.domain.monitor;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 系统静态信息（机器级，不随采样变化）
 */
@Data
public class MonitorSystemInfoDTO {
    /**
     * 操作系统名称
     */
    private String osName;
    /**
     * 操作系统版本
     */
    private String osVersion;
    /**
     * CPU架构
     */
    private String osArch;
    /**
     * 机器名
     */
    private String hostName;
    /**
     * 节点IP（多网卡逗号分隔）
     */
    private String ip;
    /**
     * 逻辑核数
     */
    private Integer cpuCores;
    /**
     * 物理内存总量（bytes）
     */
    private BigDecimal totalMemory;
    /**
     * 交换区总量（bytes）
     */
    private BigDecimal totalSwap;
    /**
     * 系统启动时间（epoch毫秒）
     */
    private Long bootTime;
    /**
     * 系统已运行时长（毫秒）
     */
    private Long uptime;
}

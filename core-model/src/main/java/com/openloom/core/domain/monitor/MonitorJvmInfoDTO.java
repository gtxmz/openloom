package com.openloom.core.domain.monitor;

import lombok.Data;

import java.math.BigDecimal;

/**
 * JVM静态信息（不采集启动参数原文，避免泄露凭据）
 */
@Data
public class MonitorJvmInfoDTO {
    /**
     * Java版本
     */
    private String javaVersion;
    /**
     * Java厂商
     */
    private String javaVendor;
    /**
     * JVM名称
     */
    private String jvmName;
    /**
     * JVM版本
     */
    private String jvmVersion;
    /**
     * JVM启动时间（epoch毫秒）
     */
    private Long startTime;
    /**
     * 直接缓冲已用（bytes）
     */
    private BigDecimal directBufferUsed;
    /**
     * 直接缓冲总容量（bytes）
     */
    private BigDecimal directBufferCapacity;
    /**
     * 映射缓冲已用（bytes）
     */
    private BigDecimal mappedBufferUsed;
    /**
     * 映射缓冲总容量（bytes）
     */
    private BigDecimal mappedBufferCapacity;
}

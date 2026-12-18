package com.openloom.core.domain.log;

import lombok.Data;

import java.time.LocalDate;

/**
 * 日志正文文件的占用统计
 */
@Data
public class LogPayloadStorageDTO {
    /**
     * 日志类型：access（访问日志）、op（操作日志）、req（请求外部接口日志）
     */
    private String type;
    /**
     * 占用的总字节数
     */
    private Long bytes;
    /**
     * 格式化后的占用，形如 12.3MB
     */
    private String size;
    /**
     * 正文文件数
     */
    private Long files;
    /**
     * 该类日志的保留天数，null 或非正数表示不自动清理
     */
    private Integer keepDays;
    /**
     * 最早的文件日期，没有文件时为 null
     */
    private LocalDate oldest;
}

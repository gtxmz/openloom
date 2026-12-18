package com.openloom.core.domain.log;

import lombok.Data;

import java.io.Serializable;

/**
 * 进程日志导出运行信息
 */
@Data
public class LogExportInfoDTO implements Serializable {
    /**
     * 是否为集群模式
     */
    private Boolean clusterMode;
    /**
     * 当前日期（yyyy-MM-dd，Asia/Shanghai）
     */
    private String today;
    /**
     * 最大可选日期跨度（天）
     */
    private Integer maxRangeDays;
    /**
     * 结果保留小时数
     */
    private Integer keepHours;
}

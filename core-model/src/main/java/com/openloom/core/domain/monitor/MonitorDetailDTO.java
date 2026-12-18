package com.openloom.core.domain.monitor;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 系统监控明细（随快照返回，也随采样落库到 detail 列）
 * 维度随机器变化的列表型指标放在这里，需要筛选/排序/画折线的标量指标走快照字段。
 */
@Data
public class MonitorDetailDTO {
    /**
     * 每个逻辑核的CPU使用率（%）
     */
    private List<BigDecimal> cpuCores;
    /**
     * JVM内存池明细（堆各代、元空间、压缩类空间、代码缓存等）
     */
    private List<MonitorMemoryPoolDTO> memoryPools;
    /**
     * GC收集器明细
     */
    private List<MonitorGcDTO> gcs;
    /**
     * 各磁盘挂载点明细
     */
    private List<MonitorDiskDTO> disks;
    /**
     * 系统静态信息
     */
    private MonitorSystemInfoDTO system;
    /**
     * JVM静态信息
     */
    private MonitorJvmInfoDTO jvm;
    /**
     * 磁盘明细的采集时刻（磁盘降频采集，可能早于快照时间）
     */
    private LocalDateTime diskTime;
    /**
     * leader 透明转发指标（失败率、时延、跳数）；未发生转发时为 null
     */
    private MonitorForwardDTO forward;
}

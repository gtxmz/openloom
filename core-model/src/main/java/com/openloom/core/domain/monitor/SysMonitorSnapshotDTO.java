package com.openloom.core.domain.monitor;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 系统监控实时快照（本节点最新一次采样的完整指标）
 */
@Data
public class SysMonitorSnapshotDTO {
    /**
     * 采集节点ID
     */
    private Integer nodeId;
    /**
     * 集群节点标识（注册表 sys_node.nodeId；单机或未注册时为null）
     */
    private String nodeKey;
    /**
     * 节点IP（多网卡逗号分隔）
     */
    private String nodeIp;
    /**
     * 机器名
     */
    private String hostName;
    /**
     * 采样时间
     */
    private LocalDateTime time;
    /**
     * 采样时间戳（毫秒），便于前端计算数据新鲜度与趋势图横轴
     */
    private Long timeMillis;
    /**
     * 整机CPU使用率（%）
     */
    private BigDecimal cpuUsage;
    /**
     * 逻辑核数
     */
    private Integer cpuCores;
    /**
     * 1分钟负载（Windows或不可用时为null）
     */
    private BigDecimal loadAvg;
    /**
     * 物理内存总量（bytes）
     */
    private BigDecimal memTotal;
    /**
     * 物理内存已用（bytes）
     */
    private BigDecimal memUsed;
    /**
     * 物理内存使用率（%）
     */
    private BigDecimal memUsage;
    /**
     * 交换区总量（bytes）
     */
    private BigDecimal swapTotal;
    /**
     * 交换区已用（bytes）
     */
    private BigDecimal swapUsed;
    /**
     * 全部物理磁盘聚合总容量（bytes）
     */
    private BigDecimal diskTotal;
    /**
     * 全部物理磁盘聚合已用（bytes）
     */
    private BigDecimal diskUsed;
    /**
     * 全部物理磁盘聚合使用率（%）
     */
    private BigDecimal diskUsage;
    /**
     * 本进程CPU使用率（%，已按逻辑核数归一到0~100）
     */
    private BigDecimal procCpu;
    /**
     * 本进程常驻内存（bytes）
     */
    private BigDecimal procRss;
    /**
     * 本进程PID
     */
    private Long pid;
    /**
     * 本进程启动时间
     */
    private LocalDateTime procStartTime;
    /**
     * JVM堆已用（bytes）
     */
    private BigDecimal heapUsed;
    /**
     * JVM堆上限（bytes）
     */
    private BigDecimal heapMax;
    /**
     * JVM堆已提交（bytes）
     */
    private BigDecimal heapCommitted;
    /**
     * JVM非堆已用（bytes）
     */
    private BigDecimal nonHeapUsed;
    /**
     * 元空间已用（bytes）
     */
    private BigDecimal metaspaceUsed;
    /**
     * 元空间上限（bytes，-1表示不限）
     */
    private BigDecimal metaspaceMax;
    /**
     * 全部收集器累计GC次数
     */
    private BigDecimal gcCount;
    /**
     * 全部收集器累计GC耗时（毫秒）
     */
    private BigDecimal gcTime;
    /**
     * 老年代/Full收集器累计GC次数
     */
    private BigDecimal oldGcCount;
    /**
     * 老年代/Full收集器累计GC耗时（毫秒）
     */
    private BigDecimal oldGcTime;
    /**
     * JVM当前线程数
     */
    private Integer threadCount;
    /**
     * JVM线程数峰值
     */
    private Integer threadPeak;
    /**
     * JVM已加载类数
     */
    private Integer classLoaded;
    /**
     * JVM运行时长（毫秒）
     */
    private BigDecimal jvmUptime;
    /**
     * 明细：每核CPU、内存池、GC收集器、磁盘挂载点、系统/JVM静态信息
     */
    private MonitorDetailDTO detail;
}

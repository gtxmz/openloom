package com.openloom.core.domain.monitor;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.monitor.proxy.SysMonitorSampleEntityProxy;
import lombok.Data;
import lombok.experimental.FieldNameConstants;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import com.openloom.core.kernel.base.Entity;

/**
 * 系统监控采样（每节点每分钟一行，落在日志数据源，不做租户隔离）
 * 不继承 Entity：定时任务没有请求上下文，继承基类会触发租户/审计字段填充导致写失败；
 * 也因此主键不会被拦截器自动补齐，入库前必须手工 setId(IdUtils.getId())。
 */
@Data
@Table(value = "sys_monitor_sample", comment = "系统监控采样（每节点每分钟一行）")
@TableIndex(name = "idx_log_monitor_node_time", fields = {"nodeId", "time"}, comment = "按节点+时间查历史")
@TableIndex(name = "idx_log_monitor_time", fields = {"time"}, comment = "过期清理按时间删除")
@EasyAlias("monitorSample")
@EntityFileProxy
@FieldNameConstants
public class SysMonitorSampleEntity implements ProxyEntityAvailable<SysMonitorSampleEntity, SysMonitorSampleEntityProxy> {
    /**
     * 表的主键，雪花id
     */
    @Column(primaryKey = true)
    @TableColumn(kind = DynamicColumnKind.ID, comment = "主键ID")
    private Long id;
    /**
     * 采集节点ID（雪花workerId，节点重启可能变化，仅作筛选键）
     */
    @Column(comment = "采集节点ID")
    @TableColumn(kind = DynamicColumnKind.INT, comment = "采集节点ID")
    private Integer nodeId;
    /**
     * 节点IP（多网卡逗号分隔）
     */
    @Column(comment = "节点IP")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 255, comment = "节点IP")
    private String nodeIp;
    /**
     * 机器名
     */
    @Column(comment = "机器名")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "机器名")
    private String hostName;
    /**
     * 采样时间
     */
    @Column(comment = "采样时间", nullable = false)
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "采样时间")
    private LocalDateTime time;
    /**
     * 整机CPU使用率（%）
     */
    @Column(comment = "整机CPU使用率（%）")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 5, scale = 2, comment = "整机CPU使用率（%）")
    private BigDecimal cpuUsage;
    /**
     * 逻辑核数
     */
    @Column(comment = "逻辑核数")
    @TableColumn(kind = DynamicColumnKind.INT, comment = "逻辑核数")
    private Integer cpuCores;
    /**
     * 1分钟负载（Windows或不可用时为null）
     */
    @Column(comment = "1分钟负载")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 10, scale = 2, comment = "1分钟负载")
    private BigDecimal loadAvg;
    /**
     * 物理内存总量（bytes）
     */
    @Column(comment = "物理内存总量（bytes）")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0, comment = "物理内存总量（bytes）")
    private BigDecimal memTotal;
    /**
     * 物理内存已用（bytes）
     */
    @Column(comment = "物理内存已用（bytes）")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0, comment = "物理内存已用（bytes）")
    private BigDecimal memUsed;
    /**
     * 物理内存使用率（%）
     */
    @Column(comment = "物理内存使用率（%）")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 5, scale = 2, comment = "物理内存使用率（%）")
    private BigDecimal memUsage;
    /**
     * 交换区总量（bytes）
     */
    @Column(comment = "交换区总量（bytes）")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0, comment = "交换区总量（bytes）")
    private BigDecimal swapTotal;
    /**
     * 交换区已用（bytes）
     */
    @Column(comment = "交换区已用（bytes）")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0, comment = "交换区已用（bytes）")
    private BigDecimal swapUsed;
    /**
     * 全部物理磁盘聚合总容量（bytes）
     */
    @Column(comment = "全部物理磁盘聚合总容量（bytes）")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0, comment = "全部物理磁盘聚合总容量（bytes）")
    private BigDecimal diskTotal;
    /**
     * 全部物理磁盘聚合已用（bytes）
     */
    @Column(comment = "全部物理磁盘聚合已用（bytes）")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0, comment = "全部物理磁盘聚合已用（bytes）")
    private BigDecimal diskUsed;
    /**
     * 全部物理磁盘聚合使用率（%）
     */
    @Column(comment = "全部物理磁盘聚合使用率（%）")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 5, scale = 2, comment = "全部物理磁盘聚合使用率（%）")
    private BigDecimal diskUsage;
    /**
     * 本进程CPU使用率（%，已按逻辑核数归一到0~100）
     */
    @Column(comment = "本进程CPU使用率（%）")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 5, scale = 2, comment = "本进程CPU使用率（%）")
    private BigDecimal procCpu;
    /**
     * 本进程常驻内存（bytes）
     */
    @Column(comment = "本进程常驻内存（bytes）")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0, comment = "本进程常驻内存（bytes）")
    private BigDecimal procRss;
    /**
     * JVM堆已用（bytes）
     */
    @Column(comment = "JVM堆已用（bytes）")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0, comment = "JVM堆已用（bytes）")
    private BigDecimal heapUsed;
    /**
     * JVM堆上限（bytes）
     */
    @Column(comment = "JVM堆上限（bytes）")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0, comment = "JVM堆上限（bytes）")
    private BigDecimal heapMax;
    /**
     * JVM堆已提交（bytes）
     */
    @Column(comment = "JVM堆已提交（bytes）")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0, comment = "JVM堆已提交（bytes）")
    private BigDecimal heapCommitted;
    /**
     * JVM非堆已用（bytes）
     */
    @Column(comment = "JVM非堆已用（bytes）")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0, comment = "JVM非堆已用（bytes）")
    private BigDecimal nonHeapUsed;
    /**
     * 元空间已用（bytes）
     */
    @Column(comment = "元空间已用（bytes）")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0, comment = "元空间已用（bytes）")
    private BigDecimal metaspaceUsed;
    /**
     * 元空间上限（bytes，-1表示不限）
     */
    @Column(comment = "元空间上限（bytes）")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0, comment = "元空间上限（bytes）")
    private BigDecimal metaspaceMax;
    /**
     * 全部收集器累计GC次数
     */
    @Column(comment = "全部收集器累计GC次数")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0, comment = "全部收集器累计GC次数")
    private BigDecimal gcCount;
    /**
     * 全部收集器累计GC耗时（毫秒）
     */
    @Column(comment = "全部收集器累计GC耗时（毫秒）")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0, comment = "全部收集器累计GC耗时（毫秒）")
    private BigDecimal gcTime;
    /**
     * 老年代/Full收集器累计GC次数
     */
    @Column(comment = "老年代/Full收集器累计GC次数")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0, comment = "老年代/Full收集器累计GC次数")
    private BigDecimal oldGcCount;
    /**
     * 老年代/Full收集器累计GC耗时（毫秒）
     */
    @Column(comment = "老年代/Full收集器累计GC耗时（毫秒）")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0, comment = "老年代/Full收集器累计GC耗时（毫秒）")
    private BigDecimal oldGcTime;
    /**
     * JVM当前线程数
     */
    @Column(comment = "JVM当前线程数")
    @TableColumn(kind = DynamicColumnKind.INT, comment = "JVM当前线程数")
    private Integer threadCount;
    /**
     * JVM线程数峰值
     */
    @Column(comment = "JVM线程数峰值")
    @TableColumn(kind = DynamicColumnKind.INT, comment = "JVM线程数峰值")
    private Integer threadPeak;
    /**
     * JVM已加载类数
     */
    @Column(comment = "JVM已加载类数")
    @TableColumn(kind = DynamicColumnKind.INT, comment = "JVM已加载类数")
    private Integer classLoaded;
    /**
     * JVM运行时长（毫秒）
     */
    @Column(comment = "JVM运行时长（毫秒）")
    @TableColumn(kind = DynamicColumnKind.DECIMAL, length = 20, scale = 0, comment = "JVM运行时长（毫秒）")
    private BigDecimal jvmUptime;
    /**
     * JSON扩展明细：每核CPU、内存池、GC收集器、磁盘挂载点、系统/JVM静态信息
     */
    @Column(comment = "JSON扩展明细")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20000, comment = "JSON扩展明细")
    private String detail;
}

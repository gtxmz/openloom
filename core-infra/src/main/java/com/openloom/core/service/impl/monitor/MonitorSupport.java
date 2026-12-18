package com.openloom.core.service.impl.monitor;

import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.monitor.MonitorDetailDTO;
import com.openloom.core.domain.monitor.MonitorDiskDTO;
import com.openloom.core.domain.monitor.MonitorGcDTO;
import com.openloom.core.domain.monitor.MonitorJvmInfoDTO;
import com.openloom.core.domain.monitor.MonitorMemoryPoolDTO;
import com.openloom.core.domain.monitor.MonitorSystemInfoDTO;
import com.openloom.core.domain.monitor.SysMonitorSnapshotDTO;
import com.openloom.core.utils.IpUtils;
import lombok.extern.slf4j.XSlf4j;
import oshi.ffm.SystemInfo;
import oshi.hardware.CentralProcessor;
import oshi.hardware.GlobalMemory;
import oshi.hardware.VirtualMemory;
import oshi.software.os.OSFileStore;
import oshi.software.os.OSProcess;
import oshi.software.os.OperatingSystem;

import java.lang.management.BufferPoolMXBean;
import java.lang.management.ClassLoadingMXBean;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryUsage;
import java.lang.management.RuntimeMXBean;
import java.lang.management.ThreadMXBean;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 系统监控采集工具类
 * <p>
 * 采集分两类节奏：
 * <ul>
 *     <li>轻量指标（CPU、内存、Swap、JVM、GC、进程）：每次调用即时采集，成本毫秒级；
 *     {@code force=false} 时受 5 秒最小间隔与 tryLock 约束，并发请求共享同一帧，不排队。</li>
 *     <li>磁盘：{@code FileStore#getTotalSpace()} 在断开的网络盘、空光驱、慢盘上可能阻塞数十秒且不响应中断，
 *     因此独立线程单飞异步采集，任何调用方都不等待它，卡住期间只丢帧、不累积线程。</li>
 * </ul>
 * 无人访问时本类不做任何后台动作，只由分钟调度任务和页面请求触发。
 */
@XSlf4j
public final class MonitorSupport {
    /**
     * 请求路径的最小采样间隔（毫秒），间隔内的请求直接复用上一帧
     */
    private static final long MIN_INTERVAL_MS = 5000L;
    /**
     * 首帧CPU差分采样的阻塞时长（毫秒），差分需要两个时间点的tick快照
     */
    private static final long FIRST_SAMPLE_MS = 500L;
    /**
     * 磁盘采集线程名
     */
    private static final String DISK_THREAD_NAME = "openloom-monitor-disk";

    /**
     * 采样重入锁：拿到锁的线程负责实际采集，其余线程直接回上一帧
     */
    private static final ReentrantLock SAMPLE_LOCK = new ReentrantLock();
    /**
     * 磁盘采集执行权：同一时刻最多一个磁盘采集线程在跑
     */
    private static final AtomicBoolean DISK_RUNNING = new AtomicBoolean(false);
    /**
     * 磁盘采集专用单线程执行器（平台线程，daemon）
     */
    private static final ExecutorService DISK_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, DISK_THREAD_NAME);
        thread.setDaemon(true);
        return thread;
    });

    private static volatile SystemInfo oshiInstance;
    private static volatile long[] prevSystemTicks;
    private static volatile long[][] prevProcessorTicks;
    private static volatile OSProcess prevProcess;
    private static volatile SysMonitorSnapshotDTO lastSample;
    private static volatile long lastSampleAt;
    private static volatile DiskSnapshot lastDisk;
    private static volatile MonitorSystemInfoDTO systemInfoCache;
    private static volatile MonitorJvmInfoDTO jvmInfoCache;

    private MonitorSupport() {
    }

    /**
     * 磁盘快照（降频采集，可能早于快照时间）
     *
     * @param total  全部挂载点聚合总容量（bytes）
     * @param used   全部挂载点聚合已用（bytes）
     * @param usage  聚合使用率（%）
     * @param disks  各挂载点明细
     * @param time   采集时刻
     */
    public record DiskSnapshot(BigDecimal total, BigDecimal used, BigDecimal usage, List<MonitorDiskDTO> disks,
                               LocalDateTime time) {
    }

    /**
     * 采集轻量指标（CPU/内存/JVM/GC/进程），磁盘部分填入最近一次磁盘快照
     *
     * @param force true=定时任务强制采样；false=请求路径，距上次采样不足5秒或拿不到锁时直接返回上一帧
     * @return 快照副本；首次采样拿不到锁时可能为 null
     */
    public static SysMonitorSnapshotDTO sample(boolean force) {
        SysMonitorSnapshotDTO cached = lastSample;
        if (!force && isFresh(cached)) {
            return copyOf(cached);
        }
        if (!SAMPLE_LOCK.tryLock()) {
            return cached == null ? null : copyOf(cached);
        }
        try {
            cached = lastSample;
            if (!force && isFresh(cached)) {
                return copyOf(cached);
            }
            SysMonitorSnapshotDTO dto = collectLight();
            lastSample = dto;
            lastSampleAt = System.currentTimeMillis();
            return copyOf(dto);
        } catch (Throwable e) {
            log.warn("==> 系统监控采样失败", e);
            return cached == null ? null : copyOf(cached);
        } finally {
            SAMPLE_LOCK.unlock();
        }
    }

    /**
     * 异步刷新磁盘快照：已有一次刷新在执行则直接返回（单飞，不排队）
     * <p>
     * 刻意不做主动超时：{@code FileStore} 的原生阻塞不响应中断，超时取消只会让卡死的采集线程变成孤儿并每分钟新增一个；
     * 保持单飞，卡住期间后续轮次直接跳过磁盘刷新，页面显示「磁盘数据陈旧」，CPU/JVM 数据不受影响。
     */
    public static void refreshDiskAsync() {
        if (!DISK_RUNNING.compareAndSet(false, true)) {
            return;
        }
        DISK_EXECUTOR.execute(() -> {
            try {
                DiskSnapshot snapshot = collectDisk();
                if (snapshot != null) {
                    lastDisk = snapshot;
                }
            } catch (Throwable e) {
                log.warn("==> 系统监控磁盘采集失败，沿用上次磁盘快照", e);
            } finally {
                DISK_RUNNING.set(false);
            }
        });
    }

    /**
     * 当前磁盘快照
     *
     * @return 最近一次成功的磁盘快照，可能为 null 或较旧
     */
    public static DiskSnapshot latestDisk() {
        return lastDisk;
    }

    /**
     * 清空内部样本（测试/故障自愈），下次采样会重新建立CPU差分基线
     */
    public static void reset() {
        SAMPLE_LOCK.lock();
        try {
            prevSystemTicks = null;
            prevProcessorTicks = null;
            prevProcess = null;
            lastSample = null;
            lastSampleAt = 0L;
            lastDisk = null;
            systemInfoCache = null;
            jvmInfoCache = null;
        } finally {
            SAMPLE_LOCK.unlock();
        }
    }

    private static boolean isFresh(SysMonitorSnapshotDTO cached) {
        return cached != null && System.currentTimeMillis() - lastSampleAt < MIN_INTERVAL_MS;
    }

    private static SysMonitorSnapshotDTO collectLight() {
        SystemInfo si = oshi();
        OperatingSystem os = si.getOperatingSystem();
        MonitorDetailDTO detail = new MonitorDetailDTO();
        SysMonitorSnapshotDTO dto = new SysMonitorSnapshotDTO();

        collectCpu(si.getHardware().getProcessor(), dto, detail);
        collectMemory(si.getHardware().getMemory(), dto);
        collectProcess(os, dto);
        collectDisk(dto, detail);
        collectJvm(dto, detail);
        detail.setSystem(systemStaticInfo());
        detail.setForward(ForwardMetrics.snapshot());

        dto.setDetail(detail);
        dto.setTime(LocalDateTime.now());
        dto.setTimeMillis(System.currentTimeMillis());
        return dto;
    }

    private static void collectCpu(CentralProcessor cpu, SysMonitorSnapshotDTO dto, MonitorDetailDTO detail) {
        try {
            dto.setCpuCores(cpu.getLogicalProcessorCount());
            double systemLoad;
            double[] perCore;
            if (prevSystemTicks == null || prevProcessorTicks == null) {
                long[] oldSystem = cpu.getSystemCpuLoadTicks();
                long[][] oldProcessor = cpu.getProcessorCpuLoadTicks();
                sleep(FIRST_SAMPLE_MS);
                long[] newSystem = cpu.getSystemCpuLoadTicks();
                long[][] newProcessor = cpu.getProcessorCpuLoadTicks();
                systemLoad = cpu.getSystemCpuLoadBetweenTicks(oldSystem, newSystem);
                perCore = cpu.getProcessorCpuLoadBetweenTicks(oldProcessor, newProcessor);
                prevSystemTicks = newSystem;
                prevProcessorTicks = newProcessor;
            } else {
                long[] currentSystem = cpu.getSystemCpuLoadTicks();
                long[][] currentProcessor = cpu.getProcessorCpuLoadTicks();
                systemLoad = cpu.getSystemCpuLoadBetweenTicks(prevSystemTicks, currentSystem);
                perCore = cpu.getProcessorCpuLoadBetweenTicks(prevProcessorTicks, currentProcessor);
                prevSystemTicks = currentSystem;
                prevProcessorTicks = currentProcessor;
            }
            dto.setCpuUsage(pct(systemLoad));
            List<BigDecimal> cores = new ArrayList<>(perCore.length);
            for (double load : perCore) {
                cores.add(pct(load));
            }
            detail.setCpuCores(cores);

            // OSHI契约：返回长度恰为nelem的数组（非法nelem直接抛IllegalArgumentException），不会返回null；
            // 指标不可用时元素为负值（Windows首帧差分未完成时也是-1），因此只需判断取值
            double[] loadAverage = cpu.getSystemLoadAverage(1);
            if (loadAverage[0] >= 0) {
                dto.setLoadAvg(BigDecimal.valueOf(loadAverage[0]).setScale(2, RoundingMode.HALF_UP));
            }
        } catch (Throwable e) {
            log.debug("采集CPU指标失败", e);
        }
    }

    private static void collectMemory(GlobalMemory memory, SysMonitorSnapshotDTO dto) {
        try {
            long total = memory.getTotal();
            long available = memory.getAvailable();
            long used = Math.max(0L, total - available);
            dto.setMemTotal(bytes(total));
            dto.setMemUsed(bytes(used));
            dto.setMemUsage(pct(total > 0 ? (double) used / total : -1));
            VirtualMemory virtual = memory.getVirtualMemory();
            dto.setSwapTotal(bytes(virtual.getSwapTotal()));
            dto.setSwapUsed(bytes(virtual.getSwapUsed()));
        } catch (Throwable e) {
            log.debug("采集内存指标失败", e);
        }
    }

    private static void collectProcess(OperatingSystem os, SysMonitorSnapshotDTO dto) {
        try {
            int pid = os.getProcessId();
            dto.setPid((long) pid);
            OSProcess process = os.getProcess(pid);
            if (process == null) {
                return;
            }
            dto.setProcRss(bytes(process.getResidentMemory()));
            long startTime = process.getStartTime();
            if (startTime > 0) {
                dto.setProcStartTime(LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(startTime),
                        java.time.ZoneId.systemDefault()));
            }
            Integer cores = dto.getCpuCores();
            double load;
            OSProcess previous = prevProcess;
            if (previous == null) {
                load = firstProcessCpuLoad();
            } else {
                load = process.getProcessCpuLoadBetweenTicks(previous) / Math.max(1, cores == null ? 1 : cores);
            }
            prevProcess = process;
            dto.setProcCpu(pct(load));
        } catch (Throwable e) {
            log.debug("采集进程指标失败", e);
        }
    }

    /**
     * 首帧进程CPU：oshi差分需要上一帧样本，改用JDK自身统计（相对整机0~1）
     *
     * @return 进程CPU占比（0~1），不可用时返回 -1
     */
    private static double firstProcessCpuLoad() {
        java.lang.management.OperatingSystemMXBean bean = ManagementFactory.getOperatingSystemMXBean();
        if (bean instanceof com.sun.management.OperatingSystemMXBean sunBean) {
            double load = sunBean.getProcessCpuLoad();
            return load < 0 ? -1 : load;
        }
        return -1;
    }

    private static void collectDisk(SysMonitorSnapshotDTO dto, MonitorDetailDTO detail) {
        DiskSnapshot snapshot = lastDisk;
        if (snapshot == null) {
            detail.setDisks(List.of());
            return;
        }
        dto.setDiskTotal(snapshot.total());
        dto.setDiskUsed(snapshot.used());
        dto.setDiskUsage(snapshot.usage());
        detail.setDisks(snapshot.disks());
        detail.setDiskTime(snapshot.time());
    }

    private static void collectJvm(SysMonitorSnapshotDTO dto, MonitorDetailDTO detail) {
        try {
            MemoryMXBean memoryBean = ManagementFactory.getMemoryMXBean();
            MemoryUsage heap = memoryBean.getHeapMemoryUsage();
            dto.setHeapUsed(bytes(heap.getUsed()));
            dto.setHeapMax(bytes(heap.getMax()));
            dto.setHeapCommitted(bytes(heap.getCommitted()));
            MemoryUsage nonHeap = memoryBean.getNonHeapMemoryUsage();
            dto.setNonHeapUsed(bytes(nonHeap.getUsed()));

            List<MonitorMemoryPoolDTO> pools = new ArrayList<>();
            for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
                MemoryUsage usage = pool.getUsage();
                if (usage == null) {
                    continue;
                }
                MonitorMemoryPoolDTO item = new MonitorMemoryPoolDTO();
                item.setName(pool.getName());
                item.setType(pool.getType().name());
                item.setUsed(bytes(usage.getUsed()));
                item.setCommitted(bytes(usage.getCommitted()));
                item.setMax(bytes(usage.getMax()));
                pools.add(item);
                if ("Metaspace".equals(pool.getName())) {
                    dto.setMetaspaceUsed(item.getUsed());
                    dto.setMetaspaceMax(item.getMax());
                }
            }
            detail.setMemoryPools(pools);

            List<MonitorGcDTO> gcs = new ArrayList<>();
            long gcCount = 0L;
            long gcTime = 0L;
            long oldCount = 0L;
            long oldTime = 0L;
            boolean hasCount = false;
            boolean hasTime = false;
            boolean hasOldCount = false;
            boolean hasOldTime = false;
            for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
                long count = gc.getCollectionCount();
                long time = gc.getCollectionTime();
                boolean old = isOldCollector(gc.getName());
                MonitorGcDTO item = new MonitorGcDTO();
                item.setName(gc.getName());
                item.setOld(old);
                item.setCount(count >= 0 ? bytes(count) : null);
                item.setTime(time >= 0 ? bytes(time) : null);
                gcs.add(item);
                if (count >= 0) {
                    gcCount += count;
                    hasCount = true;
                    if (old) {
                        oldCount += count;
                        hasOldCount = true;
                    }
                }
                if (time >= 0) {
                    gcTime += time;
                    hasTime = true;
                    if (old) {
                        oldTime += time;
                        hasOldTime = true;
                    }
                }
            }
            detail.setGcs(gcs);
            dto.setGcCount(hasCount ? bytes(gcCount) : null);
            dto.setGcTime(hasTime ? bytes(gcTime) : null);
            dto.setOldGcCount(hasOldCount ? bytes(oldCount) : null);
            dto.setOldGcTime(hasOldTime ? bytes(oldTime) : null);

            ThreadMXBean threadBean = ManagementFactory.getThreadMXBean();
            dto.setThreadCount(threadBean.getThreadCount());
            dto.setThreadPeak(threadBean.getPeakThreadCount());
            ClassLoadingMXBean classBean = ManagementFactory.getClassLoadingMXBean();
            dto.setClassLoaded(classBean.getLoadedClassCount());
            RuntimeMXBean runtimeBean = ManagementFactory.getRuntimeMXBean();
            dto.setJvmUptime(bytes(runtimeBean.getUptime()));

            detail.setJvm(jvmInfo());
        } catch (Throwable e) {
            log.debug("采集JVM指标失败", e);
        }
    }

    private static DiskSnapshot collectDisk() {
        List<MonitorDiskDTO> disks = new ArrayList<>();
        long totalSum = 0L;
        long usedSum = 0L;
        LocalDateTime now = LocalDateTime.now();
        Map<String, Boolean> visited = new LinkedHashMap<>();
        for (OSFileStore store : oshi().getOperatingSystem().getFileSystem().getFileStores()) {
            try {
                String name = store.getMount();
                if (StringUtils.isEmpty(name) || visited.put(name, Boolean.TRUE) != null) {
                    continue;
                }
                long total = store.getTotalSpace();
                if (total <= 0) {
                    continue;
                }
                long used = Math.max(0L, total - store.getUsableSpace());
                MonitorDiskDTO disk = new MonitorDiskDTO();
                disk.setName(name);
                disk.setLabel(store.getLabel());
                disk.setType(store.getType());
                disk.setTotal(bytes(total));
                disk.setUsed(bytes(used));
                disk.setUsage(pct((double) used / total));
                disk.setTime(now);
                disks.add(disk);
                totalSum += total;
                usedSum += used;
            } catch (Throwable e) {
                log.debug("采集磁盘挂载点失败，跳过该挂载点", e);
            }
        }
        if (disks.isEmpty()) {
            return null;
        }
        return new DiskSnapshot(bytes(totalSum), bytes(usedSum), pct(totalSum > 0 ? (double) usedSum / totalSum : -1),
                disks, now);
    }

    private static MonitorSystemInfoDTO systemStaticInfo() {
        MonitorSystemInfoDTO cached = systemInfoCache;
        if (cached != null) {
            return cached;
        }
        synchronized (MonitorSupport.class) {
            if (systemInfoCache == null) {
                systemInfoCache = buildSystemInfo();
            }
            return systemInfoCache;
        }
    }

    private static MonitorSystemInfoDTO buildSystemInfo() {
        MonitorSystemInfoDTO info = new MonitorSystemInfoDTO();
        try {
            info.setOsName(System.getProperty("os.name"));
            info.setOsVersion(System.getProperty("os.version"));
            info.setOsArch(System.getProperty("os.arch"));
            info.setHostName(hostName());
        } catch (Throwable e) {
            log.debug("采集系统静态信息失败", e);
        }
        try {
            OperatingSystem os = oshi().getOperatingSystem();
            info.setIp(String.join(",", IpUtils.getLocal()));
            info.setCpuCores(oshi().getHardware().getProcessor().getLogicalProcessorCount());
            info.setTotalMemory(bytes(oshi().getHardware().getMemory().getTotal()));
            info.setTotalSwap(bytes(oshi().getHardware().getMemory().getVirtualMemory().getSwapTotal()));
            info.setBootTime(os.getSystemBootTime() * 1000L);
            info.setUptime(os.getSystemUptime() * 1000L);
        } catch (Throwable e) {
            log.debug("采集系统运行信息失败", e);
        }
        return info;
    }

    /**
     * 当前机器名
     *
     * @return 机器名，取不到时为 unknown
     */
    public static String hostName() {
        String name = System.getenv("COMPUTERNAME");
        if (StringUtils.isEmpty(name)) {
            name = System.getenv("HOSTNAME");
        }
        if (!StringUtils.isEmpty(name)) {
            return name;
        }
        try {
            return oshi().getOperatingSystem().getNetworkParams().getHostName();
        } catch (Throwable e) {
            return "unknown";
        }
    }

    private static MonitorJvmInfoDTO jvmInfo() {
        MonitorJvmInfoDTO cached = jvmInfoCache;
        if (cached != null) {
            return cached;
        }
        MonitorJvmInfoDTO info = new MonitorJvmInfoDTO();
        info.setJavaVersion(System.getProperty("java.version"));
        info.setJavaVendor(System.getProperty("java.vendor"));
        RuntimeMXBean runtimeBean = ManagementFactory.getRuntimeMXBean();
        info.setJvmName(runtimeBean.getVmName());
        info.setJvmVersion(runtimeBean.getVmVersion());
        info.setStartTime(runtimeBean.getStartTime());
        for (BufferPoolMXBean pool : ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)) {
            if ("direct".equals(pool.getName())) {
                info.setDirectBufferUsed(bytes(pool.getMemoryUsed()));
                info.setDirectBufferCapacity(bytes(pool.getTotalCapacity()));
            } else if ("mapped".equals(pool.getName())) {
                info.setMappedBufferUsed(bytes(pool.getMemoryUsed()));
                info.setMappedBufferCapacity(bytes(pool.getTotalCapacity()));
            }
        }
        jvmInfoCache = info;
        return info;
    }

    private static SystemInfo oshi() {
        SystemInfo info = oshiInstance;
        if (info == null) {
            synchronized (MonitorSupport.class) {
                info = oshiInstance;
                if (info == null) {
                    info = new SystemInfo();
                    oshiInstance = info;
                }
            }
        }
        return info;
    }

    private static SysMonitorSnapshotDTO copyOf(SysMonitorSnapshotDTO src) {
        SysMonitorSnapshotDTO dto = new SysMonitorSnapshotDTO();
        dto.setNodeId(src.getNodeId());
        dto.setNodeIp(src.getNodeIp());
        dto.setHostName(src.getHostName());
        dto.setTime(src.getTime());
        dto.setTimeMillis(src.getTimeMillis());
        dto.setCpuUsage(src.getCpuUsage());
        dto.setCpuCores(src.getCpuCores());
        dto.setLoadAvg(src.getLoadAvg());
        dto.setMemTotal(src.getMemTotal());
        dto.setMemUsed(src.getMemUsed());
        dto.setMemUsage(src.getMemUsage());
        dto.setSwapTotal(src.getSwapTotal());
        dto.setSwapUsed(src.getSwapUsed());
        dto.setDiskTotal(src.getDiskTotal());
        dto.setDiskUsed(src.getDiskUsed());
        dto.setDiskUsage(src.getDiskUsage());
        dto.setProcCpu(src.getProcCpu());
        dto.setProcRss(src.getProcRss());
        dto.setPid(src.getPid());
        dto.setProcStartTime(src.getProcStartTime());
        dto.setHeapUsed(src.getHeapUsed());
        dto.setHeapMax(src.getHeapMax());
        dto.setHeapCommitted(src.getHeapCommitted());
        dto.setNonHeapUsed(src.getNonHeapUsed());
        dto.setMetaspaceUsed(src.getMetaspaceUsed());
        dto.setMetaspaceMax(src.getMetaspaceMax());
        dto.setGcCount(src.getGcCount());
        dto.setGcTime(src.getGcTime());
        dto.setOldGcCount(src.getOldGcCount());
        dto.setOldGcTime(src.getOldGcTime());
        dto.setThreadCount(src.getThreadCount());
        dto.setThreadPeak(src.getThreadPeak());
        dto.setClassLoaded(src.getClassLoaded());
        dto.setJvmUptime(src.getJvmUptime());
        dto.setDetail(src.getDetail());
        return dto;
    }

    private static BigDecimal bytes(long value) {
        return BigDecimal.valueOf(value);
    }

    /**
     * 判断收集器是否为老年代/Full收集器（Young收集器频繁通常无害，Full才说明堆或元空间有压力）
     * <p>按JVM命名规则归类：G1 Old Generation、PS MarkSweep、MarkSweep Compact、ConcurrentMarkSweep、分代ZGC Old Generation 等</p>
     *
     * @param name 收集器名称
     * @return 是否老年代/Full收集器
     */
    private static boolean isOldCollector(String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("old") || lower.contains("tenured") || lower.contains("marksweep")
                || lower.contains("mark sweep") || lower.contains("full");
    }

    /**
     * 0~1 的占比转百分比（保留2位小数）
     *
     * @param ratio 0~1 的占比，负数表示指标不可用
     * @return 百分比，不可用时为 null
     */
    private static BigDecimal pct(double ratio) {
        if (ratio < 0 || Double.isNaN(ratio) || Double.isInfinite(ratio)) {
            return null;
        }
        double value = Math.min(100d, ratio * 100d);
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

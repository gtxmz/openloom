package com.openloom.core.service.impl.monitor;

import com.openloom.core.domain.monitor.MonitorForwardDTO;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.concurrent.atomic.AtomicLong;

/**
 * leader 转发指标累计器：LeaderForwardFilter 每次转发尝试成功/失败时累加，
 * 系统监控采样时读取快照写入明细，随 sys_monitor_sample.detail 暴露失败率、时延与跳数。
 */
public final class ForwardMetrics {
    private static final AtomicLong TOTAL = new AtomicLong();
    private static final AtomicLong SUCCESS = new AtomicLong();
    private static final AtomicLong FAILED = new AtomicLong();
    private static final AtomicLong RETRIED = new AtomicLong();
    private static final AtomicLong LATENCY_SUM_MS = new AtomicLong();
    private static final AtomicLong LATENCY_MAX_MS = new AtomicLong();
    private static final AtomicLong HOPS_SUM = new AtomicLong();

    private ForwardMetrics() {
    }

    /**
     * 记录一次成功的转发尝试
     *
     * @param costMs 本次转发耗时（毫秒）
     * @param hops   本次转发跳数
     */
    public static void recordSuccess(long costMs, int hops) {
        record(costMs, hops);
        SUCCESS.incrementAndGet();
    }

    /**
     * 记录一次失败的转发尝试（连接失败或目标节点声明非主节点）
     *
     * @param costMs 本次转发耗时（毫秒）
     * @param hops   本次转发跳数
     */
    public static void recordFailure(long costMs, int hops) {
        record(costMs, hops);
        FAILED.incrementAndGet();
    }

    /**
     * 记录一次因失败触发的主节点刷新重试
     */
    public static void recordRetry() {
        RETRIED.incrementAndGet();
    }

    private static void record(long costMs, int hops) {
        long safeCost = Math.max(0L, costMs);
        TOTAL.incrementAndGet();
        LATENCY_SUM_MS.addAndGet(safeCost);
        LATENCY_MAX_MS.accumulateAndGet(safeCost, Math::max);
        HOPS_SUM.addAndGet(Math.max(0, hops));
    }

    /**
     * 当前指标快照；从未发生转发时返回 null，避免单机监控明细多出恒零字段
     *
     * @return 转发指标快照，可能为 null
     */
    public static MonitorForwardDTO snapshot() {
        long total = TOTAL.get();
        if (total == 0L) {
            return null;
        }
        long failed = FAILED.get();
        var dto = new MonitorForwardDTO();
        dto.setTotal(total);
        dto.setSuccess(SUCCESS.get());
        dto.setFailed(failed);
        dto.setRetried(RETRIED.get());
        dto.setFailureRate(scale2(failed * 100.0 / total));
        dto.setAvgLatencyMs(scale2(LATENCY_SUM_MS.get() / (double) total));
        dto.setMaxLatencyMs(LATENCY_MAX_MS.get());
        dto.setAvgHops(scale2(HOPS_SUM.get() / (double) total));
        return dto;
    }

    private static BigDecimal scale2(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * 零值转发指标快照（节点尚未发生转发或从未上报时使用）
     *
     * @return 全零快照
     */
    public static MonitorForwardDTO zero() {
        var dto = new MonitorForwardDTO();
        dto.setFailureRate(BigDecimal.ZERO);
        dto.setAvgLatencyMs(BigDecimal.ZERO);
        dto.setAvgHops(BigDecimal.ZERO);
        return dto;
    }

    /**
     * 合并多个节点的转发指标快照（按尝试总数加权计算均值与失败率）
     *
     * @param snapshots 各节点快照，可为空
     * @return 汇总快照，无数据时返回全零快照
     */
    public static MonitorForwardDTO aggregate(Collection<MonitorForwardDTO> snapshots) {
        if (snapshots == null || snapshots.isEmpty()) {
            return zero();
        }
        long total = 0L;
        long success = 0L;
        long failed = 0L;
        long retried = 0L;
        long maxLatency = 0L;
        double latencyWeighted = 0.0;
        double hopsWeighted = 0.0;
        for (var item : snapshots) {
            if (item == null) {
                continue;
            }
            long itemTotal = item.getTotal();
            if (itemTotal <= 0) {
                continue;
            }
            total += itemTotal;
            success += item.getSuccess();
            failed += item.getFailed();
            retried += item.getRetried();
            maxLatency = Math.max(maxLatency, item.getMaxLatencyMs());
            latencyWeighted += item.getAvgLatencyMs() == null ? 0.0 : item.getAvgLatencyMs().doubleValue() * itemTotal;
            hopsWeighted += item.getAvgHops() == null ? 0.0 : item.getAvgHops().doubleValue() * itemTotal;
        }
        if (total == 0L) {
            var zero = zero();
            zero.setRetried(retried);
            return zero;
        }
        var dto = new MonitorForwardDTO();
        dto.setTotal(total);
        dto.setSuccess(success);
        dto.setFailed(failed);
        dto.setRetried(retried);
        dto.setFailureRate(scale2(failed * 100.0 / total));
        dto.setAvgLatencyMs(scale2(latencyWeighted / total));
        dto.setMaxLatencyMs(maxLatency);
        dto.setAvgHops(scale2(hopsWeighted / total));
        return dto;
    }
}

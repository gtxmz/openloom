package com.openloom.core.service.impl.monitor;

import com.openloom.core.domain.monitor.MonitorForwardDTO;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 转发指标聚合行为级验证：按尝试总数加权计算均值与失败率，零值快照保持全零。
 */
class ForwardMetricsTest {

    @Test
    void zeroSnapshotIsAllZero() {
        var dto = ForwardMetrics.zero();
        assertEquals(0L, dto.getTotal());
        assertEquals(BigDecimal.ZERO, dto.getFailureRate());
        assertEquals(BigDecimal.ZERO, dto.getAvgLatencyMs());
        assertEquals(BigDecimal.ZERO, dto.getAvgHops());
    }

    @Test
    void aggregateWeightsAveragesByTotal() {
        var first = forward(4L, 3L, 1L, 1L, "25.00", 25L, 100L, "2.00");
        var second = forward(6L, 6L, 0L, 0L, "5.00", 5L, 300L, "1.00");
        var total = ForwardMetrics.aggregate(List.of(first, second));
        assertNotNull(total);
        assertEquals(10L, total.getTotal());
        assertEquals(9L, total.getSuccess());
        assertEquals(1L, total.getFailed());
        assertEquals(1L, total.getRetried());
        assertEquals(new BigDecimal("10.00"), total.getFailureRate());
        assertEquals(new BigDecimal("13.00"), total.getAvgLatencyMs());
        assertEquals(300L, total.getMaxLatencyMs());
        assertEquals(new BigDecimal("1.40"), total.getAvgHops());
    }

    @Test
    void aggregateSkipsZeroTotalSnapshots() {
        var empty = forward(0L, 0L, 0L, 2L, "0.00", 0L, 0L, "0.00");
        var total = ForwardMetrics.aggregate(List.of(empty));
        assertEquals(0L, total.getTotal());
        assertEquals(BigDecimal.ZERO, total.getFailureRate());
    }

    private static MonitorForwardDTO forward(long total, long success, long failed, long retried,
                                             String failureRate, long avgLatency, long maxLatency, String avgHops) {
        var dto = new MonitorForwardDTO();
        dto.setTotal(total);
        dto.setSuccess(success);
        dto.setFailed(failed);
        dto.setRetried(retried);
        dto.setFailureRate(new BigDecimal(failureRate));
        dto.setMaxLatencyMs(maxLatency);
        dto.setAvgLatencyMs(new BigDecimal(avgLatency).setScale(2));
        dto.setAvgHops(new BigDecimal(avgHops));
        return dto;
    }
}

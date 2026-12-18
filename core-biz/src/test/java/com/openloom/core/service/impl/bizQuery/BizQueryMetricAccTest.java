package com.openloom.core.service.impl.bizQuery;

import com.openloom.core.domain.bizQuery.BizQueryMetricKey;
import com.openloom.core.domain.bizQuery.CostHistogram;
import com.openloom.core.domain.bizQuery.SysBizQueryMetricEntity;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 查询监控计数器钉子：5 分钟桶切分、超时/触顶判定、累加与刷盘快照、回填、汇总并桶。
 * <p>纯逻辑用例，不启动 Solon 容器、不连库。</p>
 */
class BizQueryMetricAccTest {

    @Test
    void bucketFloorsToFiveMinutes() {
        assertEquals(LocalDateTime.of(2026, 10, 30, 12, 0),
                BizQueryMetricKey.bucketOf(LocalDateTime.of(2026, 10, 30, 12, 4, 59)));
        assertEquals(LocalDateTime.of(2026, 10, 30, 12, 5),
                BizQueryMetricKey.bucketOf(LocalDateTime.of(2026, 10, 30, 12, 7, 30)));
        assertEquals(LocalDateTime.of(2026, 10, 30, 12, 55),
                BizQueryMetricKey.bucketOf(LocalDateTime.of(2026, 10, 30, 12, 59, 59, 999_000_000)));
        //null 取当前时间，断言只校验对齐口径
        var now = BizQueryMetricKey.bucketOf(null);
        assertEquals(0, now.getMinute() % BizQueryMetricKey.BUCKET_MINUTES);
        assertEquals(0, now.getSecond());
    }

    @Test
    void timeoutAndOverflowJudgedByErrorText() {
        assertTrue(BizQueryRunLogService.isTimeout("查询超时（3000ms）"));
        assertTrue(BizQueryRunLogService.isTimeout("Read timeout"));
        assertFalse(BizQueryRunLogService.isTimeout("字段不存在"));
        assertFalse(BizQueryRunLogService.isTimeout(null));

        assertTrue(BizQueryRunLogService.isOverflow("命中内存分页上限，请缩小范围"));
        assertTrue(BizQueryRunLogService.isOverflow("错误码 610"));
        assertFalse(BizQueryRunLogService.isOverflow("语法错误"));
        assertFalse(BizQueryRunLogService.isOverflow(""));
    }

    @Test
    void accumulateCountsCallsFailuresAndSlow() {
        var accumulator = new BizQueryRunLogService.MetricAccumulator();
        accumulator.accumulate(100, true, false, false, false);
        accumulator.accumulate(3_000, false, true, false, true);
        accumulator.accumulate(50, false, false, true, false);

        var snapshot = accumulator.snapshot();
        assertEquals(3, snapshot.calls());
        assertEquals(2, snapshot.failures());
        assertEquals(1, snapshot.timeouts());
        assertEquals(1, snapshot.overflowCalls());
        assertEquals(1, snapshot.slowCalls());
        assertEquals(3_150, snapshot.sumMs());
        assertEquals(3_000, snapshot.maxMs());
        assertEquals(3, snapshot.histogram().total());
    }

    @Test
    void drainClearsAndRestorePutsBack() {
        var accumulator = new BizQueryRunLogService.MetricAccumulator();
        accumulator.accumulate(200, true, false, false, false);

        var drained = accumulator.drain();
        assertEquals(1, drained.calls());
        assertTrue(accumulator.isEmpty());

        //刷盘失败回填后总量与直方图都不丢
        accumulator.restore(drained);
        assertFalse(accumulator.isEmpty());
        var restored = accumulator.snapshot();
        assertEquals(1, restored.calls());
        assertEquals(1, restored.histogram().total());
        assertEquals(200, restored.maxMs());
    }

    @Test
    void absorbMergesPersistedBucketRows() {
        var accumulator = new BizQueryRunLogService.MetricAccumulator();
        accumulator.absorb(row(10, 1, 1, 1, 1, 5_000, 800, "0,10,0,0,0,0,0,0,0,0,0,0"));
        accumulator.absorb(row(5, 0, 0, 0, 0, 1_000, 300, "5,0,0,0,0,0,0,0,0,0,0,0"));

        var snapshot = accumulator.snapshot();
        assertEquals(15, snapshot.calls());
        assertEquals(1, snapshot.failures());
        assertEquals(6_000, snapshot.sumMs());
        assertEquals(800, snapshot.maxMs());
        assertEquals(15, snapshot.histogram().total());
    }

    /**
     * 构造聚合表行
     *
     * @param calls         调用次数
     * @param failures      失败次数
     * @param timeouts      超时次数
     * @param slowCalls     慢查询次数
     * @param overflowCalls 触顶次数
     * @param sumMs         耗时总和
     * @param maxMs         最大耗时
     * @param histogram     直方图文本
     * @return 聚合表行
     */
    private static SysBizQueryMetricEntity row(long calls, long failures, long timeouts, long slowCalls,
                                               long overflowCalls, long sumMs, long maxMs, String histogram) {
        var row = new SysBizQueryMetricEntity();
        row.setCalls(calls);
        row.setFailures(failures);
        row.setTimeouts(timeouts);
        row.setSlowCalls(slowCalls);
        row.setOverflowCalls(overflowCalls);
        row.setSumMs(sumMs);
        row.setMaxMs(maxMs);
        row.setCostHistogram(histogram);
        return row;
    }

    @Test
    void histogramTextFromCostHistogramParsesBack() {
        var histogram = new CostHistogram();
        histogram.add(1);
        var parsed = CostHistogram.parse(histogram.serialize());
        assertEquals(1, parsed.total());
    }
}

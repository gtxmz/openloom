package com.openloom.core.service.impl.bizQuery;

import com.openloom.core.domain.bizQuery.CostHistogram;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 耗时直方图钉子：分桶边界、P95 取段上界、末段兜底、序列化往返与非法文本降级。
 * <p>纯逻辑用例，不启动 Solon 容器、不连库。</p>
 */
class BizQueryCostHistogramTest {

    @Test
    void bucketBoundariesAreInclusiveUpper() {
        var histogram = new CostHistogram();
        histogram.add(0);
        histogram.add(5);
        assertEquals(2, histogram.countOf(0));

        histogram.add(6);
        histogram.add(10);
        assertEquals(2, histogram.countOf(1));

        histogram.add(11);
        assertEquals(1, histogram.countOf(2));

        histogram.add(10_000);
        assertEquals(1, histogram.countOf(10));

        histogram.add(10_001);
        assertEquals(1, histogram.countOf(11));
        assertEquals(7, histogram.total());
    }

    @Test
    void p95TakesBucketUpperBound() {
        var histogram = new CostHistogram();
        for (int i = 0; i < 100; i++) {
            histogram.add(7);
        }
        //7ms 落在 (5,10] 段，P95 取该段上界
        assertEquals(10, histogram.p95(7));
    }

    @Test
    void p95SkipsToBucketThatCoversNinetyFivePercent() {
        var histogram = new CostHistogram();
        for (int i = 0; i < 60; i++) {
            histogram.add(3);
        }
        for (int i = 0; i < 40; i++) {
            histogram.add(150);
        }
        assertEquals(200, histogram.p95(150));
    }

    @Test
    void p95FallsBackToMaxInOpenEndedBucket() {
        var histogram = new CostHistogram();
        for (int i = 0; i < 10; i++) {
            histogram.add(20_000);
        }
        assertEquals(15_000, histogram.p95(15_000));
        //兜底值小于末段下界时仍不低于 10000
        assertEquals(10_000, histogram.p95(0));
    }

    @Test
    void emptyHistogramHasZeroP95() {
        assertEquals(0, new CostHistogram().p95(500));
    }

    @Test
    void mergeAndCopyAccumulateCounts() {
        var left = new CostHistogram();
        left.add(1);
        left.add(2);
        var right = new CostHistogram();
        right.add(3_000);
        left.merge(right);

        assertEquals(3, left.total());
        //3000ms 落在 (2000,5000] 段（索引 9）
        assertEquals(1, left.countOf(9));
        //复制是独立副本，改原件不影响副本
        var copy = left.copy();
        left.add(3_000);
        assertEquals(3, copy.total());
        assertEquals(4, left.total());

        left.clear();
        assertEquals(0, left.total());
    }

    @Test
    void serializeRoundTrip() {
        var histogram = new CostHistogram();
        histogram.add(1);
        histogram.add(50);
        histogram.add(50_000);
        var restored = CostHistogram.parse(histogram.serialize());
        assertEquals(histogram.total(), restored.total());
        assertEquals(1, restored.countOf(0));
        assertEquals(1, restored.countOf(3));
        assertEquals(1, restored.countOf(11));
    }

    @Test
    void invalidTextDegradesToEmpty() {
        //空串、段数不符、非数字一律降级为空直方图，避免脏数据打断监控汇总
        assertEquals(0, CostHistogram.parse(null).total());
        assertEquals(0, CostHistogram.parse("").total());
        assertEquals(0, CostHistogram.parse("1,2,3").total());
        assertEquals(0, CostHistogram.parse("a,b,c,d,e,f,g,h,i,j,k,l").total());
    }
}

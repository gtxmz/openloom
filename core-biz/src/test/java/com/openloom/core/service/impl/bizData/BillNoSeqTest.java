package com.openloom.core.service.impl.bizData;

import com.openloom.common.exception.ArgumentException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.bizData.BizDataService;

/**
 * 单据号流水计数器的纯函数测试。
 *
 * <p>流水不再解读历史单据号（曾因改日期格式后旧单号落进新前缀范围而被切错流水位，
 * 生成 SP2026100901 而非 SP2026100001），表行键与递增的语义必须在不连库的情况下钉死：
 * 键含日期段渲染值（非格式串）实现周期滚动自动从 1 起；递增值 = 表中当前值 +1（无行从 1 起）。</p>
 */
class BillNoSeqTest {

    @Test
    void singleDateSegmentKeyUsesRenderedValue() {
        //yyyyMM 规则今天的渲染值为 202610：键含渲染值，改日期格式（如 yyyyMMdd）即换键、流水从 1 起
        assertEquals("5_202610", BizDataBillSupport.billNoSeqKey(5L, List.of("202610")));
    }

    @Test
    void multipleDateSegmentsAreJoinedInOrder() {
        assertEquals("5_2026_10", BizDataBillSupport.billNoSeqKey(5L, List.of("2026", "10")));
    }

    @Test
    void noDateSegmentKeyIsBusinessIdOnly() {
        //无日期段：键不随周期滚动，序号全局延续
        assertEquals("5", BizDataBillSupport.billNoSeqKey(5L, List.of()));
    }

    @Test
    void nullBusinessIdIsTreatedAsZero() {
        assertEquals("0_202610", BizDataBillSupport.billNoSeqKey(null, List.of("202610")));
    }

    @Test
    void nextValueStartsFromOneAndIncrements() {
        //行不存在（null）从 1 起；9999→10000 覆盖跨位宽推进（溢出由 formatBillNoSerial 拦截）
        assertEquals(1L, BizDataBillSupport.nextBillNoSeq(null));
        assertEquals(2L, BizDataBillSupport.nextBillNoSeq(1L));
        assertEquals(10000L, BizDataBillSupport.nextBillNoSeq(9999L));
    }

    @Test
    void serialIsPaddedWithLeadingZeros() {
        assertEquals("0001", BizDataBillSupport.formatBillNoSerial(1, 4));
        assertEquals("9999", BizDataBillSupport.formatBillNoSerial(9999, 4));
    }

    @Test
    void serialOverflowIsRejected() {
        //4位流水用尽：显式报错，不静默变长（变长会破坏单号的定长语义）
        var e = assertThrows(ArgumentException.class, () -> BizDataBillSupport.formatBillNoSerial(10000, 4));
        assertTrue(e.getMessage().contains("单据号流水已达上限"));
    }
}

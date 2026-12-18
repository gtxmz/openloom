package com.openloom.core.service.impl.bizQuery;

import org.junit.jupiter.api.Test;

import javax.sql.rowset.serial.SerialClob;
import java.math.BigDecimal;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 导出单元格取值归一：流式取数直接产出 JDBC 原生对象，导出内核对 Timestamp/Clob 没有内置转换器，
 * 未归一会在写盘阶段抛异常并中断整批导出。
 * <p>纯逻辑用例，不启动 Solon 容器、不连库。</p>
 */
class BizQueryExportCellTest {

    @Test
    void nullBecomesEmptyString() {
        //空单元格写空串而不是 null，避免 Excel 里出现 "null" 文本
        assertEquals("", BizQueryService.cellText(null));
    }

    @Test
    void sqlTimestampBecomesLocalDateTime() {
        //MySQL/Oracle 驱动的 DATETIME/TIMESTAMP 列在流式结果集里是 java.sql.Timestamp
        assertEquals(LocalDateTime.of(2026, 10, 30, 12, 34, 56),
                BizQueryService.cellText(Timestamp.valueOf("2026-10-30 12:34:56")));
    }

    @Test
    void sqlDateAndTimeBecomeJavaTime() {
        assertEquals(LocalDate.of(2026, 10, 30), BizQueryService.cellText(java.sql.Date.valueOf("2026-10-30")));
        assertEquals(LocalTime.of(12, 34, 56), BizQueryService.cellText(Time.valueOf("12:34:56")));
    }

    @Test
    void clobBecomesText() throws Exception {
        //Oracle 等方言的长文本列返回 Clob 对象，需读取为字符串
        var clob = new SerialClob("长文本内容".toCharArray());
        assertEquals("长文本内容", BizQueryService.cellText(clob));
    }

    @Test
    void collectionsJoinWithComma() {
        assertEquals("a,b", BizQueryService.cellText(List.of("a", "b")));
        //数组里的 null 元素写空串，不产生 "null" 字面量
        assertEquals("a,", BizQueryService.cellText(Arrays.asList("a", null)));
    }

    @Test
    void plainValuesKeepType() {
        //数值与字符串原样保留类型，Excel 才能按数字列展示而不是全变文本
        assertEquals(new BigDecimal("12.34"), BizQueryService.cellText(new BigDecimal("12.34")));
        assertEquals("文本", BizQueryService.cellText("文本"));
    }
}

package com.openloom.core.domain.bizData;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.bizData.BizDataService;

/**
 * 值归一化行为回归测试。
 *
 * <p>本类由 BizDataService 的私有方法原样抽取而来，变更审计 diff 与流程字段权限校验共用。
 * 这里的断言钉住的是抽取前的既有行为：任何改动都会同时影响「变更日志里字段算不算改过」
 * 和「只读字段算不算被篡改」，因此必须显式回归。</p>
 */
class BizValueKeysTest {
    @Test
    void normalizedKeyTreatsAllBlankShapesAsNull() {
        assertNull(BizValueKeys.normalizedKey("TEXT", null));
        assertNull(BizValueKeys.normalizedKey("TEXT", ""));
        assertNull(BizValueKeys.normalizedKey("TEXT", "   "));
        assertNull(BizValueKeys.normalizedKey("ARRAY_1000", List.of()));
        assertNull(BizValueKeys.normalizedKey("ARRAY_1000", Arrays.asList(" ", null)));
        assertNull(BizValueKeys.normalizedKey("OBJECT", Map.of("id", 1)));
    }

    @Test
    void normalizedKeyIgnoresNumericScaleAndType() {
        assertEquals("100.5", BizValueKeys.normalizedKey("DECIMAL", "100.50"));
        assertEquals("100.5", BizValueKeys.normalizedKey("DECIMAL", new BigDecimal("100.500")));
        assertEquals("1", BizValueKeys.normalizedKey("INTEGER", 1));
        assertEquals("1", BizValueKeys.normalizedKey("INTEGER", "1.0"));
        //未声明类型但值本身是数值时同样按数值归一
        assertEquals("1001", BizValueKeys.normalizedKey(null, 1001L));
        //非数值文本保持原样，不做数值化
        assertEquals("A01", BizValueKeys.normalizedKey("CODE", "A01"));
    }

    @Test
    void normalizedKeyUnifiesDateTimeShapes() {
        assertEquals("2026-09-05 10:30:00", BizValueKeys.normalizedKey("DATETIME", "2026-09-05T10:30:00"));
        assertEquals("2026-09-05 10:30:00", BizValueKeys.normalizedKey("DATETIME", "2026-09-05 10:30:00.123"));
        assertEquals("2026-09-05 10:30:00", BizValueKeys.normalizedKey("DATETIME", LocalDateTime.of(2026, 9, 5, 10, 30, 0, 123_000_000)));
        assertEquals("2026-09-05", BizValueKeys.normalizedKey("DATE", LocalDate.of(2026, 9, 5)));
        assertEquals("10:30:15", BizValueKeys.normalizedKey("TIME", LocalTime.of(10, 30, 15, 123_000_000)));
    }

    @Test
    void normalizedKeyParsesBooleanLiterals() {
        assertEquals("true", BizValueKeys.normalizedKey("BOOLEAN", true));
        assertEquals("true", BizValueKeys.normalizedKey("BOOLEAN", "TRUE"));
        assertEquals("false", BizValueKeys.normalizedKey("BOOLEAN", "false"));
        assertEquals("false", BizValueKeys.normalizedKey("BOOLEAN", "0"));
    }

    @Test
    void normalizedKeyJoinsCollections() {
        assertEquals("1,2", BizValueKeys.normalizedKey("ARRAY_1000", List.of("1", "2")));
        assertEquals("1,2", BizValueKeys.normalizedKey("ARRAY_1000", new Object[]{1, " 2 "}));
    }

    @Test
    void normalizedKeyUnifiesArrayJsonTextWithCollection() {
        //数组类型：磁盘 JSON 数组文本与运行时集合必须归一为同一对比键，否则变更审计误判
        assertEquals("1,2", BizValueKeys.normalizedKey("ARRAY_1000", "[\"1\",\"2\"]"));
        assertEquals("1,2", BizValueKeys.normalizedKey("ARRAY_1000", "[\"1\", \"2\"]"));
        assertEquals("1", BizValueKeys.normalizedKey("ARRAY_MAX", "[1]"));
        //非 JSON 数组形态走常规文本处理
        assertEquals("[broken", BizValueKeys.normalizedKey("ARRAY_1000", "[broken"));
    }

    @Test
    void displayValueKeepsRawTextAndFormatsDates() {
        assertEquals("100.50", BizValueKeys.displayValue("TEXT", "100.50"));
        assertEquals("2026-09-05 10:30:00", BizValueKeys.displayValue("DATETIME", LocalDateTime.of(2026, 9, 5, 10, 30, 0)));
        assertEquals("1,2", BizValueKeys.displayValue(null, List.of(1, 2)));
        //数组类型 JSON 文本按元素展示（而非原样文本）
        assertEquals("1,2", BizValueKeys.displayValue("ARRAY_1000", "[\"1\",\"2\"]"));
        assertNull(BizValueKeys.displayValue("TEXT", "  "));
        assertNull(BizValueKeys.displayValue("OBJECT", Map.of("id", 1)));
    }

    @Test
    void toBigDecimalReturnsNullOnUnparsableText() {
        assertEquals(new BigDecimal("10.20"), BizValueKeys.toBigDecimal("10.20"));
        assertNull(BizValueKeys.toBigDecimal("abc"));
        assertNull(BizValueKeys.toBigDecimal(""));
    }

    @Test
    void typePredicatesMatchDataModelTypes() {
        assertTrue(BizValueKeys.isNumericType("INTEGER"));
        assertTrue(BizValueKeys.isNumericType("DECIMAL"));
        //雪花ID引用列按数值归一，否则前端数字与库内字符串形态会被判为不同值
        assertTrue(BizValueKeys.isNumericType("ID"));
        assertFalse(BizValueKeys.isNumericType("ARRAY_1000"));
        assertFalse(BizValueKeys.isNumericType("BOOLEAN"));
        assertFalse(BizValueKeys.isNumericType(null));

        assertTrue(BizValueKeys.isDateType("DATE"));
        assertTrue(BizValueKeys.isDateType("DATETIME"));
        assertTrue(BizValueKeys.isDateType("TIME"));
        assertFalse(BizValueKeys.isDateType("TEXT"));
    }
}

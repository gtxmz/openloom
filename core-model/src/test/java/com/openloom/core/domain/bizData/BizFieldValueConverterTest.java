package com.openloom.core.domain.bizData;

import com.openloom.common.exception.ArgumentException;
import com.openloom.core.domain.bizData.BizFieldValueConverter.BindingKind;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 业务字段值转换层测试：绑定类型随业务类型与方言物理列变化，转换失败必须带字段名与原值报错。
 *
 * <p>这些判定不连数据库：绑定类型决定 JDBC 参数类型，错误的口径（回落字符串、静默 null）
 * 在 MySQL 上可能碰巧可用，在 PostgreSQL/金仓/高斯等严格类型库上必现失败，故用纯逻辑钉死。</p>
 */
class BizFieldValueConverterTest {

    private static final String LABEL = "计划开始时间";

    @Test
    void textTypesBindToText() {
        for (String type : List.of("TEXT", "LONG_TEXT", "CODE", "BILL_NO", "ARRAY_MAX", "ARRAY_1000")) {
            assertEquals(BindingKind.TEXT, BizFieldValueConverter.bindingOf(type, DynamicDatabase.MYSQL), type);
        }
    }

    @Test
    void idAndObjectBindToId() {
        for (String type : List.of("ID", "OBJECT")) {
            assertEquals(BindingKind.ID, BizFieldValueConverter.bindingOf(type, DynamicDatabase.MYSQL), type);
        }
    }

    @Test
    void scalarTypesBindToTheirNativeKinds() {
        assertEquals(BindingKind.INTEGER, BizFieldValueConverter.bindingOf("INTEGER", DynamicDatabase.MYSQL));
        assertEquals(BindingKind.DECIMAL, BizFieldValueConverter.bindingOf("DECIMAL", DynamicDatabase.MYSQL));
        assertEquals(BindingKind.BOOLEAN, BizFieldValueConverter.bindingOf("BOOLEAN", DynamicDatabase.MYSQL));
        assertEquals(BindingKind.PASSTHROUGH, BizFieldValueConverter.bindingOf("UNKNOWN", DynamicDatabase.MYSQL));
        assertEquals(BindingKind.PASSTHROUGH, BizFieldValueConverter.bindingOf(null, DynamicDatabase.MYSQL));
    }

    @Test
    void timeTypesFollowPhysicalColumnType() {
        assertEquals(BindingKind.LOCAL_DATE, BizFieldValueConverter.bindingOf("DATE", DynamicDatabase.MYSQL));
        assertEquals(BindingKind.DATE_TEXT, BizFieldValueConverter.bindingOf("DATE", DynamicDatabase.SQLITE));
        assertEquals(BindingKind.LOCAL_DATETIME, BizFieldValueConverter.bindingOf("DATETIME", DynamicDatabase.MYSQL));
        assertEquals(BindingKind.DATETIME_TEXT, BizFieldValueConverter.bindingOf("DATETIME", DynamicDatabase.SQLITE));
        assertEquals(BindingKind.LOCAL_TIME, BizFieldValueConverter.bindingOf("TIME", DynamicDatabase.MYSQL));
        for (DynamicDatabase database : List.of(DynamicDatabase.ORACLE, DynamicDatabase.DAMENG,
                DynamicDatabase.SQLITE, DynamicDatabase.CLICKHOUSE, DynamicDatabase.TDENGINE)) {
            assertEquals(BindingKind.TIME_TEXT, BizFieldValueConverter.bindingOf("TIME", database), database.name());
        }
    }

    @Test
    void nullValueStaysNullForEveryBinding() {
        for (BindingKind binding : BindingKind.values()) {
            assertNull(BizFieldValueConverter.toColumnValue(binding, null, LABEL), binding.name());
        }
    }

    @Test
    void emptyTextBecomesNullExceptForTextBinding() {
        assertNull(BizFieldValueConverter.toColumnValue(BindingKind.LOCAL_DATETIME, "", LABEL));
        assertNull(BizFieldValueConverter.toColumnValue(BindingKind.INTEGER, "   ", LABEL));
        assertNull(BizFieldValueConverter.toColumnValue(BindingKind.ID, " ", LABEL));
        assertEquals("", BizFieldValueConverter.toColumnValue(BindingKind.TEXT, "", LABEL));
        assertEquals("  ", BizFieldValueConverter.toColumnValue(BindingKind.TEXT, "  ", LABEL));
    }

    @Test
    void textBindingKeepsStringAndStringifiesScalars() {
        assertEquals("abc", BizFieldValueConverter.toColumnValue(BindingKind.TEXT, "abc", LABEL));
        assertEquals("12", BizFieldValueConverter.toColumnValue(BindingKind.TEXT, 12, LABEL));
        assertEquals("true", BizFieldValueConverter.toColumnValue(BindingKind.TEXT, true, LABEL));
        var nested = Map.of("id", 1);
        assertSame(nested, BizFieldValueConverter.toColumnValue(BindingKind.TEXT, nested, LABEL));
    }

    @Test
    void idAcceptsNumbersStringsAndBigIntegers() {
        assertEquals(1L, BizFieldValueConverter.toColumnValue(BindingKind.ID, 1L, LABEL));
        assertEquals(12L, BizFieldValueConverter.toColumnValue(BindingKind.ID, 12, LABEL));
        assertEquals(9007199254740993L, BizFieldValueConverter.toColumnValue(BindingKind.ID, "9007199254740993", LABEL));
        assertEquals(Long.MAX_VALUE,
                BizFieldValueConverter.toColumnValue(BindingKind.ID, new BigInteger("9223372036854775807"), LABEL));
        assertEquals(123L, BizFieldValueConverter.toColumnValue(BindingKind.ID, 123.0d, LABEL));
    }

    @Test
    void idExtractsIdFromObjectMap() {
        var value = new LinkedHashMap<String, Object>();
        value.put("id", "9007199254740993");
        value.put("label", "张三");
        assertEquals(9007199254740993L, BizFieldValueConverter.toColumnValue(BindingKind.ID, value, LABEL));
        assertNull(BizFieldValueConverter.toColumnValue(BindingKind.ID, Map.of("label", "无ID"), LABEL));
    }

    @Test
    void idRejectsFractionOverflowAndLists() {
        assertInvalid(BindingKind.ID, 1.5d);
        assertInvalid(BindingKind.ID, "abc");
        assertInvalid(BindingKind.ID, "9223372036854775808");
        assertInvalid(BindingKind.ID, List.of(1L));
    }

    @Test
    void integerAcceptsIntegralNumbersOnly() {
        assertEquals(12, BizFieldValueConverter.toColumnValue(BindingKind.INTEGER, "12", LABEL));
        assertEquals(12, BizFieldValueConverter.toColumnValue(BindingKind.INTEGER, 12.0d, LABEL));
        assertEquals(-5, BizFieldValueConverter.toColumnValue(BindingKind.INTEGER, new BigDecimal("-5.00"), LABEL));
        assertInvalid(BindingKind.INTEGER, 1.5d);
        assertInvalid(BindingKind.INTEGER, 2147483648L);
        assertInvalid(BindingKind.INTEGER, "abc");
    }

    @Test
    void decimalKeepsShortestDecimalForm() {
        assertEquals(new BigDecimal("12.50"), BizFieldValueConverter.toColumnValue(BindingKind.DECIMAL, "12.50", LABEL));
        assertEquals(BigDecimal.valueOf(0.1d), BizFieldValueConverter.toColumnValue(BindingKind.DECIMAL, 0.1d, LABEL));
        assertEquals(new BigDecimal("0.1"),
                BizFieldValueConverter.toColumnValue(BindingKind.DECIMAL, 0.1f, LABEL));
        assertEquals(new BigDecimal("123456789012345678901234567890"),
                BizFieldValueConverter.toColumnValue(BindingKind.DECIMAL,
                        new BigInteger("123456789012345678901234567890"), LABEL));
        assertInvalid(BindingKind.DECIMAL, "abc");
        assertInvalid(BindingKind.DECIMAL, true);
    }

    @Test
    void booleanAcceptsCommonForms() {
        assertEquals(true, BizFieldValueConverter.toColumnValue(BindingKind.BOOLEAN, true, LABEL));
        assertEquals(false, BizFieldValueConverter.toColumnValue(BindingKind.BOOLEAN, false, LABEL));
        for (String text : List.of("true", "TRUE", "1", "yes", "Y")) {
            assertEquals(true, BizFieldValueConverter.toColumnValue(BindingKind.BOOLEAN, text, LABEL), text);
        }
        for (String text : List.of("false", "FALSE", "0", "no", "N")) {
            assertEquals(false, BizFieldValueConverter.toColumnValue(BindingKind.BOOLEAN, text, LABEL), text);
        }
        assertEquals(true, BizFieldValueConverter.toColumnValue(BindingKind.BOOLEAN, 2, LABEL));
        assertEquals(false, BizFieldValueConverter.toColumnValue(BindingKind.BOOLEAN, 0L, LABEL));
        assertEquals(true, BizFieldValueConverter.toColumnValue(BindingKind.BOOLEAN, "2", LABEL));
        assertInvalid(BindingKind.BOOLEAN, "yes please");
    }

    @Test
    void localDatetimeAcceptsLooseTextForms() {
        var expected = LocalDateTime.of(2026, 10, 20, 12, 30, 45);
        assertEquals(expected, BizFieldValueConverter.toColumnValue(BindingKind.LOCAL_DATETIME, "2026-10-20 12:30:45", LABEL));
        assertEquals(expected, BizFieldValueConverter.toColumnValue(BindingKind.LOCAL_DATETIME, "2026-10-20T12:30:45", LABEL));
        assertEquals(expected, BizFieldValueConverter.toColumnValue(BindingKind.LOCAL_DATETIME, "2026/10/20 12:30:45", LABEL));
        assertEquals(expected, BizFieldValueConverter.toColumnValue(BindingKind.LOCAL_DATETIME, "2026/10/20T12:30:45", LABEL));
        assertEquals(expected.withNano(123_000_000),
                BizFieldValueConverter.toColumnValue(BindingKind.LOCAL_DATETIME, "2026-10-20T12:30:45.123", LABEL));
        assertEquals(LocalDateTime.of(2026, 10, 20, 0, 0),
                BizFieldValueConverter.toColumnValue(BindingKind.LOCAL_DATETIME, "2026-10-20", LABEL));
        assertEquals(LocalDateTime.of(2026, 1, 5, 0, 0),
                BizFieldValueConverter.toColumnValue(BindingKind.LOCAL_DATETIME, "2026-1-5", LABEL));
        assertEquals(LocalDateTime.of(2026, 1, 5, 9, 8),
                BizFieldValueConverter.toColumnValue(BindingKind.LOCAL_DATETIME, "2026-1-5 9:08", LABEL));
    }

    @Test
    void localDatetimeNormalizesJavaTimeInputs() {
        var date = LocalDate.of(2026, 10, 20);
        var time = LocalDateTime.of(2026, 10, 20, 12, 30, 45);
        assertEquals(time, BizFieldValueConverter.toColumnValue(BindingKind.LOCAL_DATETIME, time, LABEL));
        assertEquals(date.atStartOfDay(), BizFieldValueConverter.toColumnValue(BindingKind.LOCAL_DATETIME, date, LABEL));
        assertEquals(time, BizFieldValueConverter.toColumnValue(BindingKind.LOCAL_DATETIME, Timestamp.valueOf(time), LABEL));
    }

    @Test
    void localDatetimeRejectsInvalidAndZonedText() {
        assertInvalid(BindingKind.LOCAL_DATETIME, "abc");
        assertInvalid(BindingKind.LOCAL_DATETIME, "2026-10-20T12:30:45+08:00");
        assertInvalid(BindingKind.LOCAL_DATETIME, "2026-10-20T12:30:45Z");
    }

    @Test
    void localDateTakesDatePartOfDatetime() {
        var date = LocalDate.of(2026, 10, 20);
        assertEquals(date, BizFieldValueConverter.toColumnValue(BindingKind.LOCAL_DATE, "2026-10-20 12:30:45", LABEL));
        assertEquals(date, BizFieldValueConverter.toColumnValue(BindingKind.LOCAL_DATE, "2026-10-20T12:30:45", LABEL));
        assertEquals(date, BizFieldValueConverter.toColumnValue(BindingKind.LOCAL_DATE,
                LocalDateTime.of(2026, 10, 20, 12, 30), LABEL));
        assertInvalid(BindingKind.LOCAL_DATE, "abc");
    }

    @Test
    void localTimeAcceptsCommonForms() {
        assertEquals(LocalTime.of(9, 30), BizFieldValueConverter.toColumnValue(BindingKind.LOCAL_TIME, "09:30", LABEL));
        assertEquals(LocalTime.of(9, 30), BizFieldValueConverter.toColumnValue(BindingKind.LOCAL_TIME, "9:30", LABEL));
        assertEquals(LocalTime.of(9, 30, 45),
                BizFieldValueConverter.toColumnValue(BindingKind.LOCAL_TIME, "09:30:45", LABEL));
        assertEquals(LocalTime.of(9, 30, 45, 500_000_000),
                BizFieldValueConverter.toColumnValue(BindingKind.LOCAL_TIME, "09:30:45.5", LABEL));
        assertInvalid(BindingKind.LOCAL_TIME, "25:00");
        assertInvalid(BindingKind.LOCAL_TIME, "abc");
    }

    @Test
    void textStoredDateColumnsOutputCanonicalText() {
        assertEquals("2026-10-20",
                BizFieldValueConverter.toColumnValue(BindingKind.DATE_TEXT, "2026-10-20 12:30:45", LABEL));
        assertEquals("2026-10-20 12:30:45", BizFieldValueConverter.toColumnValue(BindingKind.DATETIME_TEXT,
                "2026-10-20T12:30:45.123", LABEL));
        assertEquals("09:30:00", BizFieldValueConverter.toColumnValue(BindingKind.TIME_TEXT, LocalTime.of(9, 30), LABEL));
        assertEquals("09:30:00", BizFieldValueConverter.toColumnValue(BindingKind.TIME_TEXT, "9:30", LABEL));
    }

    @Test
    void failuresCarryFieldNameAndOriginalValue() {
        var exception = assertThrows(ArgumentException.class,
                () -> BizFieldValueConverter.toColumnValue(BindingKind.LOCAL_DATETIME, "abc", LABEL));
        assertTrue(exception.getMessage().contains("字段[计划开始时间]"), exception.getMessage());
        assertTrue(exception.getMessage().contains("的值[abc]"), exception.getMessage());

        var integer = assertThrows(ArgumentException.class,
                () -> BizFieldValueConverter.toColumnValue(BindingKind.INTEGER, 1.5d, LABEL));
        assertTrue(integer.getMessage().contains("字段[计划开始时间]"), integer.getMessage());
        assertTrue(integer.getMessage().contains("的值[1.5]"), integer.getMessage());
    }

    @Test
    void passthroughLeavesUnknownValuesUntouched() {
        var nested = List.of("a", "b");
        assertSame(nested, BizFieldValueConverter.toColumnValue(BindingKind.PASSTHROUGH, nested, LABEL));
        assertSame(nested, BizFieldValueConverter.toColumnValue(null, nested, LABEL));
    }

    /**
     * 断言转换失败且异常信息带字段名与原值
     *
     * @param binding 列值绑定类型
     * @param value   非法的原始值
     */
    private static void assertInvalid(BindingKind binding, Object value) {
        var exception = assertThrows(ArgumentException.class,
                () -> BizFieldValueConverter.toColumnValue(binding, value, LABEL), String.valueOf(value));
        assertTrue(exception.getMessage().startsWith("字段[" + LABEL + "]的值["), exception.getMessage());
    }
}

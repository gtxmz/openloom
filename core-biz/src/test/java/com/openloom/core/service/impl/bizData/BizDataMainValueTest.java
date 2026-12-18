package com.openloom.core.service.impl.bizData;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import com.openloom.core.service.impl.bizData.BizDataService;

/**
 * 主表落库前的空串归一测试。
 *
 * <p>主表日期/数值/布尔列收到前端提交的空串时，MySQL 会报 Data truncation；归一后应落 NULL。
 * 文本语义列的空串是有效值，必须保留。这些判定不依赖数据库，直接对纯逻辑钉死。</p>
 */
class BizDataMainValueTest {

    @Test
    void emptyStringBecomesNullForNonTextTypes() {
        for (String type : List.of("DATE", "DATETIME", "TIME", "INTEGER", "DECIMAL", "BOOLEAN", "ID", "OBJECT")) {
            assertNull(BizDataRowSupport.normalizeMainValue(type, ""), type);
        }
    }

    @Test
    void emptyStringIsKeptForTextSemanticTypes() {
        for (String type : List.of("TEXT", "LONG_TEXT", "CODE", "BILL_NO")) {
            assertEquals("", BizDataRowSupport.normalizeMainValue(type, ""), type);
        }
    }

    @Test
    void emptyArrayTextBecomesNull() {
        assertNull(BizDataRowSupport.normalizeMainValue("ARRAY_MAX", ""));
        assertNull(BizDataRowSupport.normalizeMainValue("ARRAY_1000", "  "));
    }

    @Test
    void nonEmptyValuesPassThrough() {
        assertEquals("2026-10-20 12:30:00", BizDataRowSupport.normalizeMainValue("DATETIME", "2026-10-20 12:30:00"));
        assertEquals(12, BizDataRowSupport.normalizeMainValue("INTEGER", 12));
        assertNull(BizDataRowSupport.normalizeMainValue("DATETIME", null));
        var nested = new Object();
        assertSame(nested, BizDataRowSupport.normalizeMainValue("OBJECT", nested));
    }

    @Test
    void arrayValueIsSerializedToJsonText() {
        assertEquals("[\"a\",\"b\"]", BizDataRowSupport.normalizeMainValue("ARRAY_1000", List.of("a", "b")));
    }
}

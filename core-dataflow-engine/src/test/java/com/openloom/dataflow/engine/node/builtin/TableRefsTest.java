package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 表定位解析测试：三形态兼容、写模式选择与限定名拼接。
 *
 * @since 0.0.1
 */
class TableRefsTest {

    @Test
    void parseEmptyValues() {
        assertTrue(TableRefs.parse(null).empty());
        assertTrue(TableRefs.parse("").empty());
        assertTrue(TableRefs.parse("  ").empty());
        assertTrue(TableRefs.parse("null").empty());
        assertTrue(TableRefs.parse(Map.of("table", " ")).empty());
        assertTrue(TableRefs.parse(Map.of("table", "null")).empty());
    }

    @Test
    void parseMapAccepts() {
        var ref = TableRefs.parse(Map.of("catalog", "db", "schema", "public", "table", "t_order"));
        assertEquals("db", ref.catalog());
        assertEquals("public", ref.schema());
        assertEquals("t_order", ref.table());
    }

    @Test
    void parseJsonTextAccepts() {
        var ref = TableRefs.parse("{\"schema\":\"public\",\"table\":\"t_order\"}");
        assertNull(ref.catalog());
        assertEquals("public", ref.schema());
        assertEquals("t_order", ref.table());
    }

    @Test
    void parsePlainStringAccepts() {
        var ref = TableRefs.parse("t_order");
        assertNull(ref.catalog());
        assertNull(ref.schema());
        assertEquals("t_order", ref.table());
    }

    @Test
    void parseIllegalJsonRejected() {
        assertThrows(BusinessException.class, () -> TableRefs.parse("{bad"));
        assertTrue(TableRefs.parseQuiet("{bad").empty());
    }

    @Test
    void ofForWriteExistingMode() {
        var fromMap = TableRefs.ofForWrite(Map.of("table", Map.of("schema", "s", "table", "t1")));
        assertEquals("s", fromMap.schema());
        assertEquals("t1", fromMap.table());
        var fromText = TableRefs.ofForWrite(Map.of("table", "t2"));
        assertEquals("t2", fromText.table());
        var defaultMode = TableRefs.ofForWrite(Map.of("tableMode", "UNKNOWN", "table", "t3"));
        assertEquals("t3", defaultMode.table());
    }

    @Test
    void ofForWriteCreateMode() {
        var ref = TableRefs.ofForWrite(Map.of("tableMode", "CREATE", "targetSchema", "public",
                "targetTable", "t_new"));
        assertEquals("public", ref.schema());
        assertEquals("t_new", ref.table());
        assertTrue(TableRefs.ofForWrite(Map.of("tableMode", "CREATE")).empty());
    }

    @Test
    void qualifiedNameJoinsSchemaOnly() {
        assertEquals("public.t_order", TableRefs.qualifiedName(new TableRefs.TableRef("db", "public", "t_order")));
        assertEquals("t_order", TableRefs.qualifiedName(new TableRefs.TableRef("db", null, "t_order")));
        assertEquals("", TableRefs.qualifiedName(new TableRefs.TableRef(null, null, null)));
    }

    @Test
    void validIdentifier() {
        assertTrue(TableRefs.validIdentifier("t_order"));
        assertTrue(TableRefs.validIdentifier("_tmp1"));
        assertFalse(TableRefs.validIdentifier(null));
        assertFalse(TableRefs.validIdentifier("1t"));
        assertFalse(TableRefs.validIdentifier("t order"));
        assertFalse(TableRefs.validIdentifier("t-order"));
    }
}

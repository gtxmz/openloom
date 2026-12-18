package com.openloom.core.service.impl.bizData;

import com.openloom.core.service.impl.bizData.BizDataTypes.SubRowAlignment;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.bizData.BizDataService;

/**
 * 子表明细 upsert 的两处纯逻辑测试：提交行与现行行的对齐（{@link BizDataService#alignSubRows}）、
 * 单行需要 SET 哪些列（{@link BizDataService#subRowChanges}）。
 *
 * <p>这两处决定「用户的一次编辑到底有没有落库」：对齐错了会插出重复行或删掉别人的行，
 * SET 列算错了会把清空的单元格悄悄留成旧值。它们都不需要数据库，语义必须在不连库的情况下钉死；
 * 数据库那一侧只是按对齐结果发语句。</p>
 */
class BizDataSubRowTest {
    private static final Map<String, String> FIELDS = Map.of(
            "name", "TEXT", "qty", "INTEGER", "price", "DECIMAL",
            "done", "BOOLEAN", "ref", "OBJECT", "arrived", "DATETIME");

    // ===================== 行对齐 =====================

    @Test
    void stringRowIdMatchesTheExistingRow() {
        //longAsString：前端拿到的行 ID 是字符串，原样提交回来，只认 Number 会把现行行全判成新行
        var existing = List.of(row("id", 100L, "name", "A"));
        var alignment = BizDataSubTableService.alignSubRows(existing, List.of(row("id", "100", "name", "B")));
        assertSame(existing.get(0), alignment.matchedRows().get(0));
        assertTrue(alignment.removalIds().isEmpty());
    }

    @Test
    void rowWithoutIdIsInserted() {
        var alignment = BizDataSubTableService.alignSubRows(List.of(row("id", 100L)), List.of(row("name", "新行")));
        assertNull(alignment.matchedRows().get(0));
        assertEquals(List.of(100L), alignment.removalIds());
    }

    @Test
    void copiedRowKeepsTheSourceAndInsertsTheCopy() {
        //前端「复制行」是浅拷贝，副本带着源行的 ID：同一 ID 只认第一次出现，否则两次 UPDATE 打到同一行，副本凭空消失
        var existing = List.of(row("id", 100L, "name", "A"));
        var alignment = BizDataSubTableService.alignSubRows(existing,
                List.of(row("id", "100", "name", "A"), row("id", "100", "name", "A")));
        assertSame(existing.get(0), alignment.matchedRows().get(0));
        assertNull(alignment.matchedRows().get(1));
        assertTrue(alignment.removalIds().isEmpty());
    }

    @Test
    void rowMissingFromThePayloadIsRemoved() {
        var existing = List.of(row("id", 100L), row("id", 200L));
        var alignment = BizDataSubTableService.alignSubRows(existing, List.of(row("id", "200")));
        assertSame(existing.get(1), alignment.matchedRows().get(0));
        assertEquals(List.of(100L), alignment.removalIds());
    }

    @Test
    void foreignRowIdIsTreatedAsANewRow() {
        //ID 不属于本主数据（串了单据）：不能拿它去改别人的明细行
        var existing = List.of(row("id", 100L));
        var alignment = BizDataSubTableService.alignSubRows(existing, List.of(row("id", "999")));
        assertNull(alignment.matchedRows().get(0));
        assertEquals(List.of(100L), alignment.removalIds());
    }

    @Test
    void unparsableRowIdIsTreatedAsANewRow() {
        //脚本或前端临时行可能塞进非数值的 ID，按新行插入而不是抛异常
        var alignment = BizDataSubTableService.alignSubRows(List.of(row("id", 100L)), List.of(row("id", "row_1")));
        assertNull(alignment.matchedRows().get(0));
        assertEquals(List.of(100L), alignment.removalIds());
    }

    @Test
    void emptyPayloadRemovesEveryRow() {
        var existing = List.of(row("id", 100L), row("id", 200L));
        var alignment = BizDataSubTableService.alignSubRows(existing, List.of());
        assertTrue(alignment.matchedRows().isEmpty());
        assertEquals(List.of(100L, 200L), alignment.removalIds());
    }

    // ===================== SET 列计算 =====================

    @Test
    void untouchedRowWritesNothing() {
        //库里是原生类型、前端提交的是字符串形态，归一化后等值就不该发 UPDATE
        var old = row("id", 100L, "name", "A", "qty", 2, "price", new BigDecimal("9.90"),
                "done", true, "ref", 7L, "arrived", LocalDateTime.of(2026, 9, 5, 10, 32));
        var input = row("id", "100", "name", "A", "qty", "2", "price", "9.9",
                "done", "1", "ref", "7", "arrived", "2026-09-05 10:32:00");
        assertTrue(BizDataSubTableService.subRowChanges(old, input, FIELDS).isEmpty());
    }

    @Test
    void onlyTheChangedCellIsWritten() {
        var old = row("name", "A", "qty", 2);
        var changes = BizDataSubTableService.subRowChanges(old, row("name", "B", "qty", "2"), FIELDS);
        assertEquals(Map.of("name", "B"), changes);
    }

    @Test
    void clearedTextCellWritesEmptyString() {
        var changes = BizDataSubTableService.subRowChanges(row("name", "A"), row("name", ""), FIELDS);
        assertEquals("", changes.get("name"));
    }

    @Test
    void clearedNumberCellWritesNull() {
        //数值列的空串清洗成 null：不显式写进去，upsert 下「缺列=不动该列」，用户就永远清不掉已填的单元格
        var changes = BizDataSubTableService.subRowChanges(row("qty", 2), row("qty", ""), FIELDS);
        assertTrue(changes.containsKey("qty"));
        assertNull(changes.get("qty"));
    }

    @Test
    void cellMissingFromThePayloadIsCleared() {
        //整表删插时代「缺列」落库为默认值，upsert 必须保持同一语义
        var changes = BizDataSubTableService.subRowChanges(row("name", "A"), row("qty", 1), FIELDS);
        var expected = new LinkedHashMap<String, Object>();
        expected.put("name", null);
        expected.put("qty", 1);
        assertEquals(expected, changes);
    }

    @Test
    void nestedObjectValueLeavesTheColumnUntouched() {
        //OBJECT 字段的表单值是 {id,label}，服务端不落库；此处不动该列（整表删插时代会被冲成 NULL）
        var changes = BizDataSubTableService.subRowChanges(row("ref", 7L), row("ref", row("id", "8", "label", "李四")), FIELDS);
        assertTrue(changes.isEmpty());
    }

    @Test
    void booleanFlipIsWritten() {
        assertEquals(Map.of("done", true), BizDataSubTableService.subRowChanges(row("done", false), row("done", true), FIELDS));
    }

    @Test
    void dateRewrittenAsTextIsNotAChange() {
        var old = row("arrived", LocalDateTime.of(2026, 9, 5, 10, 32));
        assertTrue(BizDataSubTableService.subRowChanges(old, row("arrived", "2026-09-05 10:32:00"), FIELDS).isEmpty());
    }

    @Test
    void serverManagedColumnsAreNeverWritten() {
        //内置列由服务端维护，即便前端把它们改得面目全非也不能进 SET 子句
        var old = row("id", 100L, "master_id", 1L, "sort_no", 0, "name", "A");
        var input = row("id", "999", "master_id", "2", "sort_no", "9", "deleted", true, "version", "7",
                "compId", "8", "create_time", "2020-01-01 00:00:00", "update_by", "9", "name", "A");
        assertTrue(BizDataSubTableService.subRowChanges(old, input, FIELDS).isEmpty());
    }

    @Test
    void emptyWhitelistMeansNothingToWrite() {
        assertTrue(BizDataSubTableService.subRowChanges(row("name", "A"), row("name", "B"), Map.of()).isEmpty());
    }

    @Test
    void alignmentKeepsTheSubmittedOrder() {
        //显示顺序取提交数组的下标，对齐结果必须与提交数组一一对应，否则顺序列会写到别的行上
        var first = row("id", 100L);
        var second = row("id", 200L);
        var alignment = BizDataSubTableService.alignSubRows(List.of(first, second),
                List.of(row("id", "200"), row("name", "新行"), row("id", "100")));
        assertEquals(Arrays.asList(200L, null, 100L), matchedIds(alignment));
    }

    private static List<Object> matchedIds(SubRowAlignment alignment) {
        return alignment.matchedRows().stream().map(m -> m == null ? null : m.get("id")).toList();
    }

    private static Map<String, Object> row(Object... keyValues) {
        var map = new LinkedHashMap<String, Object>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }
}

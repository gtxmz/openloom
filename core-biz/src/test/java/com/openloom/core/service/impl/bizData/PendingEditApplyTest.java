package com.openloom.core.service.impl.bizData;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.bizData.BizDataService;

/**
 * 编辑流程暂存的两处纯逻辑测试：任务提交的合并语义（{@link BizDataService#mergePendingRows}）与
 * 审批通过的写回载荷提取（{@link BizDataService#extractPendingPayload}）。
 *
 * <p>这两处决定「审批期间业务行零写入、通过后只写回本实例动过的字段」的口径：
 * 合并漏判「未变」会在暂存版本上留下假变更、通过后把等值数据写进正式行并落虚假变更日志；
 * 载荷提取多取键会在通过时覆盖审批期间他人对未提交字段的直改。
 * 语义必须在不连库的情况下钉死（数据库那一侧只是按合并结果发语句）。</p>
 */
class PendingEditApplyTest {
    private static final Map<String, String> TYPES = Map.of(
            "amount", "DECIMAL", "qty", "INTEGER", "done", "BOOLEAN", "remark", "TEXT", "arrived", "DATETIME");

    // ===================== 提交合并语义 =====================

    @Test
    void changedMainFieldIsMergedAndCountedAsIntent() {
        var display = display("amount", 100);
        var intents = new ArrayList<String>();
        var changed = BizDataPendingService.mergePendingRows(display, intents, Map.of("amount", 200),
                Map.of(), TYPES);
        assertTrue(changed);
        assertEquals(200, display.get("amount"));
        assertEquals(List.of("amount"), intents);
    }

    @Test
    void equalValueInDifferentFormsIsSkipped() {
        //前端提交的字符串形态与暂存里的原生类型归一化后等值：不算变更、不进意图、通过后不会虚假落日志
        var display = display("amount", new BigDecimal("9.90"), "qty", 2, "arrived", "2026-09-05 10:32:00");
        var intents = new ArrayList<String>();
        var changed = BizDataPendingService.mergePendingRows(display, intents,
                row("amount", "9.9", "qty", "2", "arrived", "2026-09-05T10:32:00.000"), Map.of(), TYPES);
        assertFalse(changed);
        assertEquals(List.of(), intents);
        //展示形态保持原值：等值不覆盖，避免把原生类型搅成字符串形态回写
        assertEquals(new BigDecimal("9.90"), display.get("amount"));
    }

    @Test
    void booleanLooseParsePreventsFalseChange() {
        //tinyint(1) 列读出的 1 与前端提交的 true 是同一语义：不抹平会把「没改过」判成已改
        var display = display("done", 1);
        var intents = new ArrayList<String>();
        assertFalse(BizDataPendingService.mergePendingRows(display, intents, row("done", true), Map.of(), TYPES));
        assertTrue(intents.isEmpty());
    }

    @Test
    void subTableReplacesAsAWholeAndIsAlwaysAnIntent() {
        var display = display("detail", List.of(Map.of("id", 100L, "name", "旧行")));
        var intents = new ArrayList<String>();
        List<Map<String, Object>> newRows = List.of(Map.of("name", "新行"));
        var changed = BizDataPendingService.mergePendingRows(display, intents, Map.of(),
                Map.of("detail", newRows), TYPES);
        assertTrue(changed);
        assertSame(newRows, display.get("detail"));
        assertEquals(List.of("detail"), intents);
    }

    @Test
    void emptySubArrayIsAClearIntent() {
        //空数组=「清空明细」的有效意图，必须算变更，否则用户永远删不掉明细
        var display = display("detail", List.of(Map.of("id", 100L)));
        var intents = new ArrayList<String>();
        assertTrue(BizDataPendingService.mergePendingRows(display, intents, Map.of(), Map.of("detail", List.of()), TYPES));
        assertEquals(List.of(), display.get("detail"));
        assertEquals(List.of("detail"), intents);
    }

    @Test
    void mixedSubmitMergesBothMainAndSub() {
        var display = display("amount", 100, "remark", "原备注");
        var intents = new ArrayList<String>();
        var changed = BizDataPendingService.mergePendingRows(display, intents, row("remark", "新备注"),
                Map.of("detail", List.of()), TYPES);
        assertTrue(changed);
        assertEquals("新备注", display.get("remark"));
        assertEquals(100, display.get("amount"));
        assertEquals(List.of("remark", "detail"), intents);
    }

    @Test
    void emptySubmitChangesNothing() {
        var display = display("amount", 100);
        var intents = new ArrayList<String>();
        assertFalse(BizDataPendingService.mergePendingRows(display, intents, Map.of(), Map.of(), TYPES));
    }

    @Test
    void repeatedChangeDoesNotDuplicateIntent() {
        //同一字段跨任务多次提交：意图键去重，intents 语义是「动过的字段集合」
        var display = display("amount", 100);
        var intents = new ArrayList<String>();
        assertTrue(BizDataPendingService.mergePendingRows(display, intents, row("amount", 200), Map.of(), TYPES));
        assertTrue(BizDataPendingService.mergePendingRows(display, intents, row("amount", 300), Map.of(), TYPES));
        assertEquals(List.of("amount"), intents);
        assertEquals(300, display.get("amount"));
    }

    // ===================== 写回载荷提取 =====================

    @Test
    void payloadTakesOnlyIntentKeys() {
        //展示形态含发起时的业务行快照 key（remark）：未提交它就不许写回，否则覆盖审批期间他人直改的值
        var display = display("amount", 200, "remark", "审批期间被他人直改", "detail", List.of());
        var payload = BizDataPendingService.extractPendingPayload(display, List.of("amount"));
        assertEquals(1, payload.size());
        assertEquals(200, payload.get("amount"));
        assertFalse(payload.containsKey("remark"));
        assertFalse(payload.containsKey("detail"));
    }

    @Test
    void payloadKeepsAllIntentKeysInOrder() {
        var display = display("amount", 200, "remark", "备注", "detail", List.of(Map.of("name", "行")));
        var payload = BizDataPendingService.extractPendingPayload(display, List.of("remark", "amount", "detail"));
        assertEquals(List.of("remark", "amount", "detail"), new ArrayList<>(payload.keySet()));
    }

    @Test
    void payloadSkipsIntentKeyMissingFromDisplay() {
        var payload = BizDataPendingService.extractPendingPayload(display("amount", 200), List.of("gone", "amount"));
        assertEquals(List.of("amount"), new ArrayList<>(payload.keySet()));
    }

    @Test
    void payloadOfNoIntentsIsEmpty() {
        var payload = BizDataPendingService.extractPendingPayload(display("amount", 200), List.of());
        assertTrue(payload.isEmpty());
    }

    /**
     * 造展示形态 Map（保持插入顺序）
     *
     * @param kv 键值对（key1, value1, key2, value2, ...）
     * @return 可变 Map
     */
    private static Map<String, Object> display(Object... kv) {
        return new LinkedHashMap<>(row(kv));
    }

    /**
     * 造普通 Map（保持插入顺序）
     *
     * @param kv 键值对（key1, value1, key2, value2, ...）
     * @return 可变 Map
     */
    private static Map<String, Object> row(Object... kv) {
        var map = new LinkedHashMap<String, Object>();
        for (var i = 0; i < kv.length; i += 2) {
            map.put((String) kv[i], kv[i + 1]);
        }
        return map;
    }
}

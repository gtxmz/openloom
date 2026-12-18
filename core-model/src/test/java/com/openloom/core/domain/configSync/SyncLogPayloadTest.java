package com.openloom.core.domain.configSync;

import com.openloom.common.utils.JsonUtils;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 同步记录结果摘要测试：逐行状态到汇总计数的折算、明细 JSON 的截断与提示项序列化。
 * <p>
 * 明细存主表 JSON 字段，单次全量同步可能上万行，截断口径与「SAME 不计入任何计数」是审计数字可信的前提。
 */
class SyncLogPayloadTest {

    @Test
    void applyCountsRowsByStatus() {
        var result = new SyncApplyResult();
        result.setSuccess(true);
        result.setMessage("同步完成");
        result.getItems().add(item(SyncPreviewStatus.CREATE));
        result.getItems().add(item(SyncPreviewStatus.UPDATE));
        result.getItems().add(item(SyncPreviewStatus.DELETE));
        result.getItems().add(item(SyncPreviewStatus.SAME));
        result.getItems().add(item(SyncPreviewStatus.CONFLICT));

        var payload = SyncLogPayload.ofApply(result);

        assertTrue(payload.isSuccess());
        assertEquals(5, payload.getObjectCount());
        assertEquals(1, payload.getCreatedCount());
        assertEquals(1, payload.getUpdatedCount());
        assertEquals(1, payload.getDeletedCount());
        assertEquals(1, payload.getFailedCount());
        assertEquals("同步完成", payload.getMessage());
    }

    @Test
    void applyAppendsBlockReasonsWhenFailed() {
        var result = new SyncApplyResult();
        result.setSuccess(false);
        result.setMessage("预检未通过，本次同步已取消");
        var blocker = item(SyncPreviewStatus.MISSING_DICT);
        blocker.setMessage("字典缺失：order_status");
        result.getItems().add(blocker);

        var payload = SyncLogPayload.ofApply(result);

        assertFalse(payload.isSuccess());
        assertTrue(payload.getMessage().startsWith("预检未通过"), payload.getMessage());
        assertTrue(payload.getMessage().contains("字典缺失：order_status"), payload.getMessage());
        assertEquals(1, payload.getFailedCount());
    }

    @Test
    void applyTruncatesDetailRows() {
        var result = new SyncApplyResult();
        result.setSuccess(true);
        for (int i = 0; i <= SyncLogPayload.MAX_DETAIL_ROWS; i++) {
            result.getItems().add(item(SyncPreviewStatus.CREATE));
        }

        var payload = SyncLogPayload.ofApply(result);
        var detail = parse(payload.getDetail());

        // 计数按真实行数，明细只保留前 MAX 行并标记截断
        assertEquals(SyncLogPayload.MAX_DETAIL_ROWS + 1, payload.getObjectCount());
        assertEquals(SyncLogPayload.MAX_DETAIL_ROWS, ((List<?>) detail.get("items")).size());
        assertEquals(Boolean.TRUE, detail.get("truncated"));
    }

    @Test
    void applyKeepsFileNameForImport() {
        var result = new SyncApplyResult();
        result.setSuccess(true);
        result.getItems().add(item(SyncPreviewStatus.CREATE));

        var payload = SyncLogPayload.ofApply(result, "import-20261029.json");
        var detail = parse(payload.getDetail());

        assertEquals("import-20261029.json", detail.get("fileName"));
        assertEquals(Boolean.FALSE, detail.get("truncated"));
    }

    @Test
    void applySerializesWarningsWithLimit() {
        var result = new SyncApplyResult();
        result.setSuccess(true);
        result.setWarnings(new ArrayList<>(Collections.nCopies(SyncLogPayload.MAX_WARNINGS + 10, "物理表同步失败")));

        var payload = SyncLogPayload.ofApply(result);

        // 提示项是 JSON 数组（不是对象），直接按 List 解析
        assertEquals(SyncLogPayload.MAX_WARNINGS, ((List<?>) JsonUtils.deserialize(payload.getWarnings())).size());
    }

    @Test
    void applyLeavesWarningsNullWhenEmpty() {
        var payload = SyncLogPayload.ofApply(new SyncApplyResult());

        assertNull(payload.getWarnings());
    }

    @Test
    void exportCarriesFileAndObjects() {
        var result = new SyncExportResult();
        result.setFileName("export-20261029.json");
        result.setObjectCount(12);
        result.setMessage("导出完成");
        result.getObjects().add(SyncExportObject.of(SyncObjectKind.DICT, 5));
        result.getObjects().add(SyncExportObject.of(SyncObjectKind.BIZ_VIEW, 7));

        var payload = SyncLogPayload.ofExport(result);
        var detail = parse(payload.getDetail());

        assertTrue(payload.isSuccess());
        assertEquals(12, payload.getObjectCount());
        assertEquals("export-20261029.json", detail.get("fileName"));
        var objects = (List<?>) detail.get("objects");
        assertEquals(2, objects.size());
        assertEquals("DICT", ((Map<?, ?>) objects.get(0)).get("kind"));
        assertEquals(5, ((Map<?, ?>) objects.get(0)).get("count"));
    }

    @Test
    void bootstrapCarriesTableRows() {
        var result = new SyncBootstrapResult();
        result.setMessage("初始化清零完成");
        result.addItem(SyncBootstrapItem.of(SyncObjectKind.DICT, false, "sys_dict", 10));
        result.addItem(SyncBootstrapItem.of(SyncObjectKind.BIZ_VIEW, true, "sys_biz_view_version", 5));

        var payload = SyncLogPayload.ofBootstrap(result);
        var detail = parse(payload.getDetail());

        assertTrue(payload.isSuccess());
        assertEquals(2, payload.getObjectCount());
        assertEquals(2, ((List<?>) detail.get("items")).size());
        assertEquals(15L, ((Number) detail.get("totalRows")).longValue());
    }

    @Test
    void failureTruncatesMessage() {
        var payload = SyncLogPayload.ofFailure(new IllegalStateException("x".repeat(SyncLogPayload.MAX_MESSAGE + 50)));

        assertFalse(payload.isSuccess());
        assertEquals(SyncLogPayload.MAX_MESSAGE, payload.getMessage().length());
        assertNull(payload.getDetail());
    }

    @Test
    void failureFallsBackToExceptionTypeWhenMessageBlank() {
        var payload = SyncLogPayload.ofFailure(new IllegalStateException());

        assertEquals("IllegalStateException", payload.getMessage());
    }

    @Test
    void actionLabelsAreStable() {
        assertEquals("导出同步包", SyncLogAction.EXPORT.getLabel());
        assertEquals("在线同步", SyncLogAction.EXECUTE.getLabel());
        assertEquals("接收同步", SyncLogAction.RECEIVE.getLabel());
        assertEquals("离线包应用", SyncLogAction.IMPORT.getLabel());
        assertEquals("初始化清零", SyncLogAction.RESET.getLabel());
    }

    /**
     * 构造指定状态的行结果
     *
     * @param status 目标状态
     * @return 行结果
     */
    private static SyncPreviewItem item(SyncPreviewStatus status) {
        var item = new SyncPreviewItem();
        item.setStatus(status);
        return item;
    }

    /**
     * 解析明细 JSON
     *
     * @param json JSON 字符串
     * @return 解析后的 Map
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> parse(String json) {
        return (Map<String, Object>) JsonUtils.deserialize(json);
    }
}

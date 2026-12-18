package com.openloom.core.service.impl.bizData;

import com.openloom.common.utils.JsonUtils;
import com.openloom.core.domain.bizDesign.SysBizDataModelEntity;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import com.openloom.core.domain.flow.BizDataChangeDiff;
import com.openloom.core.domain.flow.BizDataPendingEdit;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.bizData.BizDataService;

/**
 * 编辑流程「编辑批次」的纯逻辑测试：批次采集（{@link BizDataService#collectPendingDiff}）、
 * 字段级 diff（{@link BizDataService#diffFields}）、批次 JSON 解析（{@link BizDataService#parsePendingEdits}）
 * 与逐批日志重建（{@link BizDataService#buildPendingLogs}）。
 *
 * <p>这套逻辑决定「谁改的记谁」：批次 diff 的旧值必须是合并前的承接值（A 批=业务行原值、B 批=A 批的值），
 * 漏采批次会让修改丢失归属、多采批次（归一化同值仍采）会在通过时留下假记录；
 * 批次 JSON 在暂存列里跨请求存取，round-trip 语义（编辑人/时刻/差量）必须在不连库的情况下钉死。</p>
 */
class PendingEditBatchTest {
    /**
     * 主表字段白名单（覆盖测试用到的类型：数值/布尔/文本/日期时间）
     */
    private static final Map<String, SysBizDataModelFieldEntity> FIELDS =
            fieldsOf("amount", "金额", "DECIMAL", "qty", "数量", "INTEGER", "done", "完成", "BOOLEAN",
                    "remark", "备注", "TEXT", "arrived", "到达", "DATETIME");
    private static final Map<String, SysBizDataModelEntity> SUB_MODELS = Map.of("detail", subModel("detail", "明细"));
    private static final Map<String, Map<String, SysBizDataModelFieldEntity>> SUB_FIELDS =
            Map.of("detail", fieldsOf("name", "名称", "TEXT", "qty", "数量", "INTEGER"));
    private static final Map<String, List<Map<String, Object>>> NO_SUBS = Map.of();

    // ===================== 批次采集 =====================

    @Test
    void firstEditCollectsBatchWithFullDiff() {
        var before = display("amount", 100, "remark", "原备注");
        var diff = BizDataRowSupport.collectPendingDiff(before, row("amount", 200), NO_SUBS, SUB_MODELS, SUB_FIELDS, FIELDS);
        assertNotNull(diff);
        assertEquals(1, diff.getFields().size());
        assertEquals(List.of(), diff.getSubs());
        var field = diff.getFields().get(0);
        assertEquals("amount", field.getFieldKey());
        assertEquals("金额", field.getFieldName());
        assertEquals("100", field.getOldValue());
        assertEquals("200", field.getNewValue());
    }

    @Test
    void equalValueInDifferentFormsCollectsNoBatch() {
        //前端提交的字符串形态与暂存里的原生类型归一化后等值：不算变更，不产批次（否则通过时留下假记录）
        var before = display("amount", new BigDecimal("9.90"), "arrived", "2026-09-05 10:32:00");
        assertNull(BizDataRowSupport.collectPendingDiff(before, row("amount", "9.9", "arrived", "2026-09-05T10:32:00.000"),
                NO_SUBS, SUB_MODELS, SUB_FIELDS, FIELDS));
    }

    @Test
    void booleanLooseParseCollectsNoBatch() {
        //字符串 "1" 与布尔 true 是同一语义（BOOLEAN 宽松解析 1/0）：不抹平会把「没改过」判成已改
        var before = display("done", "1");
        assertNull(BizDataRowSupport.collectPendingDiff(before, row("done", true), NO_SUBS, SUB_MODELS, SUB_FIELDS, FIELDS));
    }

    @Test
    void sameFieldInTwoBatchesCarriesValueOver() {
        //A 批与 B 批各留一条：A 的 newValue 是 B 的 oldValue（承接关系必须成立，否则两条记录拼不出一条连续历史）
        var diffA = BizDataRowSupport.collectPendingDiff(display("amount", 100), row("amount", 200),
                NO_SUBS, SUB_MODELS, SUB_FIELDS, FIELDS);
        var diffB = BizDataRowSupport.collectPendingDiff(display("amount", 200), row("amount", 300),
                NO_SUBS, SUB_MODELS, SUB_FIELDS, FIELDS);
        assertEquals("100", diffA.getFields().get(0).getOldValue());
        assertEquals("200", diffA.getFields().get(0).getNewValue());
        assertEquals("200", diffB.getFields().get(0).getOldValue());
        assertEquals("300", diffB.getFields().get(0).getNewValue());
    }

    @Test
    void subTableReplaceCollectsSubBatch() {
        var before = display("detail", List.of(Map.of("name", "旧行", "qty", 1)));
        var diff = BizDataRowSupport.collectPendingDiff(before, Map.of(),
                Map.of("detail", List.of(Map.of("name", "新行", "qty", 2))), SUB_MODELS, SUB_FIELDS, FIELDS);
        assertNotNull(diff);
        assertTrue(diff.getFields().isEmpty());
        assertEquals(1, diff.getSubs().size());
        var sub = diff.getSubs().get(0);
        assertEquals("detail", sub.getSubModelCode());
        assertEquals("明细", sub.getSubModelName());
        assertEquals("旧行", sub.getOldValue().get(0).get("name"));
        assertEquals("新行", sub.getNewValue().get(0).get("name"));
    }

    @Test
    void unchangedSubTableCollectsNoBatch() {
        //子表整体替换在合并语义里恒算意图，但内容口径判等后不产批次（与单条日志的子表 diff 口径一致）
        var before = display("detail", List.of(Map.of("name", "行", "qty", 2)));
        assertNull(BizDataRowSupport.collectPendingDiff(before, Map.of(),
                Map.of("detail", List.of(Map.of("name", "行", "qty", "2"))), SUB_MODELS, SUB_FIELDS, FIELDS));
    }

    @Test
    void emptySubArrayIsClearBatch() {
        //空数组=「清空明细」的有效批次：不算出来用户永远看不到明细清空这条记录
        var before = display("detail", List.of(Map.of("name", "旧行")));
        var diff = BizDataRowSupport.collectPendingDiff(before, Map.of(),
                Map.of("detail", List.of()), SUB_MODELS, SUB_FIELDS, FIELDS);
        assertNotNull(diff);
        assertEquals(1, diff.getSubs().size());
        assertEquals(1, diff.getSubs().get(0).getOldValue().size());
        assertEquals(List.of(), diff.getSubs().get(0).getNewValue());
    }

    // ===================== 字段级 diff =====================

    @Test
    void diffFieldsFallsBackToKeyWhenFieldMetaMissing() {
        var diffs = BizDataRowSupport.diffFields(Map.of(), row("extra", "y"), row("extra", "x"));
        assertEquals(1, diffs.size());
        assertEquals("extra", diffs.get(0).getFieldKey());
        assertEquals("extra", diffs.get(0).getFieldName());
        assertEquals("x", diffs.get(0).getOldValue());
        assertEquals("y", diffs.get(0).getNewValue());
    }

    @Test
    void blankAndNullAreEqualInDiff() {
        //空串与 null 归一化后同为 null：不算变更
        assertTrue(BizDataRowSupport.diffFields(FIELDS, row("remark", ""), row("remark", null)).isEmpty());
    }

    // ===================== 批次 JSON 解析 =====================

    @Test
    void parseEditsHandlesEmptyAndBrokenJson() {
        assertTrue(BizDataPendingService.parsePendingEdits(null).isEmpty());
        assertTrue(BizDataPendingService.parsePendingEdits("").isEmpty());
        assertTrue(BizDataPendingService.parsePendingEdits("[]").isEmpty());
        assertTrue(BizDataPendingService.parsePendingEdits("{broken").isEmpty());
    }

    @Test
    void editsJsonRoundTripKeepsEditorTimeIpAndDiff() {
        var time = LocalDateTime.of(2026, 10, 9, 14, 30, 25);
        var parsed = BizDataPendingService.parsePendingEdits(
                JsonUtils.serialize(List.of(editOf(1001L, time, "10.0.0.1", amountDiff("100", "200")))));
        assertEquals(1, parsed.size());
        var item = parsed.get(0);
        assertEquals(1001L, item.getEditorId());
        assertEquals(time, item.getTime());
        assertEquals("10.0.0.1", item.getIp());
        assertEquals("amount", item.getDiff().getFields().get(0).getFieldKey());
        assertEquals("200", item.getDiff().getFields().get(0).getNewValue());
    }

    // ===================== 逐批日志重建 =====================

    @Test
    void buildLogsTakesEditorAsCreatorAndFillsScope() {
        var time = LocalDateTime.of(2026, 10, 9, 14, 30, 25);
        var logs = BizDataPendingService.buildPendingLogs(7L, 8L, 9L,
                List.of(editOf(1001L, time, "10.0.0.1", amountDiff("100", "200"))));
        assertEquals(1, logs.size());
        var log = logs.get(0);
        assertEquals(7L, log.getModelId());
        assertEquals(8L, log.getDataId());
        assertEquals(9L, log.getInstanceId());
        assertEquals(1001L, log.getCreateBy());
        assertEquals(time, log.getCreateTime());
        assertEquals("10.0.0.1", log.getCreateIp());
        BizDataChangeDiff diff = JsonUtils.deserialize(log.getDiff(), BizDataChangeDiff.class);
        assertEquals("amount", diff.getFields().get(0).getFieldKey());
        assertEquals("100", diff.getFields().get(0).getOldValue());
    }

    @Test
    void buildLogsSkipsNullDiffAndKeepsBatchOrder() {
        var noDiff = new BizDataPendingEdit();
        noDiff.setEditorId(2L);
        var logs = BizDataPendingService.buildPendingLogs(1L, 2L, 3L, List.of(
                editOf(1001L, LocalDateTime.of(2026, 10, 9, 10, 0), "10.0.0.1", amountDiff("100", "200")),
                noDiff,
                editOf(1002L, LocalDateTime.of(2026, 10, 9, 11, 0), "10.0.0.2", amountDiff("200", "300"))));
        assertEquals(2, logs.size());
        assertEquals(1001L, logs.get(0).getCreateBy());
        assertEquals(1002L, logs.get(1).getCreateBy());
    }

    @Test
    void snapshotRowsDefendsNonListValue() {
        assertEquals(2, BizDataAuditService.snapshotRows(List.of(Map.of("a", 1), Map.of("b", 2))).size());
        assertTrue(BizDataAuditService.snapshotRows(null).isEmpty());
        assertTrue(BizDataAuditService.snapshotRows("text").isEmpty());
    }

    /**
     * 造批次记录
     *
     * @param editorId 编辑人
     * @param time     编辑时刻
     * @param ip       编辑IP
     * @param diff     本批差量
     * @return 批次记录
     */
    private static BizDataPendingEdit editOf(Long editorId, LocalDateTime time, String ip, BizDataChangeDiff diff) {
        var edit = new BizDataPendingEdit();
        edit.setEditorId(editorId);
        edit.setTime(time);
        edit.setIp(ip);
        edit.setDiff(diff);
        return edit;
    }

    /**
     * 造单字段差量（amount 列）
     *
     * @param oldValue 旧值
     * @param newValue 新值
     * @return 差量
     */
    private static BizDataChangeDiff amountDiff(String oldValue, String newValue) {
        var item = new BizDataChangeDiff.FieldDiff();
        item.setFieldKey("amount");
        item.setFieldName("金额");
        item.setOldValue(oldValue);
        item.setNewValue(newValue);
        var diff = new BizDataChangeDiff();
        diff.setFields(List.of(item));
        diff.setSubs(List.of());
        return diff;
    }

    /**
     * 造展示形态 Map（保持插入顺序，可变）
     *
     * @param kv 键值对（key1, value1, key2, value2, ...）
     * @return 可变 Map
     */
    private static Map<String, Object> display(Object... kv) {
        return new LinkedHashMap<>(row(kv));
    }

    /**
     * 造普通 Map（保持插入顺序，可变）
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

    /**
     * 造字段白名单（fieldKey, name, type 三个一组）
     *
     * @param kv 字段三元组序列
     * @return fieldKey→字段实体
     */
    private static Map<String, SysBizDataModelFieldEntity> fieldsOf(Object... kv) {
        var map = new LinkedHashMap<String, SysBizDataModelFieldEntity>();
        for (var i = 0; i < kv.length; i += 3) {
            var field = new SysBizDataModelFieldEntity();
            field.setFieldKey((String) kv[i]);
            field.setName((String) kv[i + 1]);
            field.setType((String) kv[i + 2]);
            map.put(field.getFieldKey(), field);
        }
        return map;
    }

    /**
     * 造子表模型
     *
     * @param code 模型code
     * @param name 模型名称
     * @return 子表模型
     */
    private static SysBizDataModelEntity subModel(String code, String name) {
        var sub = new SysBizDataModelEntity();
        sub.setCode(code);
        sub.setName(name);
        return sub;
    }
}

package com.openloom.core.domain.configSync;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * 同步摘要测试：差异判定只依赖内容哈希，因此摘要口径必须满足三点——
 * 审计字段不参与、从属行（模型字段）的增删改影响父对象、版本内容或版本号集合变化影响对象。
 */
class ConfigSyncDigestTest {

    @Test
    void auditFieldsDoNotAffectDigest() {
        var left = modelRow("订单模型");
        left.put("createBy", 1L);
        left.put("updateTime", "2026-10-28 09:00:00");
        var right = modelRow("订单模型");
        right.put("createBy", 2L);
        right.put("updateTime", "2026-10-29 18:00:00");
        right.put("updateIp", "10.0.0.1");

        assertEquals(digest().rowDigest(left), digest().rowDigest(right), "审计字段差异不应产生摘要差异");
    }

    @Test
    void contentValueAffectsDigest() {
        assertNotEquals(digest().rowDigest(modelRow("订单模型")), digest().rowDigest(modelRow("订单模型2")),
                "名称变化应改变摘要");
    }

    @Test
    void fieldChangesAffectModelDigest() {
        var model = modelRow("订单模型");
        var twoFields = List.of(fieldRow("orderNo", "订单号"), fieldRow("amount", "金额"));
        var sameFields = List.of(fieldRow("orderNo", "订单号"), fieldRow("amount", "金额"));
        var renamed = List.of(fieldRow("orderNo", "订单号"), fieldRow("amount", "订单金额"));
        var added = List.of(fieldRow("orderNo", "订单号"), fieldRow("amount", "金额"), fieldRow("remark", "备注"));
        var removed = List.of(fieldRow("orderNo", "订单号"));

        var baseline = digest().objectDigest(SyncObjectKind.DATA_MODEL, model, List.of(), twoFields);
        assertEquals(baseline, digest().objectDigest(SyncObjectKind.DATA_MODEL, model, List.of(), sameFields),
                "字段集合相同应得到同一摘要");
        assertNotEquals(baseline, digest().objectDigest(SyncObjectKind.DATA_MODEL, model, List.of(), renamed),
                "字段改名应改变模型摘要");
        assertNotEquals(baseline, digest().objectDigest(SyncObjectKind.DATA_MODEL, model, List.of(), added),
                "新增字段应改变模型摘要");
        assertNotEquals(baseline, digest().objectDigest(SyncObjectKind.DATA_MODEL, model, List.of(), removed),
                "删除字段应改变模型摘要");
    }

    @Test
    void fieldOrderDoesNotAffectModelDigest() {
        var model = modelRow("订单模型");
        var ordered = new ArrayList<>(List.of(fieldRow("orderNo", "订单号"), fieldRow("amount", "金额")));
        var reversed = new ArrayList<>(List.of(fieldRow("amount", "金额"), fieldRow("orderNo", "订单号")));

        assertEquals(digest().objectDigest(SyncObjectKind.DATA_MODEL, model, List.of(), ordered),
                digest().objectDigest(SyncObjectKind.DATA_MODEL, model, List.of(), reversed),
                "字段读取顺序不同不应产生摘要差异");
    }

    @Test
    void versionContentChangeAffectsObjectDigest() {
        var view = viewRow();
        var left = List.of(versionRow(1, "{\"nodes\":[]}"), versionRow(2, "{\"nodes\":[{\"type\":\"start\"}]}"));
        var right = List.of(versionRow(1, "{\"nodes\":[]}"), versionRow(2, "{\"nodes\":[{\"type\":\"end\"}]}"));

        assertNotEquals(digest().objectDigest(SyncObjectKind.BIZ_VIEW, view, left, List.of()),
                digest().objectDigest(SyncObjectKind.BIZ_VIEW, view, right, List.of()),
                "某个版本的内容变化应改变对象摘要");
    }

    @Test
    void extraVersionAffectsObjectDigest() {
        var view = viewRow();
        var oneVersion = List.of(versionRow(1, "{\"nodes\":[]}"));
        var twoVersions = List.of(versionRow(1, "{\"nodes\":[]}"), versionRow(2, "{\"nodes\":[]}"));

        assertNotEquals(digest().objectDigest(SyncObjectKind.BIZ_VIEW, view, oneVersion, List.of()),
                digest().objectDigest(SyncObjectKind.BIZ_VIEW, view, twoVersions, List.of()),
                "版本号多出应改变对象摘要");
    }

    @Test
    void versionOrderDoesNotAffectObjectDigest() {
        var view = viewRow();
        var ascending = new ArrayList<>(List.of(versionRow(1, "{\"nodes\":[]}"), versionRow(2, "{\"nodes\":[]}")));
        var descending = new ArrayList<>(List.of(versionRow(2, "{\"nodes\":[]}"), versionRow(1, "{\"nodes\":[]}")));

        assertEquals(digest().objectDigest(SyncObjectKind.BIZ_VIEW, view, ascending, List.of()),
                digest().objectDigest(SyncObjectKind.BIZ_VIEW, view, descending, List.of()),
                "版本行读取顺序不同不应产生摘要差异");
    }

    @Test
    void dictItemChangesAffectDictDigest() {
        var dict = dictRow("order_status", "订单状态");
        var items = List.of(dictItemRow(1L, "0", "待付款"), dictItemRow(1L, "1", "已付款"));
        var reordered = List.of(dictItemRow(1L, "1", "已付款"), dictItemRow(1L, "0", "待付款"));
        var renamed = List.of(dictItemRow(1L, "0", "待支付"), dictItemRow(1L, "1", "已付款"));
        var added = List.of(dictItemRow(1L, "0", "待付款"), dictItemRow(1L, "1", "已付款"),
                dictItemRow(1L, "2", "已发货"));
        var removed = List.of(dictItemRow(1L, "0", "待付款"));

        var baseline = digest().objectDigest(SyncObjectKind.DICT, dict, List.of(), items);
        assertEquals(baseline, digest().objectDigest(SyncObjectKind.DICT, dict, List.of(), reordered),
                "字典项读取顺序不同不应产生摘要差异");
        assertNotEquals(baseline, digest().objectDigest(SyncObjectKind.DICT, dict, List.of(), renamed),
                "字典项改名应改变字典摘要");
        assertNotEquals(baseline, digest().objectDigest(SyncObjectKind.DICT, dict, List.of(), added),
                "新增字典项应改变字典摘要");
        assertNotEquals(baseline, digest().objectDigest(SyncObjectKind.DICT, dict, List.of(), removed),
                "删除字典项应改变字典摘要");
    }

    @Test
    void versionRowsIgnoredForVersionlessKind() {
        var module = new LinkedHashMap<String, Object>();
        module.put("id", 5L);
        module.put("name", "订单模块");
        var versions = List.of(versionRow(1, "{\"nodes\":[]}"));

        assertEquals(digest().objectDigest(SyncObjectKind.BIZ_MODULE, module, List.of(), List.of()),
                digest().objectDigest(SyncObjectKind.BIZ_MODULE, module, versions, List.of()),
                "无版本管理的对象不应受版本行影响");
    }

    @Test
    void mapInsertionOrderDoesNotAffectDigest() {
        var left = new LinkedHashMap<String, Object>();
        left.put("id", 1L);
        left.put("code", "order");
        left.put("name", "订单模型");
        var right = new LinkedHashMap<String, Object>();
        right.put("name", "订单模型");
        right.put("code", "order");
        right.put("id", 1L);

        assertEquals(digest().rowDigest(left), digest().rowDigest(right), "键顺序不同不应产生摘要差异");
    }

    /**
     * 构造被测摘要组件（行映射器为无状态实现，直接注入即可）
     *
     * @return 摘要组件
     */
    private ConfigSyncDigest digest() {
        var digest = new ConfigSyncDigest();
        inject(digest, "rowMapper", new ConfigSyncRowMapper());
        return digest;
    }

    /**
     * 反射注入私有依赖
     *
     * @param target 目标对象
     * @param name   字段名
     * @param value  字段值
     */
    private static void inject(Object target, String name, Object value) {
        try {
            Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String, Object> modelRow(String name) {
        var row = new LinkedHashMap<String, Object>();
        row.put("id", 1L);
        row.put("code", "order");
        row.put("name", name);
        return row;
    }

    private Map<String, Object> viewRow() {
        var row = new LinkedHashMap<String, Object>();
        row.put("id", 1001L);
        row.put("code", "order_view");
        row.put("name", "订单视图");
        return row;
    }

    private Map<String, Object> fieldRow(String fieldKey, String fieldName) {
        var row = new LinkedHashMap<String, Object>();
        row.put("id", (long) fieldKey.hashCode());
        row.put("modelId", 1L);
        row.put("fieldKey", fieldKey);
        row.put("fieldName", fieldName);
        return row;
    }

    private Map<String, Object> dictRow(String code, String name) {
        var row = new LinkedHashMap<String, Object>();
        row.put("id", 1L);
        row.put("code", code);
        row.put("name", name);
        return row;
    }

    private Map<String, Object> dictItemRow(Long dictId, String value, String name) {
        var row = new LinkedHashMap<String, Object>();
        row.put("id", 8000L + Math.abs(value.hashCode() % 1000));
        row.put("dictId", dictId);
        row.put("value", value);
        row.put("name", name);
        return row;
    }

    private Map<String, Object> versionRow(int version, String definition) {
        var row = new LinkedHashMap<String, Object>();
        row.put("id", 2000L + version);
        row.put("viewId", 1001L);
        row.put("version", version);
        row.put("definition", definition);
        return row;
    }
}

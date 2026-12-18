package com.openloom.core.domain.configSync;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 依赖闭包测试：在线组件编码通道（页面/视图引用 {@code x-online-{code}} 自动带出组件）。
 * <p>
 * 闭包判定只读源侧快照，用反射构造 {@code Snapshot} 直接驱动，不为测试放宽生产可见性。
 */
class ConfigSyncClosureTest {

    @Test
    void viewPullsReferencedOnlineCompIntoClosure() throws Exception {
        var viewRow = viewRow(1001L, "order_view", "{\"children\":[{\"type\":\"x-online-order_widget\"}]}");
        var compRow = onlineCompRow(7001L, "order_widget");
        var snapshot = snapshot(
                Map.of(SyncObjectKind.BIZ_VIEW, Map.of(1001L, viewRow),
                        SyncObjectKind.ONLINE_COMP, Map.of(7001L, compRow)),
                Map.of("order_view", 1001L, "order_widget", 7001L),
                Map.of("order_widget", 7001L));

        var closure = closure(snapshot, List.of(ref(SyncObjectKind.BIZ_VIEW, 1001L)));

        assertTrue(selected(closure, SyncObjectKind.ONLINE_COMP).contains(7001L),
                "页面/视图引用的在线组件应自动进包");
        assertTrue(configRefIds(closure).contains(7001L), "组件 ID 应进入引用集合供正式区做依赖存在性校验");
    }

    @Test
    void unknownOnlineCompCodeIsWarned() throws Exception {
        var viewRow = viewRow(1001L, "order_view", "{\"children\":[{\"type\":\"x-online-missing_widget\"}]}");
        var snapshot = snapshot(
                Map.of(SyncObjectKind.BIZ_VIEW, Map.of(1001L, viewRow)),
                Map.of("order_view", 1001L),
                Map.of());

        var closure = closure(snapshot, List.of(ref(SyncObjectKind.BIZ_VIEW, 1001L)));

        assertTrue(selected(closure, SyncObjectKind.ONLINE_COMP).isEmpty());
        assertTrue(warnings(closure).stream().anyMatch(w -> w.contains("missing_widget")
                        && w.contains("测试区不存在该组件编码")),
                "测试区没有该编码时应提示，由正式区预检兜底可用性");
    }

    @Test
    void onlineCompRowsDoNotScanPinnedViewRefs() throws Exception {
        //组件 meta 是任意 JSON：其中的 {code, version} 不代表钉住视图，误扫会把无关视图拖进包
        var compRow = onlineCompRow(7001L, "order_widget");
        compRow.put("meta", "{\"props\":{\"code\":\"order_view\",\"version\":2}}");
        var snapshot = snapshot(
                Map.of(SyncObjectKind.ONLINE_COMP, Map.of(7001L, compRow)),
                Map.of("order_view", 1001L),
                Map.of("order_widget", 7001L));

        var closure = closure(snapshot, List.of(ref(SyncObjectKind.ONLINE_COMP, 7001L)));

        assertTrue(selected(closure, SyncObjectKind.BIZ_VIEW).isEmpty(), "组件行不应带出视图");
        assertTrue(warnings(closure).isEmpty(), "组件行不应产生钉版本告警");
    }

    @Test
    void duplicateOnlineCompCodesOnSourceAreWarned() throws Exception {
        var first = onlineCompRow(7001L, "order_widget");
        var second = onlineCompRow(7002L, "order_widget");
        var snapshot = snapshot(
                Map.of(SyncObjectKind.ONLINE_COMP, Map.of(7001L, first, 7002L, second)),
                Map.of("order_widget", 7001L),
                Map.of("order_widget", 7001L));

        var closure = closure(snapshot, List.of(ref(SyncObjectKind.ONLINE_COMP, 7001L)));

        assertTrue(warnings(closure).stream().anyMatch(w -> w.contains("重复的在线组件编码")),
                "测试区同编码多 ID 时应提示（正式区另有阻断兜底）");
        assertEquals(1, warnings(closure).size());
        assertFalse(warnings(closure).get(0).isEmpty());
    }

    /**
     * 构造视图行
     *
     * @param id     视图 ID
     * @param code   视图编码
     * @param schema 视图内容 JSON
     * @return 视图行
     */
    private static Map<String, Object> viewRow(Long id, String code, String schema) {
        var row = new LinkedHashMap<String, Object>();
        row.put("id", id);
        row.put("code", code);
        row.put("schema", schema);
        return row;
    }

    /**
     * 构造在线组件行
     *
     * @param id   组件 ID
     * @param code 组件编码
     * @return 组件行
     */
    private static Map<String, Object> onlineCompRow(Long id, String code) {
        var row = new LinkedHashMap<String, Object>();
        row.put("id", id);
        row.put("code", code);
        row.put("name", "订单组件");
        return row;
    }

    /**
     * 构造源侧快照（未声明的类型按空集合补齐，与真实加载口径一致）
     *
     * @param mainRows           对象类型 → ID → 主表行
     * @param viewIdByCode       视图编码 → 视图 ID
     * @param onlineCompIdByCode 在线组件编码 → 组件 ID
     * @return 快照对象
     */
    private static Object snapshot(Map<SyncObjectKind, Map<Long, Map<String, Object>>> mainRows,
                                   Map<String, Long> viewIdByCode,
                                   Map<String, Long> onlineCompIdByCode) throws Exception {
        var completeMain = new LinkedHashMap<SyncObjectKind, Map<Long, Map<String, Object>>>();
        var childRows = new LinkedHashMap<SyncObjectKind, Map<Long, List<Map<String, Object>>>>();
        for (var kind : SyncObjectKind.values()) {
            completeMain.put(kind, new LinkedHashMap<>(mainRows.getOrDefault(kind, Map.of())));
            childRows.put(kind, new LinkedHashMap<>());
        }
        var snapshotClass = Class.forName("com.openloom.core.domain.configSync.ConfigSyncPackageBuilder$Snapshot");
        var constructor = snapshotClass.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        return constructor.newInstance(completeMain, childRows, Map.<Long, SyncObjectKind>of(),
                viewIdByCode, Map.<String, Long>of(), onlineCompIdByCode);
    }

    /**
     * 调用依赖闭包计算（测试快照不含版本行，版本行索引传空）
     *
     * @param snapshot 源侧快照
     * @param entries  勾选的入口对象
     * @return 闭包结果
     */
    private static Object closure(Object snapshot, List<SyncItemRef> entries) throws Exception {
        var builder = new ConfigSyncPackageBuilder();
        var field = ConfigSyncPackageBuilder.class.getDeclaredField("rowMapper");
        field.setAccessible(true);
        field.set(builder, new ConfigSyncRowMapper());

        var method = ConfigSyncPackageBuilder.class.getDeclaredMethod(
                "resolveClosure", snapshot.getClass(), List.class, Map.class);
        method.setAccessible(true);
        //测试快照不含版本行，与生产口径一致地传空版本行索引
        return method.invoke(builder, snapshot, entries, Map.of());
    }

    /**
     * 读取闭包中的选中集合
     *
     * @param closure 闭包结果
     * @param kind    对象类型
     * @return 选中 ID
     */
    @SuppressWarnings("unchecked")
    private static Set<Long> selected(Object closure, SyncObjectKind kind) throws Exception {
        var method = closure.getClass().getDeclaredMethod("selected");
        method.setAccessible(true);
        var selected = (Map<SyncObjectKind, Set<Long>>) method.invoke(closure);
        return selected.getOrDefault(kind, Set.of());
    }

    /**
     * 读取闭包中的引用 ID 集合
     *
     * @param closure 闭包结果
     * @return 引用 ID
     */
    @SuppressWarnings("unchecked")
    private static Set<Long> configRefIds(Object closure) throws Exception {
        var method = closure.getClass().getDeclaredMethod("configRefIds");
        method.setAccessible(true);
        return (Set<Long>) method.invoke(closure);
    }

    /**
     * 读取闭包中的提示信息
     *
     * @param closure 闭包结果
     * @return 提示信息
     */
    @SuppressWarnings("unchecked")
    private static List<String> warnings(Object closure) throws Exception {
        var method = closure.getClass().getDeclaredMethod("warnings");
        method.setAccessible(true);
        return new ArrayList<>((List<String>) method.invoke(closure));
    }

    /**
     * 构造勾选条目
     *
     * @param kind 对象类型
     * @param id   对象 ID
     * @return 勾选条目
     */
    private static SyncItemRef ref(SyncObjectKind kind, Long id) {
        var ref = new SyncItemRef();
        ref.setKind(kind);
        ref.setId(id);
        return ref;
    }
}

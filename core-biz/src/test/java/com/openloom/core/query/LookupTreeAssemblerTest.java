package com.openloom.core.query;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.openloom.core.query.LookupTreeAssembler.CHILDREN;
import static com.openloom.core.query.LookupTreeAssembler.LABEL;
import static com.openloom.core.query.LookupTreeAssembler.PARENT_VALUE;
import static com.openloom.core.query.LookupTreeAssembler.VALUE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 层级选项建树钉子：钉住「同级顺序保持查询顺序」「脏数据不炸渲染」「重复取值可感知」。
 * <p>建树结果直接进入前端树组件，孤儿/成环若被当作结构化问题抛错，会让整条选择器不可用，
 * 因此一律降级为根节点并在告警里留痕。</p>
 */
class LookupTreeAssemblerTest {
    /**
     * 构造选项行
     *
     * @param value       取值
     * @param parentValue 父级取值（null 表示根）
     * @param label       显示文本
     * @return 选项行
     */
    private static Map<String, Object> row(Object value, Object parentValue, String label) {
        var row = new LinkedHashMap<String, Object>();
        if (value != null) {
            row.put(VALUE, value);
        }
        if (parentValue != null) {
            row.put(PARENT_VALUE, parentValue);
        }
        if (label != null) {
            row.put(LABEL, label);
        }
        return row;
    }

    /**
     * 取子节点列表（无子节点返回空列表）
     *
     * @param node 节点行
     * @return 子节点列表
     */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> childrenOf(Map<String, Object> node) {
        return node.get(CHILDREN) instanceof List<?> children ? (List<Map<String, Object>>) children : List.of();
    }

    @Test
    void buildsTreeKeepingQueryOrder() {
        var rows = new ArrayList<Map<String, Object>>();
        rows.add(row(1L, null, "华东"));
        rows.add(row(2L, null, "华北"));
        rows.add(row(11L, 1L, "上海"));
        rows.add(row(12L, 1L, "江苏"));

        var warnings = new ArrayList<String>();
        var roots = LookupTreeAssembler.build(rows, warnings);

        assertEquals(2, roots.size());
        assertSame(rows.get(0), roots.get(0), "根节点顺序应与查询顺序一致");
        assertSame(rows.get(1), roots.get(1));
        var east = childrenOf(roots.get(0));
        assertEquals(2, east.size());
        assertEquals("上海", east.get(0).get(LABEL));
        assertEquals("江苏", east.get(1).get(LABEL));
        assertTrue(childrenOf(roots.get(1)).isEmpty());
        assertTrue(warnings.isEmpty(), "合法数据不应告警：" + warnings);
    }

    @Test
    void orphanParentTreatedAsRoot() {
        var warnings = new ArrayList<String>();
        var rows = List.of(row(11L, 99L, "孤儿"));
        var roots = LookupTreeAssembler.build(rows, warnings);
        assertEquals(1, roots.size());
        assertEquals("孤儿", roots.get(0).get(LABEL));
    }

    @Test
    void selfReferenceTreatedAsRoot() {
        var warnings = new ArrayList<String>();
        var roots = LookupTreeAssembler.build(List.of(row(7L, 7L, "自环")), warnings);
        assertEquals(1, roots.size());
        assertTrue(childrenOf(roots.get(0)).isEmpty(), "自引用不得挂到自身");
    }

    @Test
    void cycleTreatedAsRoot() {
        var rows = new ArrayList<Map<String, Object>>();
        rows.add(row("a", "b", "A"));
        rows.add(row("b", "a", "B"));
        var warnings = new ArrayList<String>();
        var roots = LookupTreeAssembler.build(rows, warnings);
        assertEquals(2, roots.size(), "成环节点全部按根处理，不得互相挂载");
        assertTrue(childrenOf(roots.get(0)).isEmpty());
        assertTrue(childrenOf(roots.get(1)).isEmpty());
    }

    @Test
    void duplicateValueKeepsFirstRowAndWarns() {
        var first = row(1L, null, "首条");
        var second = row(1L, null, "重复");
        var warnings = new ArrayList<String>();
        var roots = LookupTreeAssembler.build(new ArrayList<>(List.of(first, second)), warnings);
        assertEquals(1, roots.size());
        assertEquals("首条", roots.get(0).get(LABEL));
        assertTrue(warnings.stream().anyMatch(w -> w.contains("重复")), "重复取值必须告警：" + warnings);
    }

    @Test
    void missingValueDroppedAndWarns() {
        var warnings = new ArrayList<String>();
        var roots = LookupTreeAssembler.build(new ArrayList<>(List.of(row(null, null, "无值"))), warnings);
        assertTrue(roots.isEmpty());
        assertTrue(warnings.stream().anyMatch(w -> w.contains("缺少取值")), "缺少取值必须告警：" + warnings);
    }

    @Test
    void emptyInputReturnsEmptyTree() {
        assertEquals(List.of(), LookupTreeAssembler.build(null, new ArrayList<>()));
        assertEquals(List.of(), LookupTreeAssembler.build(List.of(), new ArrayList<>()));
    }

    @Test
    void numericAndTextValueComparedByText() {
        //跨库取值类型不一（Long/Integer/String），按文本比较才能把父子挂上
        var rows = new ArrayList<Map<String, Object>>();
        rows.add(row(1L, null, "父"));
        rows.add(row(2L, "1", "子"));
        var warnings = new ArrayList<String>();
        var roots = LookupTreeAssembler.build(rows, warnings);
        assertEquals(1, roots.size());
        assertEquals(1, childrenOf(roots.get(0)).size(), "父子取值类型不同也应挂上");
        assertTrue(warnings.isEmpty(), "类型不同不属重复取值：" + warnings);
    }
}

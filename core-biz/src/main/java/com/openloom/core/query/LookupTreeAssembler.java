package com.openloom.core.query;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 选择器层级选项建树器：把带 value/parentValue 的平面行装配为树。
 * <p>与注解式树工具无关——这里的数据是 Map 行，取值列与父级列由查询方案声明、未必是 id/parent_id，
 * 且可能来自外部库，必须容忍脏数据：孤儿（父级不在结果集内）、自引用与成环的节点一律按根处理，
 * 重复取值保留首条并告警，同级节点顺序保持查询返回顺序。</p>
 */
public final class LookupTreeAssembler {
    /**
     * 选项行显示文本列键
     */
    public static final String LABEL = "label";
    /**
     * 选项行取值列键
     */
    public static final String VALUE = "value";
    /**
     * 选项行父级列键
     */
    public static final String PARENT_VALUE = "parentValue";
    /**
     * 选项行子节点列键
     */
    public static final String CHILDREN = "children";

    private LookupTreeAssembler() {
    }

    /**
     * 按 value/parentValue 装配树
     *
     * @param rows     平面选项行（原地补充 children 列）
     * @param warnings 告警收集器
     * @return 根节点列表
     */
    public static List<Map<String, Object>> build(List<Map<String, Object>> rows, List<String> warnings) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        var byValue = new LinkedHashMap<String, Map<String, Object>>(rows.size());
        for (var row : rows) {
            var key = keyOf(row.get(VALUE));
            if (key == null) {
                warnings.add("选项行缺少取值列，已丢弃");
                continue;
            }
            if (byValue.putIfAbsent(key, row) != null) {
                warnings.add("选项值[" + key + "]重复出现，只保留首条");
            }
        }
        var roots = new ArrayList<Map<String, Object>>();
        var cycleFlags = detectCycles(byValue);
        for (var row : byValue.values()) {
            var self = keyOf(row.get(VALUE));
            var parentKey = keyOf(row.get(PARENT_VALUE));
            if (parentKey == null || parentKey.equals(self) || !byValue.containsKey(parentKey)
                    || cycleFlags.get(self)) {
                roots.add(row);
                continue;
            }
            childrenOf(byValue.get(parentKey)).add(row);
        }
        return roots;
    }

    /**
     * 一次三色遍历标记所有父链成环的节点：父链最终回到路径自身或已判定成环的节点即视为成环。
     * <p>与原逐节点上溯语义等价（成环节点及其所有后代祖先链都成环，一律按根处理），复杂度 O(n)。</p>
     *
     * @param byValue 取值索引
     * @return 取值 → 父链是否成环
     */
    private static Map<String, Boolean> detectCycles(Map<String, Map<String, Object>> byValue) {
        var state = new LinkedHashMap<String, Boolean>(byValue.size() * 2);
        var cycleFlags = new LinkedHashMap<String, Boolean>(byValue.size() * 2);
        for (var start : byValue.keySet()) {
            if (state.containsKey(start)) {
                cycleFlags.put(start, state.get(start));
                continue;
            }
            var path = new ArrayList<String>(8);
            var onPath = new LinkedHashMap<String, Boolean>(8);
            var current = start;
            boolean cycle;
            while (true) {
                if (current == null) {
                    cycle = false;
                    break;
                }
                var known = state.get(current);
                if (known != null) {
                    cycle = known;
                    break;
                }
                if (onPath.putIfAbsent(current, Boolean.TRUE) != null) {
                    cycle = true;
                    break;
                }
                path.add(current);
                var node = byValue.get(current);
                current = node == null ? null : keyOf(node.get(PARENT_VALUE));
            }
            for (var key : path) {
                state.put(key, cycle);
            }
            cycleFlags.put(start, cycle);
        }
        return cycleFlags;
    }

    /**
     * 取节点的子节点容器（无则创建）
     *
     * @param node 节点行
     * @return 子节点列表
     */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> childrenOf(Map<String, Object> node) {
        if (node.get(CHILDREN) instanceof List<?> children) {
            return (List<Map<String, Object>>) children;
        }
        var children = new ArrayList<Map<String, Object>>();
        node.put(CHILDREN, children);
        return children;
    }

    /**
     * 取值列安全转比较键（空值返回 null）
     *
     * @param value 列值
     * @return 比较键
     */
    private static String keyOf(Object value) {
        if (value == null) {
            return null;
        }
        var text = String.valueOf(value);
        return text.isEmpty() ? null : text;
    }
}

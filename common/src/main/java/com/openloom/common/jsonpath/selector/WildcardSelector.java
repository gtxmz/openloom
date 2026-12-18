package com.openloom.common.jsonpath.selector;

import com.openloom.common.jsonpath.JsonNodes;
import com.openloom.common.jsonpath.QueryContext;
import com.openloom.common.jsonpath.util.PathUtil;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.function.Consumer;

/**
 * 通配符选择器：选择节点的所有子项（如 `$.*`、`$[*]`、`$..*`）。
 *
 * <p>`..*` 不包含自身（后代遍历 andSelf=false），与既有实现一致。</p>
 *
 */
public class WildcardSelector implements Selector {
    private static final WildcardSelector INSTANCE = new WildcardSelector();

    public static WildcardSelector getInstance() {
        return INSTANCE;
    }

    @Override
    public String toString() {
        return "*";
    }

    @Override
    public boolean isMultiple() {
        return true;
    }

    @Override
    public boolean isExpanded() {
        return true;
    }

    @Override
    public void select(QueryContext ctx, boolean isDescendant, List<JsonNode> currentNodes, Consumer<JsonNode> acceptor) {
        if (isDescendant) {
            // 通配符作为后代段目标时不含自身
            PathUtil.descendantSelect(currentNodes, false, acceptor);
        } else {
            for (JsonNode node : currentNodes) {
                for (JsonNode child : JsonNodes.children(node)) {
                    acceptor.accept(child);
                }
            }
        }
    }
}
package com.openloom.common.jsonpath.selector;

import com.openloom.common.jsonpath.JsonNodes;
import com.openloom.common.jsonpath.QueryContext;
import com.openloom.common.jsonpath.util.PathUtil;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.function.Consumer;

/**
 * 索引选择器：选择数组指定下标元素（如 `$[1]`、`$[-1]`）。
 *
 */
public class IndexSelector implements Selector {
    private final String expr;
    private final int index;

    public IndexSelector(String expr) {
        this.expr = expr;
        this.index = Integer.parseInt(expr);
    }

    @Override
    public String toString() {
        return expr;
    }

    @Override
    public boolean isMultiple() {
        return false;
    }

    @Override
    public boolean isExpanded() {
        return false;
    }

    @Override
    public void select(QueryContext ctx, boolean isDescendant, List<JsonNode> currentNodes, Consumer<JsonNode> acceptor) {
        if (isDescendant) {
            PathUtil.descendantSelect(currentNodes, true, node -> doSelect(node, acceptor));
        } else {
            for (JsonNode node : currentNodes) {
                doSelect(node, acceptor);
            }
        }
    }

    private void doSelect(JsonNode node, Consumer<JsonNode> acceptor) {
        if (!JsonNodes.isArray(node)) {
            return;
        }
        // 与 snack4 一致：索引器的负索引修正 + ONode.get 内部的二次修正
        int idx = index;
        if (idx < 0) {
            idx += node.size();
        }
        if (idx < 0) {
            idx += node.size();
        }
        if (idx < 0 || idx >= node.size()) {
            return;
        }
        acceptor.accept(node.get(idx));
    }
}
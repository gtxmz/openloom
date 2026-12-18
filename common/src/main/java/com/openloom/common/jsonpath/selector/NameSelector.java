package com.openloom.common.jsonpath.selector;

import com.openloom.common.jsonpath.JsonNodes;
import com.openloom.common.jsonpath.QueryContext;
import com.openloom.common.jsonpath.util.PathUtil;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.function.Consumer;

/**
 * 名称选择器：选择对象的命名子节点（如 `$.demo`、`$['demo']`）。
 *
 */
public class NameSelector implements Selector {
    private final String expr;
    private final String name;

    public NameSelector(String expr) {
        this.expr = expr;

        String resolved = expr;
        if (expr.length() > 2) {
            char ch = expr.charAt(0);
            if (ch == '\'' || ch == '"') {
                resolved = expr.substring(1, expr.length() - 1);
            }
        }
        this.name = resolved;
    }

    @Override
    public String toString() {
        return "'" + expr + "'";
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
        if (!JsonNodes.isObject(node)) {
            return;
        }
        JsonNode child = node.get(name);
        if (child != null) {
            acceptor.accept(child);
        }
    }
}
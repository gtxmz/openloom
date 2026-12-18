package com.openloom.common.jsonpath.selector;

import com.openloom.common.jsonpath.JsonNodes;
import com.openloom.common.jsonpath.JsonPath;
import com.openloom.common.jsonpath.QueryContext;
import com.openloom.common.jsonpath.util.PathUtil;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.function.Consumer;

/**
 * 查询选择器：用内嵌路径动态得出键名或下标（如 `$[(@.length-1)]`）。
 *
 */
public class QuerySelector implements Selector {
    private final String expr;
    private final JsonPath jsonPath;

    public QuerySelector(String expr) {
        this.expr = expr;
        this.jsonPath = JsonPath.parse(expr);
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
            PathUtil.descendantSelect(currentNodes, true, node -> doSelect(ctx, node, acceptor));
        } else {
            for (JsonNode node : currentNodes) {
                doSelect(ctx, node, acceptor);
            }
        }
    }

    private void doSelect(QueryContext ctx, JsonNode node, Consumer<JsonNode> acceptor) {
        JsonNode result = ctx.nestedQuery(node, jsonPath).reduce();

        if (JsonNodes.isNumber(result)) {
            acceptIndex(node, result.asInt(), acceptor);
        } else if (JsonNodes.isString(result)) {
            acceptKey(node, result.stringValue(), acceptor);
        }
    }

    private void acceptIndex(JsonNode node, int index, Consumer<JsonNode> acceptor) {
        if (!JsonNodes.isArray(node)) {
            return;
        }

        int idx = index;
        if (idx < 0) {
            idx += node.size();
        }
        if (idx < 0 || idx >= node.size()) {
            return;
        }

        acceptor.accept(node.get(idx));
    }

    private void acceptKey(JsonNode node, String key, Consumer<JsonNode> acceptor) {
        if (!JsonNodes.isObject(node)) {
            return;
        }

        JsonNode child = node.get(key);
        if (child != null) {
            acceptor.accept(child);
        }
    }
}
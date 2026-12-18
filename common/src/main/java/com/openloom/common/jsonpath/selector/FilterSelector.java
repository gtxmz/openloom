package com.openloom.common.jsonpath.selector;

import com.openloom.common.jsonpath.JsonNodes;
import com.openloom.common.jsonpath.QueryContext;
import com.openloom.common.jsonpath.filter.FilterExpression;
import com.openloom.common.jsonpath.util.PathUtil;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.function.Consumer;

/**
 * 过滤选择器：按逻辑表达式筛选子项（如 `$[?(@.price > 10)]`、`$..[?(@.a)]`）。
 *
 * <p>采用 RFC 9535 语义：非后代形态只过滤子项（数组元素或对象属性值），不包含自身。</p>
 *
 */
public class FilterSelector implements Selector {
    private final String expr;
    private final FilterExpression expression;

    public FilterSelector(String expr) {
        this.expr = expr;
        this.expression = FilterExpression.of(expr.substring(1));
    }

    @Override
    public String toString() {
        return expr;
    }

    @Override
    public boolean isMultiple() {
        return true;
    }

    @Override
    public boolean isExpanded() {
        return false;
    }

    @Override
    public void select(QueryContext ctx, boolean isDescendant, List<JsonNode> currentNodes, Consumer<JsonNode> acceptor) {
        if (isDescendant) {
            PathUtil.descendantSelect(currentNodes, true, node -> {
                if (expression.test(node, ctx)) {
                    acceptor.accept(node);
                }
            });
        } else {
            for (JsonNode node : currentNodes) {
                filterChildren(ctx, node, acceptor);
            }
        }
    }

    private void filterChildren(QueryContext ctx, JsonNode node, Consumer<JsonNode> acceptor) {
        if (node.isArray()) {
            for (JsonNode child : node) {
                if (expression.test(child, ctx)) {
                    acceptor.accept(child);
                }
            }
        } else if (node.isObject()) {
            node.properties().forEach(entry -> {
                JsonNode child = entry.getValue();
                if (expression.test(child, ctx)) {
                    acceptor.accept(child);
                }
            });
        } else if (!JsonNodes.isNull(node)) {
            if (expression.test(node, ctx)) {
                acceptor.accept(node);
            }
        }
    }
}
package com.openloom.common.jsonpath.selector;

import com.openloom.common.jsonpath.JsonNodes;
import com.openloom.common.jsonpath.JsonPathException;
import com.openloom.common.jsonpath.QueryContext;
import com.openloom.common.jsonpath.util.PathUtil;
import com.openloom.common.jsonpath.util.RangeUtil;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.function.Consumer;

/**
 * 数组切片选择器（如 `$[1:4]`、`$[1:5:1]`、`$[::1]`、`$[::-1]`）。
 *
 * <p>当 start/end 均为正且相差 1 时按单值输出（如 `[1:2]`），与既有实现一致。</p>
 *
 */
public class SliceSelector implements Selector {
    private final String expr;

    private Integer startRef;
    private Integer endRef;
    private final int step;

    private boolean multiple;

    public SliceSelector(String expr) {
        this.expr = expr;
        this.multiple = true;

        String[] parts = expr.split(":", 3);
        if (parts.length == 1) {
            throw new JsonPathException("Invalid range syntax: " + expr);
        }

        final int step = (parts.length == 3 && !parts[2].isEmpty()) ? Integer.parseInt(parts[2]) : 1;

        if (!parts[0].isEmpty()) {
            startRef = Integer.parseInt(parts[0]);
        }
        if (!parts[1].isEmpty()) {
            endRef = Integer.parseInt(parts[1]);
        }

        if (startRef != null && endRef != null && startRef > 0 && endRef > 0) {
            if (Math.abs(startRef - endRef) == 1) {
                multiple = false;
            }
        }

        this.step = step;
    }

    @Override
    public String toString() {
        return expr;
    }

    @Override
    public boolean isMultiple() {
        return multiple;
    }

    @Override
    public boolean isExpanded() {
        return false;
    }

    @Override
    public void select(QueryContext ctx, boolean isDescendant, List<JsonNode> currentNodes, Consumer<JsonNode> acceptor) {
        if (step == 0) {
            return;
        }

        if (isDescendant) {
            PathUtil.descendantSelect(currentNodes, true, node -> doSlice(node, acceptor));
        } else {
            for (JsonNode node : currentNodes) {
                doSlice(node, acceptor);
            }
        }
    }

    private void doSlice(JsonNode node, Consumer<JsonNode> acceptor) {
        if (!JsonNodes.isArray(node)) {
            return;
        }

        int size = node.size();
        int start = parseBound(startRef, step > 0 ? 0 : size - 1, size);
        int end = parseBound(endRef, step > 0 ? size : -1, size);

        RangeUtil.Bounds bounds = RangeUtil.boundsOf(start, end, step, size);

        if (step > 0) {
            int i = bounds.lower();
            while (i < bounds.upper()) {
                acceptIndex(node, i, acceptor);
                i += step;
            }
        } else {
            int i = bounds.upper();
            while (bounds.lower() < i) {
                acceptIndex(node, i, acceptor);
                i += step;
            }
        }
    }

    private void acceptIndex(JsonNode node, int idx, Consumer<JsonNode> acceptor) {
        if (idx < 0 || idx >= node.size()) {
            return;
        }
        acceptor.accept(node.get(idx));
    }

    private int parseBound(Integer boundRef, int def, int size) {
        if (boundRef == null) {
            return def;
        }
        int bound = boundRef;
        if (bound < 0) {
            bound += size;
        }
        return bound;
    }
}
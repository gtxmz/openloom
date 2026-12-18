package com.openloom.common.jsonpath.segment;

import com.openloom.common.jsonpath.QueryContext;
import com.openloom.common.jsonpath.function.FunctionCall;
import com.openloom.common.jsonpath.util.PathUtil;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 函数段（如 `$.list.last()`、`$..price.sum()`）。
 *
 */
public class FunctionSegment extends AbstractSegment {
    private final String description;
    private final FunctionCall functionCall;

    public FunctionSegment(String description) {
        this.description = description;
        this.functionCall = new FunctionCall(description);
    }

    @Override
    public String toString() {
        return "." + description;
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
    public List<JsonNode> resolve(QueryContext ctx, List<JsonNode> currentNodes) {
        if (isDescendant()) {
            List<JsonNode> results = new ArrayList<>();
            PathUtil.descendantSelect(currentNodes, true, results::add);
            currentNodes = results;
        }

        if (currentNodes.isEmpty()) {
            return currentNodes;
        }

        return Collections.singletonList(functionCall.apply(ctx, currentNodes));
    }
}
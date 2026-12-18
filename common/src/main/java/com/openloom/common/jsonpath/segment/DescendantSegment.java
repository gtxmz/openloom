package com.openloom.common.jsonpath.segment;

import com.openloom.common.jsonpath.QueryContext;
import tools.jackson.databind.JsonNode;

import java.util.List;

/**
 * 后代段 `..`：本身不改变节点集合，只标记后续段按后代语义求值。
 *
 */
public class DescendantSegment extends AbstractSegment {
    private static final DescendantSegment INSTANCE = new DescendantSegment();

    public static DescendantSegment getInstance() {
        return INSTANCE;
    }

    @Override
    public String toString() {
        return "..";
    }

    @Override
    public String getOriginalText() {
        return "..";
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
    public List<JsonNode> resolve(QueryContext ctx, List<JsonNode> currentNodes) {
        return currentNodes;
    }
}
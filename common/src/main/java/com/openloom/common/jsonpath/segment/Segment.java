package com.openloom.common.jsonpath.segment;

import com.openloom.common.jsonpath.QueryContext;
import tools.jackson.databind.JsonNode;

import java.util.List;

/**
 * 路径段。
 *
 * <p>语义基线：noear snack4-jsonpath 4.0.59（Apache License 2.0）。</p>
 *
 */
public interface Segment {
    /**
     * 是否多输出。
     */
    boolean isMultiple();

    /**
     * 是否已展开。
     */
    boolean isExpanded();

    /**
     * 对当前节点列表求值。
     */
    List<JsonNode> resolve(QueryContext ctx, List<JsonNode> currentNodes);

    /**
     * 原始路径文本（如 ".store"、"[0]"）。
     */
    String getOriginalText();
}
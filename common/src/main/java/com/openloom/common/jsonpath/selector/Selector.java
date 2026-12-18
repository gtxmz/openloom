package com.openloom.common.jsonpath.selector;

import com.openloom.common.jsonpath.QueryContext;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.function.Consumer;

/**
 * 路径选择器。
 *
 * <p>语义基线：noear snack4-jsonpath 4.0.59（Apache License 2.0）。</p>
 *
 */
public interface Selector {
    /**
     * 是否多输出。
     */
    boolean isMultiple();

    /**
     * 是否已展开。
     */
    boolean isExpanded();

    /**
     * 选择。
     *
     * @param ctx         查询上下文
     * @param isDescendant 前驱段是否为后代段（`..`）
     * @param currentNodes 当前节点
     * @param acceptor     结果接收器
     */
    void select(QueryContext ctx, boolean isDescendant, List<JsonNode> currentNodes, Consumer<JsonNode> acceptor);
}
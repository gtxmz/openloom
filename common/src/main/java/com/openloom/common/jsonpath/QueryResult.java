package com.openloom.common.jsonpath;

import lombok.Getter;
import tools.jackson.databind.JsonNode;

import java.util.Collections;
import java.util.List;

/**
 * 查询结果：节点列表 + 收缩规则。
 *
 * <p>归并规则与 noear snack4-jsonpath 4.0.59 一致：
 * 多值或"多输出上下文"返回数组；单值上下文有结果返回该节点；无结果返回 null 节点。</p>
 *
 */
public class QueryResult {
    private final QueryContext ctx;
    @Getter
    private final List<JsonNode> nodes;

    public QueryResult(QueryContext ctx, List<JsonNode> nodes) {
        this.ctx = ctx;
        this.nodes = nodes == null ? Collections.emptyList() : nodes;
    }

    public QueryContext getContext() {
        return ctx;
    }

    public boolean isEmpty() {
        return nodes.isEmpty();
    }

    /**
     * 收缩为单个节点。
     */
    public JsonNode reduce() {
        if (nodes.size() > 1 || ctx.isMultiple()) {
            return JsonNodes.arrayOf(nodes);
        }
        if (nodes.isEmpty()) {
            return JsonNodes.nullNode();
        }
        return nodes.getFirst();
    }
}
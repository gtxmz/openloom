package com.openloom.common.jsonpath.function;

import com.openloom.common.jsonpath.QueryContext;
import tools.jackson.databind.JsonNode;

import java.util.List;

/**
 * JSONPath 扩展函数（聚合函数、过滤函数）。
 *
 */
@FunctionalInterface
public interface Function {
    /**
     * 应用。
     *
     * @param ctx      查询上下文
     * @param argNodes 参数节点列表（首个参数为当前节点列表的包装）
     */
    JsonNode apply(QueryContext ctx, List<JsonNode> argNodes);
}
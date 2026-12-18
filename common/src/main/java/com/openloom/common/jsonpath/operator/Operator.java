package com.openloom.common.jsonpath.operator;

import com.openloom.common.jsonpath.QueryContext;
import com.openloom.common.jsonpath.filter.Term;
import tools.jackson.databind.JsonNode;

/**
 * 过滤关系运算符。
 *
 */
@FunctionalInterface
public interface Operator {
    /**
     * 求值。
     *
     * @param ctx  查询上下文
     * @param node 当前节点
     * @param term 表达式项
     */
    boolean test(QueryContext ctx, JsonNode node, Term term);
}
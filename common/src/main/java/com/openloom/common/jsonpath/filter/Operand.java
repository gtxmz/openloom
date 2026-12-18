package com.openloom.common.jsonpath.filter;

import com.openloom.common.jsonpath.JsonNodes;
import com.openloom.common.jsonpath.JsonPath;
import com.openloom.common.jsonpath.QueryContext;
import com.openloom.common.jsonpath.function.FunctionCall;
import lombok.Getter;
import tools.jackson.databind.JsonNode;

/**
 * 过滤表达式操作元：嵌套路径、字符串、正则、函数调用或字面量。
 *
 * <p>语义基线：noear snack4-jsonpath 4.0.59（Apache License 2.0）。</p>
 *
 */
public class Operand {
    /**
     * -- GETTER --
     *  原始文本（可能为 null）。
     */
    @Getter
    private final String value;

    private JsonNode nodeValue;
    private JsonPath queryValue;
    private FunctionCall funcValue;

    public Operand(String value) {
        this.value = value;

        if (value != null && !value.isEmpty()) {
            char ch = value.charAt(0);

            if (ch == '@' || ch == '$') {
                queryValue = JsonPath.parse(value);
            } else if (ch == '\'') {
                nodeValue = JsonNodes.textNode(value.substring(1, value.length() - 1));
            } else if (ch == '/') {
                nodeValue = JsonNodes.textNode(value);
            } else if (value.indexOf(')') > 0) {
                funcValue = new FunctionCall(value);
            } else {
                nodeValue = JsonNodes.literal(value);
            }
        }

        if (nodeValue == null) {
            nodeValue = JsonNodes.nullNode();
        }
    }

    /**
     * 求值。
     */
    public JsonNode getNode(QueryContext ctx, JsonNode node) {
        if (queryValue != null) {
            return ctx.nestedQuery(node, queryValue).reduce();
        }
        if (funcValue != null) {
            return funcValue.apply(ctx, node);
        }
        return nodeValue;
    }

    @Override
    public String toString() {
        return value;
    }
}
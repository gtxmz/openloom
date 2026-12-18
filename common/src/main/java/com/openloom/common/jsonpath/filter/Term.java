package com.openloom.common.jsonpath.filter;

import com.openloom.common.jsonpath.QueryContext;
import com.openloom.common.jsonpath.util.ExprUtil;
import lombok.Getter;
import tools.jackson.databind.JsonNode;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 过滤表达式项（如 `@.price > 10`、`length(@.tags) > 2`、`!(@.a == 1)`）。
 *
 * <p>语义基线：noear snack4-jsonpath 4.0.59（Apache License 2.0）。</p>
 *
 */
public class Term {
    /**
     * 表达式解析缓存：key为用户可控表达式，按访问序淘汰，容量与 RegexUtil 对齐（512）
     */
    private static final Map<String, Term> CACHE = Collections.synchronizedMap(
            new LinkedHashMap<>(512, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Term> eldest) {
                    return size() > 512;
                }
            });

    public static Term of(String condition) {
        return CACHE.computeIfAbsent(condition, Term::new);
    }

    private final String termStr;
    @Getter
    private final boolean not;
    @Getter
    private final Operand left;
    /**
     * -- GETTER --
     *  操作符（可能为 null）。
     */
    @Getter
    private final String op;
    @Getter
    private final Operand right;

    private Term(String expr) {
        this.termStr = expr;

        expr = expr.trim();

        if (expr.charAt(0) == '!') {
            not = true;
            expr = expr.substring(1);
        } else {
            not = false;
        }

        if (expr.length() > 3 && expr.charAt(0) == '(' && expr.charAt(expr.length() - 1) == ')') {
            expr = expr.substring(1, expr.length() - 1);
        }

        String[] result = ExprUtil.resolveTerm(expr);

        this.left = new Operand(result[0]);
        this.op = result[1];
        this.right = new Operand(result[2]);
    }

    public JsonNode getLeftNode(QueryContext ctx, JsonNode node) {
        return left.getNode(ctx, node);
    }

    public JsonNode getRightNode(QueryContext ctx, JsonNode node) {
        return right.getNode(ctx, node);
    }

    @Override
    public String toString() {
        return termStr;
    }
}
package com.openloom.common.jsonpath.operator;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 运算符注册表（支持动态注册）。
 *
 */
public final class OperatorRegistry {
    private static final Map<String, Operator> LIB = new LinkedHashMap<>();

    static {
        register("==", (ctx, node, term) -> Operators.compare(CompareType.EQ, ctx, node, term));
        register("=", (ctx, node, term) -> Operators.compare(CompareType.EQ, ctx, node, term));
        register("!=", (ctx, node, term) -> Operators.compare(CompareType.NEQ, ctx, node, term));
        register(">", (ctx, node, term) -> Operators.compare(CompareType.GT, ctx, node, term));
        register(">=", (ctx, node, term) -> Operators.compare(CompareType.GTE, ctx, node, term));
        register("<", (ctx, node, term) -> Operators.compare(CompareType.LT, ctx, node, term));
        register("<=", (ctx, node, term) -> Operators.compare(CompareType.LTE, ctx, node, term));

        register("=~", Operators::matches);

        register("in", Operators::in);
        register("nin", Operators::nin);
        register("subsetof", Operators::subsetof);
        register("anyof", Operators::anyof);
        register("noneof", Operators::noneof);
        register("size", Operators::size);
        register("empty", Operators::empty);
        register("startsWith", Operators::startsWith);
        register("endsWith", Operators::endsWith);
        register("contains", Operators::contains);
    }

    private OperatorRegistry() {
    }

    public static void register(String name, Operator operator) {
        LIB.put(name, operator);
    }

    public static Operator get(String name) {
        return LIB.get(name);
    }

    public static Map<String, Operator> all() {
        return Collections.unmodifiableMap(LIB);
    }
}
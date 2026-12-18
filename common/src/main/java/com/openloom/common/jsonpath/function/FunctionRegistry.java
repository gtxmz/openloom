package com.openloom.common.jsonpath.function;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 函数注册表（支持动态注册）。
 *
 */
public final class FunctionRegistry {
    private static final Map<String, Function> LIB = new LinkedHashMap<>();

    static {
        register("min", Functions::min);
        register("max", Functions::max);
        register("avg", Functions::avg);
        register("stddev", Functions::stddev);

        register("size", Functions::length);
        register("length", Functions::length);
        register("sum", Functions::sum);
        register("keys", Functions::keys);
        register("concat", Functions::concat);
        register("append", Functions::append);
        register("first", Functions::first);
        register("last", Functions::last);
        register("index", Functions::index);

        register("count", Functions::count);
        register("match", Functions::match);
        register("search", Functions::search);
        register("value", Functions::value);
    }

    private FunctionRegistry() {
    }

    public static void register(String name, Function func) {
        LIB.put(name, func);
    }

    public static Function get(String funcName) {
        return LIB.get(funcName);
    }

    public static Map<String, Function> all() {
        return Collections.unmodifiableMap(LIB);
    }
}
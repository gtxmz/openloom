package com.openloom.common.jsonpath;

import tools.jackson.databind.JsonNode;

import java.util.List;

/**
 * JSONPath 门面：对 JSON 文本或 {@link JsonNode} 求值。
 *
 * <p>输出规则：多值上下文返回数组，单值上下文返回命中节点，无命中返回 null 节点。</p>
 *
 */
public final class JsonPaths {
    private JsonPaths() {
    }

    /**
     * 对 JSON 文本求值。
     */
    public static JsonNode select(String json, String path) {
        return select(JsonNodes.parse(json), path);
    }

    /**
     * 对节点求值（收缩为单节点/数组）。
     */
    public static JsonNode select(JsonNode root, String path) {
        return JsonPath.parse(path).select(root).reduce();
    }

    /**
     * 对节点求值（返回全部命中节点）。
     */
    public static List<JsonNode> selectList(JsonNode root, String path) {
        return JsonPath.parse(path).select(root).getNodes();
    }

    /**
     * 是否存在命中。
     */
    public static boolean exists(JsonNode root, String path) {
        return !JsonPath.parse(path).select(root).isEmpty();
    }

    /**
     * 是否存在命中（JSON 文本）。
     */
    public static boolean exists(String json, String path) {
        return exists(JsonNodes.parse(json), path);
    }

    /**
     * 解析路径（供需要复用解析结果的调用方使用）。
     */
    public static JsonPath parse(String path) {
        return JsonPath.parse(path);
    }
}
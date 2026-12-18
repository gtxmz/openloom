package com.openloom.common.jsonpath;

import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.json.JsonReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.NullNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * JSONPath 引擎的节点语义工具：类型判定、节点构造、宽松字面量解析。
 *
 * <p>语义基线：noear snack4-jsonpath 4.0.59（Apache License 2.0）。</p>
 *
 */
public final class JsonNodes {
    static final JsonMapper MAPPER = JsonMapper.builder(factory()).build();

    private static JsonFactory factory() {
        return JsonFactory.builder()
                .enable(JsonReadFeature.ALLOW_SINGLE_QUOTES,
                        JsonReadFeature.ALLOW_UNQUOTED_PROPERTY_NAMES,
                        JsonReadFeature.ALLOW_TRAILING_COMMA)
                .build();
    }

    private static final JsonNodeFactory FACTORY = JsonNodeFactory.instance;
    private static final JsonNode NULL = NullNode.getInstance();

    private JsonNodes() {
    }

    public static JsonNode nullNode() {
        return NULL;
    }

    public static ArrayNode arrayNode() {
        return FACTORY.arrayNode();
    }

    public static JsonNode textNode(String value) {
        return FACTORY.stringNode(value);
    }

    public static JsonNode numberNode(int value) {
        return FACTORY.numberNode(value);
    }

    public static JsonNode numberNode(long value) {
        return FACTORY.numberNode(value);
    }

    public static JsonNode numberNode(double value) {
        return FACTORY.numberNode(value);
    }

    public static JsonNode booleanNode(boolean value) {
        return FACTORY.booleanNode(value);
    }

    public static JsonNode arrayOf(List<JsonNode> nodes) {
        ArrayNode array = arrayNode();
        for (JsonNode node : nodes) {
            array.add(node);
        }
        return array;
    }

    public static JsonNode parse(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            throw new JsonPathException("Invalid json: " + json, e);
        }
    }

    public static String toJson(JsonNode node) {
        try {
            return MAPPER.writeValueAsString(pruneNulls(node));
        } catch (Exception e) {
            throw new JsonPathException(e);
        }
    }

    /**
     * 剔除对象中的 null 属性（数组元素保留），对齐 snack4 的 toJson 语义。
     */
    private static JsonNode pruneNulls(JsonNode node) {
        if (node == null) {
            return NULL;
        }
        if (node.isObject()) {
            ObjectNode copy = FACTORY.objectNode();
            node.properties().forEach(entry -> {
                if (!entry.getValue().isNull()) {
                    copy.set(entry.getKey(), pruneNulls(entry.getValue()));
                }
            });
            return copy;
        }
        if (node.isArray()) {
            ArrayNode copy = FACTORY.arrayNode();
            node.forEach(item -> copy.add(item.isNull() ? NULL : pruneNulls(item)));
            return copy;
        }
        return node;
    }

    /**
     * 节点的文本形态（对齐 snack4 ONode.getString：标量取字面文本，对象/数组取 JSON 文本）。
     */
    public static String asText(JsonNode node) {
        if (isNull(node)) {
            return null;
        }
        if (node.isString() || node.isNumber() || node.isBoolean()) {
            return node.asString();
        }
        return toJson(node);
    }

    /**
     * 解析操作数字面量（数字、布尔、null、字符串、JSON 对象/数组）。
     */
    public static JsonNode literal(String raw) {
        if (raw == null) {
            return NULL;
        }

        String value = raw.trim();
        if (value.isEmpty()) {
            return NULL;
        }

        char first = value.charAt(0);
        if (first == '\'' && value.length() >= 2 && value.charAt(value.length() - 1) == '\'') {
            return textNode(value.substring(1, value.length() - 1).replace("''", "'"));
        }
        if (first == '{' || first == '[' || first == '"') {
            try {
                return MAPPER.readTree(value);
            } catch (Exception e) {
                return textNode(value);
            }
        }
        switch (value) {
            case "true" -> {
                return booleanNode(true);
            }
            case "false" -> {
                return booleanNode(false);
            }
            case "null" -> {
                return NULL;
            }
        }
        if (isNumberLiteral(value)) {
            return numberLiteral(value);
        }
        return textNode(value);
    }

    /**
     * 字面量是否为数字。
     */
    public static boolean isNumberLiteral(String value) {
        return value != null && value.matches("-?\\d+(\\.\\d+)?([eE][+-]?\\d+)?");
    }

    private static JsonNode numberLiteral(String value) {
        if (value.indexOf('.') >= 0 || value.indexOf('e') >= 0 || value.indexOf('E') >= 0) {
            return numberNode(Double.parseDouble(value));
        }
        long longValue = Long.parseLong(value);
        if (longValue >= Integer.MIN_VALUE && longValue <= Integer.MAX_VALUE) {
            return FACTORY.numberNode((int) longValue);
        }
        return FACTORY.numberNode(longValue);
    }

    public static boolean isNull(JsonNode node) {
        return node == null || node.isNull() || node.isMissingNode();
    }

    public static boolean isNumber(JsonNode node) {
        return node != null && node.isNumber();
    }

    public static boolean isString(JsonNode node) {
        return node != null && node.isString();
    }

    public static boolean isBoolean(JsonNode node) {
        return node != null && node.isBoolean();
    }

    public static boolean isArray(JsonNode node) {
        return node != null && node.isArray();
    }

    public static boolean isObject(JsonNode node) {
        return node != null && node.isObject();
    }

    /**
     * 是否为非 null 标量（字符串/数字/布尔）。
     */
    public static boolean isValue(JsonNode node) {
        return node != null && node.isValueNode() && !node.isNull();
    }

    /**
     * 容器或标量的元素数量；标量返回 0。
     */
    public static int size(JsonNode node) {
        if (node == null) {
            return 0;
        }
        if (node.isContainer()) {
            return node.size();
        }
        return 0;
    }

    /**
     * 空判定：空数组、空对象、空字符串。
     */
    public static boolean isEmpty(JsonNode node) {
        if (node == null) {
            return false;
        }
        if (node.isContainer()) {
            return node.isEmpty();
        }
        if (node.isString()) {
            return node.stringValue().isEmpty();
        }
        return false;
    }

    /**
     * 子项集合：数组元素或对象属性值。
     */
    public static Collection<JsonNode> children(JsonNode node) {
        List<JsonNode> result = new ArrayList<>();
        if (node == null) {
            return result;
        }
        if (node.isArray()) {
            node.forEach(result::add);
        } else if (node.isObject()) {
            node.properties().forEach(entry -> result.add(entry.getValue()));
        }
        return result;
    }

    /**
     * 节点的类型分类（用于比较运算的同类型判定）。
     */
    public static NodeType classify(JsonNode node) {
        if (isNull(node)) {
            return NodeType.NULL;
        }
        if (node.isString()) {
            return NodeType.STRING;
        }
        if (node.isNumber()) {
            return NodeType.NUMBER;
        }
        if (node.isBoolean()) {
            return NodeType.BOOLEAN;
        }
        if (node.isArray()) {
            return NodeType.ARRAY;
        }
        if (node.isObject()) {
            return NodeType.OBJECT;
        }
        return NodeType.OTHER;
    }

    /**
     * 节点类型分类。
     */
    public enum NodeType {
        NULL, STRING, NUMBER, BOOLEAN, ARRAY, OBJECT, OTHER
    }
}
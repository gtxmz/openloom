package com.openloom.common.jsonpath.operator;

import com.openloom.common.jsonpath.JsonNodes;
import tools.jackson.databind.JsonNode;

/**
 * 值匹配工具：数字按数值比较，字符串/布尔/null 按类型相等。
 *
 * <p>语义基线：noear snack4-jsonpath 4.0.59（Apache License 2.0）。</p>
 *
 */
public final class MatchUtil {
    private MatchUtil() {
    }

    /**
     * 数组（或单值）与源值是否匹配。
     */
    public static boolean isValueMatchPlus(JsonNode refere, JsonNode source) {
        if (JsonNodes.isArray(source)) {
            for (JsonNode item : source) {
                if (isValueMatch(refere, item)) {
                    return true;
                }
            }
            return false;
        }
        return isValueMatch(refere, source);
    }

    /**
     * 参考值（可为数组）与源值是否匹配。
     */
    public static boolean isValueMatch(JsonNode refere, JsonNode source) {
        if (JsonNodes.isArray(refere)) {
            for (JsonNode ref : refere) {
                if (isValueMatch(ref, source)) {
                    return true;
                }
            }
        }

        if (JsonNodes.isString(refere)) {
            if (JsonNodes.isString(source)) {
                return refere.stringValue().equals(source.stringValue());
            }
        } else if (JsonNodes.isNumber(refere)) {
            if (JsonNodes.isNumber(source)) {
                return refere.asDouble() == source.asDouble();
            }
        } else if (JsonNodes.isBoolean(refere)) {
            if (JsonNodes.isBoolean(source)) {
                return refere.asBoolean() == source.asBoolean();
            }
        } else if (JsonNodes.isNull(refere)) {
            return JsonNodes.isNull(source);
        }

        return false;
    }
}
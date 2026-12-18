package com.openloom.common.jsonpath.util;

import com.openloom.common.jsonpath.JsonNodes;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.function.Consumer;

/**
 * 后代遍历工具。
 *
 * <p>语义基线：noear snack4-jsonpath 4.0.59（Apache License 2.0）。</p>
 *
 */
public final class PathUtil {
    private PathUtil() {
    }

    /**
     * 遍历节点的后代（可选包含自己）。
     */
    public static void descendantSelect(List<JsonNode> currentNodes, boolean andSelf, Consumer<JsonNode> acceptor) {
        for (JsonNode node : currentNodes) {
            if (andSelf) {
                acceptor.accept(node);
            }
            collectRecursive(node, acceptor);
        }
    }

    private static void collectRecursive(JsonNode node, Consumer<JsonNode> acceptor) {
        for (JsonNode child : JsonNodes.children(node)) {
            acceptor.accept(child);
            collectRecursive(child, acceptor);
        }
    }
}
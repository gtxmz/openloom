package com.openloom.common.jsonpath.function;

import com.openloom.common.jsonpath.JsonNodes;
import com.openloom.common.jsonpath.JsonPathException;
import com.openloom.common.jsonpath.QueryContext;
import com.openloom.common.jsonpath.util.MathUtil;
import com.openloom.common.jsonpath.util.RegexUtil;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 内置函数实现（length/count/min/max/sum/avg/stddev/keys/first/last/index/value/match/search/concat/append）。
 *
 * <p>语义基线：noear snack4-jsonpath 4.0.59（Apache License 2.0）。</p>
 *
 */
public final class Functions {
    private Functions() {
    }

    /**
     * 字符串、数组或对象的长度。
     */
    public static JsonNode length(QueryContext ctx, List<JsonNode> args) {
        requires(args, 1);

        JsonNode arg0 = args.getFirst();

        if (ctx.isMultiple()) {
            return JsonNodes.numberNode(arg0.size());
        }

        if (!arg0.isEmpty()) {
            JsonNode n1 = arg0.get(0);

            if (n1.isArray() || n1.isObject()) {
                return JsonNodes.numberNode(n1.size());
            }
            if (n1.isString()) {
                return JsonNodes.numberNode(n1.stringValue().length());
            }
        }

        return JsonNodes.nullNode();
    }

    /**
     * 节点列表的大小（单值上下文取唯一节点自身长度）。
     */
    public static JsonNode count(QueryContext ctx, List<JsonNode> args) {
        requires(args, 1);

        JsonNode arg0 = args.getFirst();

        if (ctx.isMultiple()) {
            return JsonNodes.numberNode(arg0.size());
        }

        if (arg0.size() == 1) {
            JsonNode n1 = arg0.get(0);

            if (n1.isString()) {
                return JsonNodes.numberNode(n1.stringValue().length());
            }
            if (n1.isArray() || n1.isObject()) {
                return JsonNodes.numberNode(n1.size());
            }
        }

        return JsonNodes.nullNode();
    }

    /**
     * 对象属性键集合。
     */
    public static JsonNode keys(QueryContext ctx, List<JsonNode> args) {
        requires(args, 1);

        JsonNode arg0 = args.getFirst();

        if (!arg0.isEmpty()) {
            if (ctx.isMultiple()) {
                Set<String> keys = new LinkedHashSet<>();
                for (JsonNode n1 : arg0) {
                    if (n1.isObject()) {
                        n1.properties().forEach(entry -> keys.add(entry.getKey()));
                    }
                }
                if (keys.isEmpty()) {
                    return JsonNodes.nullNode();
                }
                return JsonNodes.arrayOf(toNodes(keys));
            } else {
                JsonNode n1 = arg0.get(0);
                if (n1.isObject()) {
                    if (n1.isEmpty()) {
                        return JsonNodes.nullNode();
                    }
                    return JsonNodes.arrayOf(toNodes(n1.properties().stream()
                            .map(java.util.Map.Entry::getKey).toList()));
                }
            }
        }

        return JsonNodes.nullNode();
    }

    private static List<JsonNode> toNodes(Iterable<String> keys) {
        List<JsonNode> nodes = new ArrayList<>();
        for (String key : keys) {
            nodes.add(JsonNodes.textNode(key));
        }
        return nodes;
    }

    /**
     * 首个元素（多值上下文取节点列表首项）。
     */
    public static JsonNode first(QueryContext ctx, List<JsonNode> args) {
        requires(args, 1);

        JsonNode arg0 = args.getFirst();

        if (!arg0.isEmpty()) {
            if (ctx.isMultiple()) {
                return arg0.get(0);
            }

            JsonNode n1 = arg0.get(0);
            if (n1.isArray()) {
                return childAt(n1, 0);
            }
        }

        return JsonNodes.nullNode();
    }

    /**
     * 末个元素。
     */
    public static JsonNode last(QueryContext ctx, List<JsonNode> args) {
        requires(args, 1);

        JsonNode arg0 = args.getFirst();

        if (!arg0.isEmpty()) {
            if (ctx.isMultiple()) {
                return arg0.get(arg0.size() - 1);
            }

            JsonNode n1 = arg0.get(0);
            if (n1.isArray()) {
                return childAt(n1, -1);
            }
        }

        return JsonNodes.nullNode();
    }

    /**
     * 指定下标元素（支持负下标）。
     */
    public static JsonNode index(QueryContext ctx, List<JsonNode> args) {
        requires(args, 2);

        JsonNode arg0 = args.get(0);
        JsonNode arg1 = args.get(1);

        if (!arg1.isNumber()) {
            throw new JsonPathException("Requires arg1 is number");
        }

        int index = arg1.asInt();

        if (ctx.isMultiple()) {
            if (!arg0.isEmpty()) {
                return childAt(arg0, index);
            }
        } else if (!arg0.isEmpty()) {
            JsonNode n1 = arg0.get(0);
            if (n1.isArray()) {
                return childAt(n1, index);
            }
        }

        return JsonNodes.nullNode();
    }

    /**
     * 单节点的值。
     */
    public static JsonNode value(QueryContext ctx, List<JsonNode> args) {
        requires(args, 1);

        JsonNode arg0 = args.getFirst();

        if (!arg0.isEmpty()) {
            JsonNode n1 = arg0.get(0);

            if (JsonNodes.isValue(n1)) {
                return n1;
            }
            if (n1.isArray()) {
                return childAt(n1, 0);
            }
        }

        return JsonNodes.nullNode();
    }

    /**
     * 数字数组最小值。
     */
    public static JsonNode min(QueryContext ctx, List<JsonNode> args) {
        requires(args, 1);

        List<Double> numbers = numbers(ctx, args.getFirst());
        if (numbers.isEmpty()) {
            return JsonNodes.nullNode();
        }

        double ref = numbers.getFirst();
        for (double d : numbers) {
            if (ref > d) {
                ref = d;
            }
        }
        return JsonNodes.numberNode(ref);
    }

    /**
     * 数字数组最大值。
     */
    public static JsonNode max(QueryContext ctx, List<JsonNode> args) {
        requires(args, 1);

        List<Double> numbers = numbers(ctx, args.getFirst());
        if (numbers.isEmpty()) {
            return JsonNodes.nullNode();
        }

        double ref = numbers.getFirst();
        for (double d : numbers) {
            if (ref < d) {
                ref = d;
            }
        }
        return JsonNodes.numberNode(ref);
    }

    /**
     * 数字数组求和。
     */
    public static JsonNode sum(QueryContext ctx, List<JsonNode> args) {
        requires(args, 1);

        List<Double> numbers = numbers(ctx, args.getFirst());
        if (numbers.isEmpty()) {
            return JsonNodes.nullNode();
        }

        double ref = 0;
        for (double d : numbers) {
            ref += d;
        }
        return JsonNodes.numberNode(ref);
    }

    /**
     * 数字数组平均值。
     */
    public static JsonNode avg(QueryContext ctx, List<JsonNode> args) {
        requires(args, 1);

        List<Double> numbers = numbers(ctx, args.getFirst());
        if (numbers.isEmpty()) {
            return JsonNodes.nullNode();
        }

        double ref = 0;
        for (double d : numbers) {
            ref += d;
        }
        return JsonNodes.numberNode(ref / numbers.size());
    }

    /**
     * 数字数组总体标准差。
     */
    public static JsonNode stddev(QueryContext ctx, List<JsonNode> args) {
        requires(args, 1);

        List<Double> numbers = numbers(ctx, args.getFirst());
        if (numbers.isEmpty()) {
            return JsonNodes.nullNode();
        }

        return JsonNodes.numberNode(MathUtil.calculateStdDev(numbers));
    }

    private static List<Double> numbers(QueryContext ctx, JsonNode arg0) {
        if (arg0.isEmpty()) {
            return List.of();
        }
        return MathUtil.getDoubleList(ctx, arg0);
    }

    /**
     * 正则完全匹配。
     */
    public static JsonNode match(QueryContext ctx, List<JsonNode> args) {
        requires(args, 2);

        JsonNode arg0 = args.get(0);
        JsonNode arg1 = args.get(1);

        if (JsonNodes.isNull(arg1)) {
            return JsonNodes.booleanNode(false);
        }

        if (!arg0.isEmpty()) {
            String text = JsonNodes.asText(arg0.get(0));
            if (text == null) {
                return JsonNodes.nullNode();
            }
            Pattern pattern = RegexUtil.parse(JsonNodes.asText(arg1));
            return JsonNodes.booleanNode(pattern.matcher(text).matches());
        }

        return JsonNodes.nullNode();
    }

    /**
     * 正则子串搜索。
     */
    public static JsonNode search(QueryContext ctx, List<JsonNode> args) {
        requires(args, 2);

        JsonNode arg0 = args.get(0);
        JsonNode arg1 = args.get(1);

        if (JsonNodes.isNull(arg1)) {
            return JsonNodes.booleanNode(false);
        }

        if (!arg0.isEmpty()) {
            String text = JsonNodes.asText(arg0.get(0));
            if (text == null) {
                return JsonNodes.nullNode();
            }
            Pattern pattern = RegexUtil.parse(JsonNodes.asText(arg1));
            return JsonNodes.booleanNode(pattern.matcher(text).find());
        }

        return JsonNodes.nullNode();
    }

    /**
     * 字符串拼接。
     */
    public static JsonNode concat(QueryContext ctx, List<JsonNode> args) {
        requires(args, 2);

        JsonNode arg0 = args.get(0);
        JsonNode arg1 = args.get(1);

        if (arg1.isArray()) {
            arg1 = !arg1.isEmpty() ? arg1.get(0) : JsonNodes.nullNode();
        }

        if (!arg0.isEmpty()) {
            if (ctx.isMultiple()) {
                ArrayNode results = JsonNodes.arrayNode();

                if (ctx.isExpanded()) {
                    for (JsonNode ignored : arg0) {
                        results.add("");
                    }
                } else {
                    for (JsonNode n1 : arg0) {
                        if (n1.isString()) {
                            results.add(n1.stringValue().concat(text(arg1)));
                        } else {
                            results.add(text(arg1));
                        }
                    }
                }

                return results;
            } else {
                JsonNode n1 = arg0.get(0);
                if (n1.isString()) {
                    return JsonNodes.textNode(n1.stringValue().concat(text(arg1)));
                }
                return JsonNodes.textNode(text(arg1));
            }
        }

        return JsonNodes.nullNode();
    }

    /**
     * 数组追加元素（会修改命中的数组节点）。
     */
    public static JsonNode append(QueryContext ctx, List<JsonNode> args) {
        requires(args, 2);

        JsonNode arg0 = args.get(0);
        JsonNode arg1 = args.get(1);

        if (ctx.isMultiple()) {
            for (JsonNode n1 : arg0) {
                if (n1.isArray()) {
                    ((ArrayNode) n1).add(arg1);
                }
            }
            return arg0;
        } else {
            if (!arg0.isEmpty()) {
                JsonNode n1 = arg0.get(0);
                if (n1.isArray()) {
                    ((ArrayNode) n1).add(arg1);
                }
                return n1;
            }
            return JsonNodes.nullNode();
        }
    }

    private static JsonNode childAt(JsonNode array, int index) {
        if (index < 0) {
            index += array.size();
        }
        JsonNode child = array.get(index);
        return child == null ? JsonNodes.nullNode() : child;
    }

    private static String text(JsonNode node) {
        return JsonNodes.asText(node);
    }

    private static void requires(List<JsonNode> args, int count) {
        if (args.size() != count) {
            throw new JsonPathException("Requires " + count + " parameters");
        }
    }
}
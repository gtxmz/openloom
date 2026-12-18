package com.openloom.common.jsonpath.operator;

import com.openloom.common.jsonpath.JsonNodes;
import com.openloom.common.jsonpath.JsonNodes.NodeType;
import com.openloom.common.jsonpath.JsonPathException;
import com.openloom.common.jsonpath.QueryContext;
import com.openloom.common.jsonpath.filter.Term;
import com.openloom.common.jsonpath.util.RegexUtil;
import tools.jackson.databind.JsonNode;

/**
 * 运算符实现集合。
 *
 * <p>语义基线：noear snack4-jsonpath 4.0.59（Apache License 2.0）。</p>
 *
 */
public final class Operators {
    private Operators() {
    }

    /**
     * 比较运算（`==`、`!=`、`>`、`>=`、`<`、`<=`）。
     */
    public static boolean compare(CompareType type, QueryContext ctx, JsonNode node, Term term) {
        JsonNode left = term.getLeftNode(ctx, node);
        JsonNode right = term.getRightNode(ctx, node);

        if (JsonNodes.isNull(right)) {
            return compareNull(type, left);
        } else if (JsonNodes.isNull(left)) {
            return compareNull(type, right);
        }

        NodeType leftType = JsonNodes.classify(left);
        NodeType rightType = JsonNodes.classify(right);

        if (leftType == rightType) {
            if (leftType == NodeType.STRING) {
                return compareString(type, left.stringValue(), right.stringValue());
            } else if (leftType == NodeType.NUMBER) {
                return compareNumber(type, left.asDouble(), right.asDouble());
            } else if (leftType == NodeType.NULL) {
                return compareNumber(type, 0, 0);
            } else {
                if (type == CompareType.NEQ) {
                    return !left.equals(right);
                } else if (type.hasEq()) {
                    return left.equals(right);
                }
            }
        } else return type == CompareType.NEQ;

        return false;
    }

    private static boolean compareNull(CompareType type, JsonNode other) {
        if (type.hasEq()) {
            return JsonNodes.isNull(other);
        } else if (type == CompareType.NEQ) {
            return !JsonNodes.isNull(other);
        }
        return false;
    }

    private static boolean compareString(CompareType type, String a, String b) {
        int cmp = a.compareTo(b);
        return switch (type) {
            case EQ -> cmp == 0;
            case NEQ -> cmp != 0;
            case GT -> cmp > 0;
            case GTE -> cmp >= 0;
            case LT -> cmp < 0;
            case LTE -> cmp <= 0;
            default -> throw new JsonPathException("Unsupported operator for string: " + type.getCode());
        };
    }

    private static boolean compareNumber(CompareType type, double a, double b) {
        int cmp = Double.compare(a, b);
        return switch (type) {
            case EQ -> cmp == 0;
            case NEQ -> cmp != 0;
            case GT -> cmp > 0;
            case GTE -> cmp >= 0;
            case LT -> cmp < 0;
            case LTE -> cmp <= 0;
            default -> throw new JsonPathException("Unsupported operator for number: " + type.getCode());
        };
    }

    /**
     * 正则完全匹配（`=~`）。
     */
    public static boolean matches(QueryContext ctx, JsonNode node, Term term) {
        JsonNode left = term.getLeftNode(ctx, node);
        JsonNode right = term.getRightNode(ctx, node);

        if (JsonNodes.isValue(left) && JsonNodes.isString(right)) {
            return RegexUtil.parse(right.stringValue()).matcher(left.stringValue()).matches();
        }

        return false;
    }

    /**
     * 集合包含（`in`）。
     */
    public static boolean in(QueryContext ctx, JsonNode node, Term term) {
        JsonNode left = term.getLeftNode(ctx, node);
        JsonNode right = term.getRightNode(ctx, node);

        if (!JsonNodes.isArray(right)) {
            return false;
        }

        return MatchUtil.isValueMatchPlus(right, left);
    }

    /**
     * 集合不包含（`nin`）。
     */
    public static boolean nin(QueryContext ctx, JsonNode node, Term term) {
        JsonNode left = term.getLeftNode(ctx, node);
        JsonNode right = term.getRightNode(ctx, node);

        if (!JsonNodes.isArray(right)) {
            return false;
        }

        return !MatchUtil.isValueMatchPlus(right, left);
    }

    /**
     * 子集判断（`subsetof`）。
     */
    public static boolean subsetof(QueryContext ctx, JsonNode node, Term term) {
        JsonNode left = term.getLeftNode(ctx, node);
        JsonNode right = term.getRightNode(ctx, node);

        if (!JsonNodes.isArray(right) || !JsonNodes.isArray(left)) {
            return false;
        }

        if (left.isEmpty()) {
            return true;
        }

        return doSubsetOf(left, right);
    }

    private static boolean doSubsetOf(JsonNode left, JsonNode right) {
        boolean result = true;
        for (JsonNode ref : left) {
            result &= MatchUtil.isValueMatch(right, ref);
        }
        return result;
    }

    /**
     * 任一匹配（`anyof`）。
     */
    public static boolean anyof(QueryContext ctx, JsonNode node, Term term) {
        JsonNode left = term.getLeftNode(ctx, node);

        if (JsonNodes.isNull(left)) {
            return false;
        }

        JsonNode right = term.getRightNode(ctx, node);
        if (!JsonNodes.isArray(right)) {
            return false;
        }

        for (JsonNode item : right) {
            if (MatchUtil.isValueMatch(left, item)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 无一匹配（`noneof`）。
     */
    public static boolean noneof(QueryContext ctx, JsonNode node, Term term) {
        JsonNode left = term.getLeftNode(ctx, node);
        JsonNode right = term.getRightNode(ctx, node);

        if (!JsonNodes.isArray(right) || !JsonNodes.isArray(left)) {
            return false;
        }

        boolean anyMatched = false;
        for (JsonNode ref : left) {
            anyMatched |= MatchUtil.isValueMatch(right, ref);
        }

        return !anyMatched;
    }

    /**
     * 尺寸比较（`size`）。
     */
    public static boolean size(QueryContext ctx, JsonNode node, Term term) {
        JsonNode left = term.getLeftNode(ctx, node);
        JsonNode right = term.getRightNode(ctx, node);

        if (!JsonNodes.isNumber(right) || JsonNodes.isNull(left)) {
            return false;
        }

        if (JsonNodes.isValue(left)) {
            return left.stringValue().length() == right.asInt();
        }

        return JsonNodes.size(left) == right.asInt();
    }

    /**
     * 空判定（`empty true/false`）。
     */
    public static boolean empty(QueryContext ctx, JsonNode node, Term term) {
        JsonNode left = term.getLeftNode(ctx, node);
        JsonNode right = term.getRightNode(ctx, node);

        if (!JsonNodes.isBoolean(right) || JsonNodes.isNull(left)) {
            return false;
        }

        boolean expected = right.asBoolean();
        return expected == JsonNodes.isEmpty(left);
    }

    /**
     * 前缀（`startsWith`）。
     */
    public static boolean startsWith(QueryContext ctx, JsonNode node, Term term) {
        JsonNode left = term.getLeftNode(ctx, node);

        if (!JsonNodes.isString(left)) {
            return false;
        }

        JsonNode right = term.getRightNode(ctx, node);
        if (JsonNodes.isNull(right)) {
            return false;
        }

        return left.stringValue().startsWith(right.stringValue());
    }

    /**
     * 后缀（`endsWith`）。
     */
    public static boolean endsWith(QueryContext ctx, JsonNode node, Term term) {
        JsonNode left = term.getLeftNode(ctx, node);

        if (!JsonNodes.isString(left)) {
            return false;
        }

        JsonNode right = term.getRightNode(ctx, node);
        if (JsonNodes.isArray(right)) {
            return false;
        }

        return left.stringValue().endsWith(right.stringValue());
    }

    /**
     * 包含（`contains`）：字符串子串或数组元素。
     */
    public static boolean contains(QueryContext ctx, JsonNode node, Term term) {
        JsonNode left = term.getLeftNode(ctx, node);
        JsonNode right = term.getRightNode(ctx, node);

        if (JsonNodes.isArray(left)) {
            for (JsonNode item : left) {
                if (MatchUtil.isValueMatch(item, right)) {
                    return true;
                }
            }
            return false;
        } else if (JsonNodes.isString(left)) {
            if (JsonNodes.isString(right)) {
                return left.stringValue().contains(right.stringValue());
            }
            throw new IllegalArgumentException("expected string but got " + right);
        }

        return false;
    }

    }
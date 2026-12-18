package com.openloom.dataflow.engine.node;

import java.util.List;

/**
 * 属性字段校验规则：随 {@code /dataflow/nodeTypes} 下发，前后端使用同一份声明执行校验，
 * 避免节点规则只在保存/运行时由后端发现。
 *
 * @param kind        规则类型
 * @param pattern     正则（{@link Kind#PATTERN} 使用）
 * @param equalsValue 必须相等的字面量（{@link Kind#EQUALS} 使用，按字符串忽略大小写比较）
 * @param min         数值下限（{@link Kind#MIN} 使用）
 * @param max         数值上限（{@link Kind#MAX} 使用）
 * @param itemField   数组元素内的子字段名（{@link Kind#ITEMS_REQUIRED}、{@link Kind#ITEM_ONE_OF} 使用）
 * @param values      子字段候选值（{@link Kind#ITEM_ONE_OF} 使用；元素缺省视为合法）
 * @param otherField  与本字段比较长度的另一字段名（{@link Kind#SAME_LENGTH} 使用）
 * @param typeField   决定解析方式的类型字段名（{@link Kind#TYPED_VALUE} 使用）
 * @param message     失败提示（缺省时按规则类型生成）
 * @since 0.0.1
 */
public record FieldRule(Kind kind, String pattern, String equalsValue, Double min, Double max,
                        String itemField, List<String> values, String otherField, String typeField,
                        String message) {

    /**
     * 规则类型
     *
     * @since 0.0.1
     */
    public enum Kind {
        /**
         * 正则匹配
         */
        PATTERN,
        /**
         * 必须等于指定字面量
         */
        EQUALS,
        /**
         * 数值下限
         */
        MIN,
        /**
         * 数值上限
         */
        MAX,
        /**
         * 数组元素子字段必填
         */
        ITEMS_REQUIRED,
        /**
         * 数组元素子字段取值受限
         */
        ITEM_ONE_OF,
        /**
         * 与另一字段的数组长度相等
         */
        SAME_LENGTH,
        /**
         * 按另一字段声明的类型解析本字段值
         */
        TYPED_VALUE
    }

    /**
     * 归一候选值集合（null 视为空）
     */
    public FieldRule {
        values = values == null ? List.of() : List.copyOf(values);
    }

    /**
     * 正则匹配规则
     *
     * @param pattern 正则（全匹配）
     * @param message 失败提示
     * @return 规则
     */
    public static FieldRule pattern(String pattern, String message) {
        return new FieldRule(Kind.PATTERN, pattern, null, null, null, null, List.of(), null, null, message);
    }

    /**
     * 必须等于指定字面量（忽略大小写）
     *
     * @param value   期望值
     * @param message 失败提示
     * @return 规则
     */
    public static FieldRule mustEqual(String value, String message) {
        return new FieldRule(Kind.EQUALS, null, value, null, null, null, List.of(), null, null, message);
    }

    /**
     * 数值下限
     *
     * @param value   下限
     * @param message 失败提示
     * @return 规则
     */
    public static FieldRule min(Number value, String message) {
        return new FieldRule(Kind.MIN, null, null, value == null ? null : value.doubleValue(), null,
                null, List.of(), null, null, message);
    }

    /**
     * 数值上限
     *
     * @param value   上限
     * @param message 失败提示
     * @return 规则
     */
    public static FieldRule max(Number value, String message) {
        return new FieldRule(Kind.MAX, null, null, null, value == null ? null : value.doubleValue(),
                null, List.of(), null, null, message);
    }

    /**
     * 数组元素子字段必填
     *
     * @param itemField 元素子字段名
     * @param message   失败提示
     * @return 规则
     */
    public static FieldRule itemsRequired(String itemField, String message) {
        return new FieldRule(Kind.ITEMS_REQUIRED, null, null, null, null, itemField, List.of(), null, null, message);
    }

    /**
     * 数组元素子字段取值受限（元素未设置该字段时放行）
     *
     * @param itemField 元素子字段名
     * @param values    允许的取值（忽略大小写）
     * @param message   失败提示
     * @return 规则
     */
    public static FieldRule itemOneOf(String itemField, List<String> values, String message) {
        return new FieldRule(Kind.ITEM_ONE_OF, null, null, null, null, itemField, values, null, null, message);
    }

    /**
     * 与另一字段的数组长度相等
     *
     * @param otherField 另一字段名
     * @param message    失败提示
     * @return 规则
     */
    public static FieldRule sameLength(String otherField, String message) {
        return new FieldRule(Kind.SAME_LENGTH, null, null, null, null, null, List.of(), otherField, null, message);
    }

    /**
     * 按另一字段声明的类型解析本字段值
     *
     * @param typeField 类型字段名（取值为 NUMBER/BOOLEAN/JSON 时生效，其余按字符串放行）
     * @param message   失败提示
     * @return 规则
     */
    public static FieldRule typedValue(String typeField, String message) {
        return new FieldRule(Kind.TYPED_VALUE, null, null, null, null, null, List.of(), null, typeField, message);
    }
}

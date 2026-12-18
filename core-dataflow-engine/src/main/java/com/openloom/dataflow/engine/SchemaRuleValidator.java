package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.JsonUtils;
import com.openloom.dataflow.engine.node.FieldRule;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import org.noear.solon.annotation.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 属性 schema 规则执行器：消费 {@link PropertyField#rules()} 与 required/visibleWhen，在节点执行前统一校验。
 * <p>规则真源在后端属性 schema（前端属性面板同源消费），避免节点规则只散落在各节点 validate 中、
 * 且保证保存/试运行/真实运行/校验接口四条链路口径一致。</p>
 *
 * @since 0.0.1
 */
@Component
public class SchemaRuleValidator {

    /**
     * visibleWhen 单条件语法（与前端 propertyVisible 一致）
     */
    private static final Pattern CONDITION_PATTERN =
            Pattern.compile("^([A-Za-z_$][\\w$]*)\\s*(==|!=)\\s*(?:'([^']*)'|\"([^\"]*)\"|([^\\s]+))$");

    /**
     * 校验单个节点的属性配置
     *
     * @param node    节点定义
     * @param handler 节点处理器（提供属性 schema）
     * @throws BusinessException 配置不合法时
     */
    public void validate(DfNodeSpec node, NodeHandler handler) {
        validate(node, handler, null);
    }

    /**
     * 校验单个节点的属性配置（收集模式：问题逐条记录，不中断）
     *
     * @param node    节点定义
     * @param handler 节点处理器（提供属性 schema）
     * @param sink    问题收集槽
     */
    public void validateCollect(DfNodeSpec node, NodeHandler handler, ValidationReport.Sink sink) {
        validate(node, handler, sink);
    }

    /**
     * 校验单个节点的属性配置（sink 为 null 时首个问题即抛业务异常，非 null 时逐条收集）
     *
     * @param node    节点定义
     * @param handler 节点处理器（提供属性 schema）
     * @param sink    问题收集槽（null=抛异常模式）
     */
    private void validate(DfNodeSpec node, NodeHandler handler, ValidationReport.Sink sink) {
        List<PropertyField> schema = handler.propertySchema();
        if (schema.isEmpty()) {
            return;
        }
        Map<String, Object> properties = node.getProperties() == null ? Map.of() : node.getProperties();
        Map<String, Object> defaults = defaultsOf(schema);
        String prefix = "节点「" + displayName(node) + "」";
        // 先整体检查必填，避免同一节点同时缺多个条件字段时先报规则类错误
        for (PropertyField field : schema) {
            if (!visible(field, properties, defaults)) {
                continue;
            }
            if (field.required() && empty(effectiveValue(field, properties, defaults))) {
                fail(sink, node, field.name(), prefix + "缺少必填配置：" + field.label());
            }
        }
        for (PropertyField field : schema) {
            if (!visible(field, properties, defaults)) {
                continue;
            }
            Object value = effectiveValue(field, properties, defaults);
            if (empty(value)) {
                continue;
            }
            String controlError = validateControlType(field, value, prefix);
            if (controlError != null) {
                fail(sink, node, field.name(), controlError);
                continue;
            }
            for (FieldRule rule : field.rules()) {
                String ruleError = applyRule(rule, field, value, properties, defaults, prefix);
                if (ruleError != null) {
                    fail(sink, node, field.name(), ruleError);
                    break;
                }
            }
        }
    }

    /**
     * 记录或抛出属性问题（sink 为 null 时抛业务异常，非 null 时记录后继续）
     *
     * @param sink    问题收集槽（null=抛异常模式）
     * @param node    节点定义
     * @param field   属性名
     * @param message 问题说明
     */
    private void fail(ValidationReport.Sink sink, DfNodeSpec node, String field, String message) {
        if (sink == null) {
            throw new BusinessException(message);
        }
        sink.add(ValidationReport.CODE_PROPERTY, node.getId(), field, message);
    }

    /**
     * 字段默认值表
     *
     * @param schema 属性 schema
     * @return 字段名 → 默认值
     */
    private Map<String, Object> defaultsOf(List<PropertyField> schema) {
        Map<String, Object> defaults = new LinkedHashMap<>();
        for (PropertyField field : schema) {
            defaults.put(field.name(), field.defaultValue());
        }
        return defaults;
    }

    /**
     * 字段有效值：节点配置优先，缺失时回退 schema 默认值
     *
     * @param field      属性字段
     * @param properties 节点配置
     * @param defaults   默认值表
     * @return 有效值
     */
    private Object effectiveValue(PropertyField field, Map<String, Object> properties, Map<String, Object> defaults) {
        Object value = properties.get(field.name());
        return value == null ? defaults.get(field.name()) : value;
    }

    /**
     * 判断字段在当前配置下是否可见（visibleWhen 求值，非法表达式按可见处理）
     *
     * @param field      属性字段
     * @param properties 节点配置
     * @param defaults   默认值表
     * @return 是否可见
     */
    private boolean visible(PropertyField field, Map<String, Object> properties, Map<String, Object> defaults) {
        String expression = field.visibleWhen();
        if (expression == null || expression.isBlank()) {
            return true;
        }
        for (String part : expression.split("&&")) {
            Matcher matcher = CONDITION_PATTERN.matcher(part.trim());
            if (!matcher.matches()) {
                return true;
            }
            String name = matcher.group(1);
            boolean negate = "!=".equals(matcher.group(2));
            String literal = matcher.group(3) != null ? matcher.group(3)
                    : matcher.group(4) != null ? matcher.group(4) : matcher.group(5);
            Object actual = properties.get(name);
            if (actual == null) {
                actual = defaults.get(name);
            }
            boolean hit = text(actual).equals(literal);
            if (negate ? hit : !hit) {
                return false;
            }
        }
        return true;
    }

    /**
     * 控件类型基础校验（数字/布尔/JSON/列清单/选表结构）
     *
     * @param field  属性字段
     * @param value  有效值
     * @param prefix 提示前缀
     */
    private String validateControlType(PropertyField field, Object value, String prefix) {
        switch (field.type()) {
            case "number" -> {
                if (!isNumber(value)) {
                    return prefix + field.label() + "必须是数字";
                }
            }
            case "boolean" -> {
                if (!isBoolean(value)) {
                    return prefix + field.label() + "必须是布尔值";
                }
            }
            case "json", "record-list", "db-column-mapping" -> {
                if (value instanceof String text && !text.isBlank() && !parsableJson(text)) {
                    return prefix + field.label() + "不是合法 JSON";
                }
            }
            case "column-list", "var-list" -> {
                if (value instanceof String text && !text.isBlank() && !looksLikeList(text)) {
                    return prefix + field.label() + "必须是列/变量清单";
                }
                if (value instanceof Collection<?> collection) {
                    for (Object item : collection) {
                        if (item instanceof Map<?, ?> || item instanceof Collection<?>) {
                            return prefix + field.label() + "必须是列/变量清单";
                        }
                    }
                }
            }
            case "table" -> {
                if (value instanceof String text && !text.isBlank() && !tableRefOf(text)) {
                    return prefix + "选表配置格式错误：期望包含 catalog/schema/table 的对象";
                }
                if (value instanceof Map<?, ?> map && empty(map.get("table"))) {
                    return prefix + "选表配置格式错误：期望包含 catalog/schema/table 的对象";
                }
            }
            case "assignee-list" -> {
                return validateAssigneeList(value, prefix, field.label());
            }
            case "channel-select" -> {
                if (value instanceof Map<?, ?> map && empty(map.get("channelId"))) {
                    return prefix + field.label() + "配置格式错误：缺少 channelId";
                }
            }
            case "subflow" -> {
                return validateSubflow(value, prefix, field.label());
            }
            default -> {
            }
        }
        return null;
    }

    /**
     * 校验接收人配置（对象形态：matchMode 仅 OR/AND，四类接收目标须为集合/逗号清单）
     *
     * @param value  有效值
     * @param prefix 提示前缀
     * @param label  字段标签
     */
    private String validateAssigneeList(Object value, String prefix, String label) {
        Object parsed = value;
        if (value instanceof String text) {
            if (text.isBlank()) {
                return null;
            }
            try {
                parsed = JsonUtils.deserialize(text);
            } catch (RuntimeException e) {
                return prefix + label + "不是合法 JSON";
            }
        }
        if (!(parsed instanceof Map<?, ?> map)) {
            return prefix + label + "必须是对象";
        }
        Object matchMode = map.get("matchMode");
        if (!empty(matchMode)) {
            String mode = text(matchMode).trim().toUpperCase();
            if (!"OR".equals(mode) && !"AND".equals(mode)) {
                return prefix + label + "的匹配方式仅支持 OR/AND";
            }
        }
        for (String key : List.of("users", "depts", "roles", "posts")) {
            Object target = map.get(key);
            if (target instanceof Map<?, ?>) {
                return prefix + label + "的 " + key + " 必须为标识清单";
            }
        }
        return null;
    }

    /**
     * 校验子流程定义（对象或 JSON 文本，须包含非空 nodes）
     *
     * @param value  有效值
     * @param prefix 提示前缀
     * @param label  字段标签
     */
    private String validateSubflow(Object value, String prefix, String label) {
        Object parsed = value;
        if (value instanceof String text) {
            if (text.isBlank()) {
                return null;
            }
            try {
                parsed = JsonUtils.deserialize(text);
            } catch (RuntimeException e) {
                return prefix + label + "不是合法 JSON";
            }
        } else if (!(parsed instanceof Map<?, ?>)) {
            // 兼容对象形态（子流程定义对象）：序列化后按对象结构校验
            try {
                parsed = JsonUtils.deserialize(JsonUtils.serialize(parsed));
            } catch (RuntimeException e) {
                return prefix + label + "格式错误";
            }
        }
        if (!(parsed instanceof Map<?, ?> map)) {
            return prefix + label + "必须是对象";
        }
        Object nodes = map.get("nodes");
        if (!(nodes instanceof Collection<?> collection) || collection.isEmpty()) {
            return prefix + label + "为空，请先编辑内部流程";
        }
        return null;
    }

    /**
     * 执行单条规则
     *
     * @param rule       规则
     * @param field      属性字段
     * @param value      有效值
     * @param properties 节点配置
     * @param defaults   默认值表
     * @param prefix     提示前缀
     */
    private String applyRule(FieldRule rule, PropertyField field, Object value, Map<String, Object> properties,
                             Map<String, Object> defaults, String prefix) {
        String message = rule.message() == null || rule.message().isBlank() ? null : rule.message();
        try {
            switch (rule.kind()) {
                case PATTERN -> {
                    if (rule.pattern() != null && !Pattern.compile(rule.pattern()).matcher(text(value)).matches()) {
                        return prefix + orDefault(message, field.label() + "格式不合法");
                    }
                }
                case EQUALS -> {
                    if (!text(value).equalsIgnoreCase(text(rule.equalsValue()))) {
                        return prefix + orDefault(message, field.label() + "取值不合法");
                    }
                }
                case MIN -> {
                    double number = requireNumber(value, prefix, field.label());
                    if (rule.min() != null && number < rule.min()) {
                        return prefix + orDefault(message,
                                field.label() + "不能小于 " + trimNumber(rule.min()));
                    }
                }
                case MAX -> {
                    double number = requireNumber(value, prefix, field.label());
                    if (rule.max() != null && number > rule.max()) {
                        return prefix + orDefault(message,
                                field.label() + "不能大于 " + trimNumber(rule.max()));
                    }
                }
                case ITEMS_REQUIRED -> {
                    for (Map<String, Object> item : objectList(value, prefix, field.label())) {
                        if (empty(item.get(rule.itemField()))) {
                            return prefix + orDefault(message, "存在未设置的项");
                        }
                    }
                }
                case ITEM_ONE_OF -> {
                    for (Map<String, Object> item : objectList(value, prefix, field.label())) {
                        Object itemValue = item.get(rule.itemField());
                        if (empty(itemValue)) {
                            continue;
                        }
                        boolean matched = rule.values().stream()
                                .anyMatch(candidate -> candidate.equalsIgnoreCase(text(itemValue)));
                        if (!matched) {
                            return prefix + orDefault(message,
                                    field.label() + "存在不支持的取值：" + text(itemValue));
                        }
                    }
                }
                case SAME_LENGTH -> {
                    Object other = properties.get(rule.otherField());
                    if (other == null) {
                        other = defaults.get(rule.otherField());
                    }
                    if (asList(value).size() != asList(other).size()) {
                        return prefix + orDefault(message,
                                field.label() + "与 " + rule.otherField() + " 数量不一致");
                    }
                }
                case TYPED_VALUE -> {
                    Object typeValue = properties.get(rule.typeField());
                    if (typeValue == null) {
                        typeValue = defaults.get(rule.typeField());
                    }
                    return validateTypedValue(text(typeValue).toUpperCase(), value, prefix, message, field.label());
                }
                default -> {
                }
            }
        } catch (BusinessException e) {
            // objectList/requireNumber 等辅助方法仍按原语义抛业务异常，此处转为可收集的问题说明
            return e.getMessage();
        }
        return null;
    }

    /**
     * 按类型字段解析值（NUMBER/BOOLEAN/JSON 生效，其余按字符串放行）
     *
     * @param type    类型
     * @param value   值
     * @param prefix  提示前缀
     * @param message 自定义提示
     * @param label   字段标签
     */
    private String validateTypedValue(String type, Object value, String prefix, String message, String label) {
        switch (type) {
            case "NUMBER" -> {
                if (value instanceof Number) {
                    return null;
                }
                try {
                    new BigDecimal(text(value).trim());
                } catch (NumberFormatException e) {
                    return prefix + orDefault(message, label + "不是合法数字");
                }
            }
            case "BOOLEAN" -> {
                if (value instanceof Boolean) {
                    return null;
                }
                String text = text(value).trim();
                if (!"true".equalsIgnoreCase(text) && !"false".equalsIgnoreCase(text)) {
                    return prefix + orDefault(message, label + "不是合法布尔值");
                }
            }
            case "JSON" -> {
                if (value instanceof String text && !text.isBlank() && !parsableJson(text)) {
                    return prefix + orDefault(message, label + "不是合法 JSON");
                }
            }
            default -> {
            }
        }
        return null;
    }

    /**
     * 解析 JSON 对象数组（非数组或元素非对象时报错）
     *
     * @param value  值
     * @param prefix 提示前缀
     * @param label  字段标签
     * @return 对象元素清单
     */
    private List<Map<String, Object>> objectList(Object value, String prefix, String label) {
        Object parsed = value;
        if (value instanceof String text) {
            try {
                parsed = JsonUtils.deserialize(text);
            } catch (RuntimeException e) {
                throw new BusinessException(prefix + label + "不是合法 JSON");
            }
        }
        List<Map<String, Object>> result = new ArrayList<>();
        if (parsed instanceof Collection<?> collection) {
            for (Object item : collection) {
                if (item instanceof Map<?, ?> map) {
                    Map<String, Object> copy = new LinkedHashMap<>();
                    map.forEach((key, itemValue) -> copy.put(String.valueOf(key), itemValue));
                    result.add(copy);
                }
            }
            return result;
        }
        throw new BusinessException(prefix + label + "必须是数组");
    }

    /**
     * 值转字符串（null → 空串）
     *
     * @param value 值
     * @return 文本
     */
    private String text(Object value) {
        if (value == null) {
            return "";
        }
        return String.valueOf(value);
    }

    /**
     * 数值转换（失败抛业务异常）
     *
     * @param value  值
     * @param prefix 提示前缀
     * @param label  字段标签
     * @return 数值
     */
    private double requireNumber(Object value, String prefix, String label) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        try {
            return new BigDecimal(text(value).trim()).doubleValue();
        } catch (NumberFormatException e) {
            throw new BusinessException(prefix + label + "必须是数字");
        }
    }

    /**
     * 判断是否空值（null/空白串/空集合/空 Map）
     *
     * @param value 值
     * @return 空返回 true
     */
    private boolean empty(Object value) {
        if (value == null) {
            return true;
        }
        if (value instanceof String text) {
            return text.isBlank();
        }
        if (value instanceof Collection<?> collection) {
            return collection.isEmpty();
        }
        if (value instanceof Map<?, ?> map) {
            return map.isEmpty();
        }
        return false;
    }

    /**
     * 判断值是否可当数字
     *
     * @param value 值
     * @return 可当数字返回 true
     */
    private boolean isNumber(Object value) {
        if (value instanceof Number) {
            return true;
        }
        try {
            new BigDecimal(text(value).trim());
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /**
     * 判断值是否可当布尔
     *
     * @param value 值
     * @return 可当布尔返回 true
     */
    private boolean isBoolean(Object value) {
        if (value instanceof Boolean) {
            return true;
        }
        String text = text(value).trim();
        return "true".equalsIgnoreCase(text) || "false".equalsIgnoreCase(text);
    }

    /**
     * 判断文本是否为合法 JSON
     *
     * @param text 文本
     * @return 合法返回 true
     */
    private boolean parsableJson(String text) {
        try {
            JsonUtils.deserialize(text);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * 判断文本是否可按列清单解析（JSON 数组或逗号分隔）
     *
     * @param text 文本
     * @return 可解析返回 true
     */
    private boolean looksLikeList(String text) {
        String trimmed = text.trim();
        if (trimmed.startsWith("[")) {
            try {
                return JsonUtils.deserialize(trimmed) instanceof Collection<?>;
            } catch (RuntimeException e) {
                return false;
            }
        }
        return true;
    }

    /**
     * 判断文本是否为合法选表配置
     *
     * @param text 文本
     * @return 合法返回 true
     */
    private boolean tableRefOf(String text) {
        try {
            return JsonUtils.deserialize(text) instanceof Map<?, ?> map && !empty(map.get("table"));
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * 值转集合（数组/JSON 数组文本/逗号分隔文本）
     *
     * @param value 值
     * @return 集合
     */
    private List<Object> asList(Object value) {
        if (value == null) {
            return List.of();
        }
        if (value instanceof Collection<?> collection) {
            return new ArrayList<>(collection);
        }
        String text = text(value).trim();
        if (text.isEmpty()) {
            return List.of();
        }
        if (text.startsWith("[")) {
            try {
                Object parsed = JsonUtils.deserialize(text);
                if (parsed instanceof Collection<?> collection) {
                    return new ArrayList<>(collection);
                }
            } catch (RuntimeException ignored) {
                // 解析失败按逗号分隔兜底
            }
        }
        List<Object> items = new ArrayList<>();
        for (String part : text.split(",")) {
            if (!part.isBlank()) {
                items.add(part.trim());
            }
        }
        return items;
    }

    /**
     * 数值展示（去掉无意义的小数位）
     *
     * @param value 数值
     * @return 文本
     */
    private String trimNumber(Double value) {
        if (value == null) {
            return "";
        }
        return value == Math.rint(value) ? String.valueOf(value.longValue()) : String.valueOf(value);
    }

    /**
     * 提示文案兜底
     *
     * @param message 自定义提示
     * @param fallback 默认提示
     * @return 提示
     */
    private String orDefault(String message, String fallback) {
        return message == null ? fallback : message;
    }

    /**
     * 节点展示名（名称为空用 ID）
     *
     * @param node 节点定义
     * @return 展示名
     */
    private String displayName(DfNodeSpec node) {
        return node.getName() == null || node.getName().isBlank() ? node.getId() : node.getName();
    }
}

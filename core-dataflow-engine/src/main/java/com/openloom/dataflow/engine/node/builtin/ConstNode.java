package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.JsonUtils;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.Row;
import com.openloom.dataflow.engine.node.FieldRule;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import org.noear.solon.annotation.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 常量输入节点：定义「名称 + 值」，运行前注入变量通道，下游用 {@code {{ 名称 }}} 引用。
 * <p>值类型支持字符串/数字/布尔/JSON；同名单列输出保留，需要连线取数的场景可继续使用。</p>
 *
 * @since 0.0.1
 */
@Component
public class ConstNode implements NodeHandler {

    /**
     * 值类型：字符串
     */
    private static final String TYPE_STRING = "STRING";
    /**
     * 值类型：数字
     */
    private static final String TYPE_NUMBER = "NUMBER";
    /**
     * 值类型：布尔
     */
    private static final String TYPE_BOOLEAN = "BOOLEAN";
    /**
     * 值类型：JSON（对象/数组）
     */
    private static final String TYPE_JSON = "JSON";

    @Override
    public String type() {
        return "builtin:const";
    }

    @Override
    public String displayName() {
        return "常量输入";
    }

    @Override
    public String group() {
        return "read";
    }

    @Override
    public String description() {
        return "定义常量变量（名称+值），运行前注入变量通道，下游用 {{ 名称 }} 引用";
    }

    @Override
    public int inputArity() {
        return 0;
    }

    @Override
    public int outputArity() {
        return 1;
    }

    @Override
    public List<PropertyField> propertySchema() {
        return List.of(
                new PropertyField("name", "名称", "string", true, List.of(), null, "常量名称",
                        "变量名，下游用 {{ 名称 }} 引用")
                        .withRule(FieldRule.pattern("[\\p{L}_$][\\p{L}\\p{N}_$]*",
                                "名称不合法：需为变量名（字母/中文/下划线开头，不含空格与符号）")),
                new PropertyField("valueType", "值类型", "select", true, List.of(
                        new PropertyField.PropertyOption(TYPE_STRING, "字符串"),
                        new PropertyField.PropertyOption(TYPE_NUMBER, "数字"),
                        new PropertyField.PropertyOption(TYPE_BOOLEAN, "布尔"),
                        new PropertyField.PropertyOption(TYPE_JSON, "JSON（对象/数组）")
                ), TYPE_STRING, null, "切换类型时按新类型转换现有值"),
                new PropertyField("value", "值", "typed-value", true, List.of(), null, "",
                        "按所选类型编辑，可切换 JSON 编辑模式")
                        .withRule(FieldRule.typedValue("valueType", "值不是合法数字/布尔值/JSON"))
        );
    }

    @Override
    public Map<String, Object> predefinedVars(Map<String, Object> properties) {
        String name = nameOf(properties);
        if (name.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> vars = new HashMap<>();
        vars.put(name, normalize(name, properties));
        return vars;
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
        String name = nameOf(ctx.properties());
        Object value = normalize(name, ctx.properties());
        ctx.reportRows(0, 1);
        List<Row> rows = new ArrayList<>(1);
        rows.add(new Row(new Object[]{value}));
        return new DataSet[]{DataSet.of(DataSet.columnsOf(name), rows)};
    }

    /**
     * 读取常量名称（去空白）
     *
     * @param properties 节点配置
     * @return 名称，未配置为空串
     */
    private String nameOf(Map<String, Object> properties) {
        Object name = properties.get("name");
        return name == null ? "" : String.valueOf(name).trim();
    }

    /**
     * 按值类型归一配置值
     *
     * @param name       常量名称（错误提示用）
     * @param properties 节点配置
     * @return 归一后的值
     * @throws BusinessException 值缺失或格式不合法时
     */
    private Object normalize(String name, Map<String, Object> properties) {
        String type = properties.get("valueType") == null
                ? TYPE_STRING : String.valueOf(properties.get("valueType")).trim().toUpperCase();
        Object raw = properties.get("value");
        return switch (type) {
            case TYPE_NUMBER -> toNumber(name, raw);
            case TYPE_BOOLEAN -> toBoolean(name, raw);
            case TYPE_JSON -> toJson(name, raw);
            default -> raw == null ? "" : (raw instanceof String text ? text : String.valueOf(raw));
        };
    }

    /**
     * 数字类型归一
     *
     * @param name 常量名称
     * @param raw  原始值
     * @return 数字
     */
    private BigDecimal toNumber(String name, Object raw) {
        if (raw instanceof Number number) {
            return new BigDecimal(number.toString());
        }
        String text = raw == null ? "" : String.valueOf(raw).trim();
        if (text.isEmpty()) {
            throw new BusinessException("常量[" + name + "]未配置值");
        }
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException e) {
            throw new BusinessException("常量[" + name + "]的值不是合法数字：" + text);
        }
    }

    /**
     * 布尔类型归一
     *
     * @param name 常量名称
     * @param raw  原始值
     * @return 布尔值
     */
    private Boolean toBoolean(String name, Object raw) {
        if (raw instanceof Boolean value) {
            return value;
        }
        String text = raw == null ? "" : String.valueOf(raw).trim();
        if (text.isEmpty()) {
            return Boolean.FALSE;
        }
        if (!"true".equalsIgnoreCase(text) && !"false".equalsIgnoreCase(text)) {
            throw new BusinessException("常量[" + name + "]的值不是合法布尔值：" + text);
        }
        return Boolean.parseBoolean(text);
    }

    /**
     * JSON 类型归一
     *
     * @param name 常量名称
     * @param raw  原始值
     * @return 对象/数组
     */
    private Object toJson(String name, Object raw) {
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof String text)) {
            return raw;
        }
        if (text.isBlank()) {
            return null;
        }
        try {
            return JsonUtils.deserialize(text);
        } catch (RuntimeException e) {
            throw new BusinessException("常量[" + name + "]的值不是合法 JSON：" + e.getMessage());
        }
    }
}

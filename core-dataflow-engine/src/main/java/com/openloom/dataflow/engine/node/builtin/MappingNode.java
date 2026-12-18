package com.openloom.dataflow.engine.node.builtin;

import com.openloom.dataflow.engine.BatchIterators;
import com.openloom.dataflow.engine.ColumnSchema;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.Row;
import com.openloom.dataflow.engine.StreamDataSet;
import com.openloom.dataflow.engine.node.FieldRule;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import org.noear.solon.annotation.Component;
import org.noear.solon.expression.Expression;
import org.noear.solon.expression.snel.SnEL;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 字段映射节点：按表达式逐行计算目标列（APPEND 追加 / REPLACE 覆盖已有列），支持剔除列与简单类型转换。
 *
 * @since 0.0.1
 */
@Component
public class MappingNode implements NodeHandler {
    /**
     * 追加模式
     */
    private static final String MODE_APPEND = "APPEND";
    /**
     * 覆盖模式
     */
    private static final String MODE_REPLACE = "REPLACE";

    @Override
    public String type() {
        return "builtin:mapping";
    }

    @Override
    public String displayName() {
        return "字段映射";
    }

    @Override
    public String description() {
        return "按表达式生成目标列；表达式可使用行字段名或 row.字段名，以及上下文变量";
    }

    @Override
    public int inputArity() {
        return 1;
    }

    @Override
    public int outputArity() {
        return 1;
    }

    @Override
    public List<PropertyField> propertySchema() {
        return List.of(
                new PropertyField("mappings", "映射项", "record-list", true, List.of(), null,
                        "[{\"target\":\"statusName\",\"expr\":\"status == 1 ? '启用' : '停用'\"}]",
                        "每行一个目标列：目标列名、表达式、可选类型转换")
                        .withItemFields(List.of(
                                new PropertyField("target", "目标列", "string", true, List.of(), null, null,
                                        "输出列名"),
                                new PropertyField("expr", "表达式", "string", false, List.of(), null,
                                        "status == 1 ? '启用' : '停用'",
                                        "SnEL 表达式；可引用行字段与 row.字段，留空输出 null"),
                                PropertyField.select("type", "类型转换", List.of(
                                        new PropertyField.PropertyOption("none", "不转换"),
                                        new PropertyField.PropertyOption("string", "字符串"),
                                        new PropertyField.PropertyOption("number", "数字"),
                                        new PropertyField.PropertyOption("boolean", "布尔")), "none")))
                        .withRule(FieldRule.itemsRequired("target", "存在未设置目标列的映射项")),
                PropertyField.select("mode", "写入模式", List.of(
                        new PropertyField.PropertyOption("APPEND", "追加列"),
                        new PropertyField.PropertyOption("REPLACE", "覆盖同名列"))),
                new PropertyField("dropColumns", "剔除列", "column-list", false, List.of(), null, null, "输出前剔除的列")
                        .withColumnSource("input:0")
        );
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
        DataSet upstream = inputs.getFirst();
        List<Map<String, Object>> mappings = Props.objectList(ctx.properties().get("mappings"));
        String mode = ctx.str("mode").isBlank() ? MODE_APPEND : ctx.str("mode").toUpperCase();
        Set<String> dropColumns = new HashSet<>(Props.stringList(ctx.properties().get("dropColumns")));
        List<ColumnSchema> inputColumns = upstream.columns();
        // 编译期预计算：输出列布局、剔除掩码、目标列下标与映射表达式文本
        int[] inputToOutput = new int[inputColumns.size()];
        List<ColumnSchema> outputColumns = new ArrayList<>(inputColumns.size() + mappings.size());
        Map<String, Integer> outputIndex = new LinkedHashMap<>();
        for (int i = 0; i < inputColumns.size(); i++) {
            ColumnSchema column = inputColumns.get(i);
            if (dropColumns.contains(column.name())) {
                inputToOutput[i] = -1;
                continue;
            }
            inputToOutput[i] = outputColumns.size();
            outputIndex.put(column.name(), outputColumns.size());
            outputColumns.add(column);
        }
        int[] targetPositions = new int[mappings.size()];
        String[] expressions = new String[mappings.size()];
        String[] types = new String[mappings.size()];
        for (int k = 0; k < mappings.size(); k++) {
            Map<String, Object> mapping = mappings.get(k);
            String target = String.valueOf(mapping.get("target"));
            Integer position = outputIndex.get(target);
            if (position == null) {
                position = outputColumns.size();
                outputIndex.put(target, position);
                outputColumns.add(new ColumnSchema(target, kindOf(mapping.get("type")), null));
            }
            targetPositions[k] = position;
            Object expr = mapping.get("expr");
            expressions[k] = expr == null ? "" : String.valueOf(expr).trim();
            Object type = mapping.get("type");
            types[k] = type == null ? "" : String.valueOf(type).toLowerCase();
        }
        int outputWidth = outputColumns.size();
        boolean replaceMode = MODE_REPLACE.equals(mode);
        // 编译期预判每个映射项是否真正落值：列布局对整条流恒定，与行数据无关
        // 未剔除的输入列在 APPEND 模式保持原值；同一目标列以首个映射为准
        boolean[] occupied = new boolean[outputWidth];
        for (int position : inputToOutput) {
            if (position >= 0) {
                occupied[position] = true;
            }
        }
        boolean[] writeEnabled = new boolean[mappings.size()];
        for (int k = 0; k < mappings.size(); k++) {
            int position = targetPositions[k];
            if (replaceMode) {
                writeEnabled[k] = true;
            } else if (!occupied[position]) {
                writeEnabled[k] = true;
                occupied[position] = true;
            }
        }
        Map<String, Object> vars = ctx.evalVars();
        Map<String, Integer> inputIndex = RowContexts.indexOf(inputColumns);
        // 首个非空批才解析表达式：保持“空上游不校验表达式”的既有行为
        Expression<?>[] compiled = new Expression<?>[mappings.size()];
        DataSet result = StreamDataSet.wrap(upstream, outputColumns, source ->
                BatchIterators.transform(source, rows -> {
                    List<Row> output = new ArrayList<>(rows.size());
                    for (Row row : rows) {
                        Object[] values = new Object[outputWidth];
                        for (int i = 0; i < inputColumns.size(); i++) {
                            int position = inputToOutput[i];
                            if (position >= 0) {
                                values[position] = row.get(i);
                            }
                        }
                        java.util.function.Function<String, Object> evaluator = RowContexts.of(vars, inputIndex, inputColumns, row);
                        for (int k = 0; k < mappings.size(); k++) {
                            Object value;
                            if (expressions[k].isEmpty()) {
                                value = null;
                            } else {
                                Expression<?> expr = compiled[k];
                                if (expr == null) {
                                    expr = SnEL.parse(expressions[k]);
                                    compiled[k] = expr;
                                }
                                value = expr.eval(evaluator);
                            }
                            value = convert(value, types[k]);
                            if (writeEnabled[k]) {
                                values[targetPositions[k]] = value;
                            }
                        }
                        output.add(new Row(values));
                    }
                    return output;
                }));
        return new DataSet[]{result};
    }

    /**
     * 类型转换
     *
     * @param value 原值
     * @param type  目标类型（小写 string/number/boolean，空=不转换）
     * @return 转换值
     */
    private Object convert(Object value, String type) {
        if (value == null || type.isEmpty() || "none".equals(type)) {
            return value;
        }
        return switch (type) {
            case "string" -> String.valueOf(value);
            case "number" -> value instanceof Number ? value : new BigDecimal(String.valueOf(value));
            case "boolean" -> value instanceof Boolean ? value : Boolean.parseBoolean(String.valueOf(value));
            default -> value;
        };
    }

    /**
     * 类型标记映射（配置项类型 → 平台语义列类型）
     *
     * @param type 配置类型
     * @return 语义列类型
     */
    private DynamicColumnKind kindOf(Object type) {
        if (type == null) {
            return DynamicColumnKind.AUTO;
        }
        return switch (String.valueOf(type).toLowerCase()) {
            case "string" -> DynamicColumnKind.STRING;
            case "number" -> DynamicColumnKind.DECIMAL;
            case "boolean" -> DynamicColumnKind.BOOLEAN;
            default -> DynamicColumnKind.AUTO;
        };
    }
}

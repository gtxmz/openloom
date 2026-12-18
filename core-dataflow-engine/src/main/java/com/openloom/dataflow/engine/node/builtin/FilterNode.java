package com.openloom.dataflow.engine.node.builtin;

import com.openloom.dataflow.engine.BatchIterators;
import com.openloom.dataflow.engine.ColumnSchema;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.Row;
import com.openloom.dataflow.engine.StreamDataSet;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import org.noear.solon.annotation.Component;
import org.noear.solon.expression.Expression;
import org.noear.solon.expression.snel.SnEL;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 行过滤节点：按 SnEL 布尔表达式保留满足条件的行（表达式可使用行字段名、row.字段名与上下文变量）。
 *
 * @since 0.0.1
 */
@Component
public class FilterNode implements NodeHandler {

    @Override
    public String type() {
        return "builtin:filter";
    }

    @Override
    public String displayName() {
        return "行过滤";
    }

    @Override
    public String group() {
        return "process";
    }

    @Override
    public String description() {
        return "按表达式过滤行：为真的行保留；表达式为空时透传全部行";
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
                new PropertyField("expression", "过滤表达式", "expr", false, List.of(), null,
                        "amount > 0 && status == 'PAID'", "SnEL 布尔表达式；行字段可直接引用")
        );
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
        DataSet upstream = inputs.getFirst();
        String expression = ctx.str("expression").trim();
        if (expression.isEmpty()) {
            return new DataSet[]{upstream};
        }
        List<ColumnSchema> columns = upstream.columns();
        Map<String, Object> vars = ctx.evalVars();
        Map<String, Integer> index = RowContexts.indexOf(columns);
        // 首个非空批才解析：保持“空上游不校验表达式”的既有行为
        Expression<?>[] compiled = new Expression<?>[1];
        DataSet result = StreamDataSet.wrap(upstream, columns, source ->
                BatchIterators.transform(source, rows -> {
                    Expression<?> expr = compiled[0];
                    if (expr == null) {
                        expr = SnEL.parse(expression);
                        compiled[0] = expr;
                    }
                    List<Row> output = new ArrayList<>(rows.size());
                    for (Row row : rows) {
                        RowContexts.RowScope scope = RowContexts.of(vars, index, columns, row);
                        java.util.function.Function<String, Object> evaluator = scope;
                        if (truthy(expr.eval(evaluator))) {
                            output.add(row);
                        }
                    }
                    return output;
                }));
        return new DataSet[]{result};
    }

    /**
     * 真值判定（null/false/0/空串/空集合视为假）
     *
     * @param value 求值结果
     * @return 真值
     */
    private boolean truthy(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof Number number) {
            return number.doubleValue() != 0d;
        }
        if (value instanceof CharSequence text) {
            return !text.isEmpty();
        }
        if (value instanceof java.util.Collection<?> collection) {
            return !collection.isEmpty();
        }
        return true;
    }
}

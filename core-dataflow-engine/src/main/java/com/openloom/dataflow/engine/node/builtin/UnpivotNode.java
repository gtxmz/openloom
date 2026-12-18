package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.BatchIterators;
import com.openloom.dataflow.engine.ColumnSchema;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.Row;
import com.openloom.dataflow.engine.StreamDataSet;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import org.noear.solon.annotation.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 列转行节点：保留列原样输出，每个待转列产生一行（列名→名称列，列值→数值列），全程流式。
 *
 * @since 0.0.1
 */
@Component
public class UnpivotNode implements NodeHandler {

    @Override
    public String type() {
        return "builtin:unpivot";
    }

    @Override
    public String displayName() {
        return "列转行";
    }

    @Override
    public String group() {
        return "process";
    }

    @Override
    public String description() {
        return "把多列展开为行：保留列 + 名称列（原列名）+ 数值列（原列值）";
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
                new PropertyField("keepColumns", "保留列", "column-list", false, List.of(), null, null,
                        "原样带入输出的列").withColumnSource("input:0"),
                new PropertyField("unpivotColumns", "待转列", "column-list", true, List.of(), null, null,
                        "每个列展开为一行").withColumnSource("input:0"),
                new PropertyField("nameColumn", "名称列名", "string", false, List.of(), "name", null,
                        "承载原列名的输出列"),
                new PropertyField("valueColumn", "数值列名", "string", false, List.of(), "value", null,
                        "承载原列值的输出列")
        );
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
        DataSet upstream = inputs.getFirst();
        List<ColumnSchema> inputColumns = upstream.columns();
        List<String> keepColumns = Props.stringList(ctx.properties().get("keepColumns"));
        List<String> unpivotColumns = Props.stringList(ctx.properties().get("unpivotColumns"));
        String nameColumn = ctx.str("nameColumn").isBlank() ? "name" : ctx.str("nameColumn");
        String valueColumn = ctx.str("valueColumn").isBlank() ? "value" : ctx.str("valueColumn");
        int[] keepIndexes = new int[keepColumns.size()];
        for (int i = 0; i < keepColumns.size(); i++) {
            keepIndexes[i] = indexOf(inputColumns, keepColumns.get(i));
        }
        int[] unpivotIndexes = new int[unpivotColumns.size()];
        for (int i = 0; i < unpivotColumns.size(); i++) {
            unpivotIndexes[i] = indexOf(inputColumns, unpivotColumns.get(i));
        }
        List<ColumnSchema> outputColumns = new ArrayList<>(keepIndexes.length + 2);
        for (int index : keepIndexes) {
            outputColumns.add(inputColumns.get(index));
        }
        outputColumns.add(new ColumnSchema(nameColumn, DynamicColumnKind.STRING, null));
        outputColumns.add(new ColumnSchema(valueColumn, DynamicColumnKind.AUTO, null));
        DataSet result = StreamDataSet.wrap(upstream, outputColumns, source ->
                BatchIterators.transform(source, rows -> {
                    List<Row> output = new ArrayList<>(rows.size() * Math.max(1, unpivotIndexes.length));
                    for (Row current : rows) {
                        for (int cursor = 0; cursor < unpivotIndexes.length; cursor++) {
                            Object[] values = new Object[keepIndexes.length + 2];
                            for (int i = 0; i < keepIndexes.length; i++) {
                                values[i] = current.get(keepIndexes[i]);
                            }
                            values[keepIndexes.length] = unpivotColumns.get(cursor);
                            values[keepIndexes.length + 1] = current.get(unpivotIndexes[cursor]);
                            output.add(new Row(values));
                        }
                    }
                    return output;
                }));
        return new DataSet[]{result};
    }

    /**
     * 列名查下标
     *
     * @param columns 列结构
     * @param name    列名
     * @return 下标
     */
    private static int indexOf(List<ColumnSchema> columns, String name) {
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).name().equals(name)) {
                return i;
            }
        }
        throw new BusinessException("列转行节点引用的列不存在: " + name);
    }
}

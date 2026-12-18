package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.BatchIterators;
import com.openloom.dataflow.engine.ColumnSchema;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.Row;
import com.openloom.dataflow.engine.RowKeys;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import org.noear.solon.annotation.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 行转列节点：按分组列与透视列把值展开为动态列（聚合方式 SUM/COUNT/MAX/MIN/FIRST），列数受上限约束。
 *
 * @since 0.0.1
 */
@Component
public class PivotNode implements NodeHandler {

    @Override
    public String type() {
        return "builtin:pivot";
    }

    @Override
    public String displayName() {
        return "行转列";
    }

    @Override
    public String group() {
        return "process";
    }

    @Override
    public boolean memResident() {
        return true;
    }

    @Override
    public String description() {
        return "按分组列聚合，把透视列的取值展开为动态列；动态列数超上限直接报错";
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
                new PropertyField("rowKeys", "分组列", "column-list", true, List.of(), null, null,
                        "每组分一行").withColumnSource("input:0"),
                new PropertyField("pivotColumn", "透视列", "string", true, List.of(), null, null,
                        "该列的每个取值成为一列").withColumnSource("input:0"),
                new PropertyField("valueColumn", "取值列", "string", true, List.of(), null, null,
                        "填充到动态列的值").withColumnSource("input:0"),
                PropertyField.select("aggFunc", "聚合方式", List.of(
                        new PropertyField.PropertyOption("SUM", "求和"),
                        new PropertyField.PropertyOption("COUNT", "计数"),
                        new PropertyField.PropertyOption("MAX", "最大值"),
                        new PropertyField.PropertyOption("MIN", "最小值"),
                        new PropertyField.PropertyOption("FIRST", "取第一个"))),
                PropertyField.number("maxColumns", "动态列上限", 200)
        );
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
        DataSet upstream = inputs.getFirst();
        List<ColumnSchema> inputColumns = upstream.columns();
        List<String> rowKeys = Props.stringList(ctx.properties().get("rowKeys"));
        int pivotIndex = indexOf(inputColumns, ctx.str("pivotColumn"));
        int valueIndex = indexOf(inputColumns, ctx.str("valueColumn"));
        String aggFunc = ctx.str("aggFunc").isBlank() ? "SUM" : ctx.str("aggFunc").toUpperCase();
        int maxColumns = Math.max(1, ctx.intOf("maxColumns", 200));
        int[] keyIndexes = new int[rowKeys.size()];
        for (int i = 0; i < rowKeys.size(); i++) {
            keyIndexes[i] = indexOf(inputColumns, rowKeys.get(i));
        }
        Set<Object> pivotValues = new LinkedHashSet<>();
        Map<RowKeys.Key, Map<Object, Cell>> groups = new LinkedHashMap<>();
        long rows = 0;
        Iterator<Row> iterator = BatchIterators.toRows(upstream);
        while (iterator.hasNext()) {
            Row row = iterator.next();
            rows++;
            Object pivotValue = row.get(pivotIndex);
            if (pivotValue == null) {
                continue;
            }
            if (!pivotValues.contains(pivotValue) && pivotValues.size() >= maxColumns) {
                throw new BusinessException("行转列节点动态列数超过上限 " + maxColumns
                        + "（透视列[" + ctx.str("pivotColumn") + "]取值过多），请先过滤数据或调大上限");
            }
            pivotValues.add(pivotValue);
            RowKeys.Key key = RowKeys.of(row, keyIndexes);
            Map<Object, Cell> cells = groups.get(key);
            if (cells == null) {
                if (groups.size() >= ctx.budget().maxRows()) {
                    throw new BusinessException("节点[" + ctx.nodeName() + "]行转列分组数超过平台上限 "
                            + ctx.budget().maxRows() + " 行；请先在上游过滤或限行缩小数据范围");
                }
                cells = new LinkedHashMap<>();
                groups.put(key, cells);
            }
            cells.computeIfAbsent(pivotValue, k -> new Cell()).add(row.get(valueIndex), aggFunc);
        }
        List<Object> pivotList = new ArrayList<>(pivotValues);
        Map<Object, String> columnNames = columnNames(pivotList);
        List<ColumnSchema> outputColumns = new ArrayList<>(keyIndexes.length + pivotList.size());
        for (int index : keyIndexes) {
            outputColumns.add(inputColumns.get(index));
        }
        DynamicColumnKind metricKind = switch (aggFunc) {
            case "COUNT" -> DynamicColumnKind.INT;
            case "SUM" -> DynamicColumnKind.DECIMAL;
            default -> DynamicColumnKind.AUTO;
        };
        for (Object pivotValue : pivotList) {
            outputColumns.add(new ColumnSchema(columnNames.get(pivotValue), metricKind, null));
        }
        List<Row> output = new ArrayList<>(groups.size());
        for (Map.Entry<RowKeys.Key, Map<Object, Cell>> entry : groups.entrySet()) {
            Object[] values = new Object[keyIndexes.length + pivotList.size()];
            for (int i = 0; i < keyIndexes.length; i++) {
                values[i] = entry.getKey().value(i);
            }
            Map<Object, Cell> cells = entry.getValue();
            for (int i = 0; i < pivotList.size(); i++) {
                Cell cell = cells.get(pivotList.get(i));
                values[keyIndexes.length + i] = cell == null ? null : cell.value(aggFunc);
            }
            output.add(new Row(values));
        }
        ctx.reportRows(rows, output.size());
        return new DataSet[]{DataSet.of(outputColumns, output)};
    }

    /**
     * 生成动态列名（内容非字母数字下划线中文的字符替换为下划线；重名追加序号）
     *
     * @param pivotValues 透视列取值
     * @return 取值 → 列名
     */
    private static Map<Object, String> columnNames(List<Object> pivotValues) {
        Map<Object, String> names = new LinkedHashMap<>();
        Set<String> used = new LinkedHashSet<>();
        for (Object pivotValue : pivotValues) {
            String base = String.valueOf(pivotValue).replaceAll("[^\\p{L}\\p{N}_]", "_");
            if (base.isEmpty() || Character.isDigit(base.charAt(0))) {
                base = "v_" + base;
            }
            String name = base;
            int seq = 2;
            while (!used.add(name)) {
                name = base + "_" + seq++;
            }
            names.put(pivotValue, name);
        }
        return names;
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
        throw new BusinessException("行转列节点引用的列不存在: " + name);
    }

    /**
     * 单元格聚合状态
     */
    private static final class Cell {
        /**
         * 计数
         */
        private long count;
        /**
         * 求和
         */
        private BigDecimal sum;
        /**
         * 首值
         */
        private Object first;
        /**
         * 最大值
         */
        private Object max;
        /**
         * 最小值
         */
        private Object min;

        /**
         * 累积值
         *
         * @param value   列值
         * @param aggFunc 聚合方式
         */
        private void add(Object value, String aggFunc) {
            if (value == null) {
                return;
            }
            if (first == null) {
                first = value;
            }
            count++;
            switch (aggFunc) {
                case "SUM" -> {
                    if (value instanceof Number number) {
                        sum = (sum == null ? BigDecimal.ZERO : sum).add(Numbers.decimalOf(number));
                    }
                }
                case "MAX" -> max = better(max, value, true);
                case "MIN" -> min = better(min, value, false);
                default -> {
                }
            }
        }

        /**
         * 聚合结果
         *
         * @param aggFunc 聚合方式
         * @return 值
         */
        private Object value(String aggFunc) {
            return switch (aggFunc) {
                case "COUNT" -> count;
                case "SUM" -> sum == null ? BigDecimal.ZERO : sum;
                case "MAX" -> max;
                case "MIN" -> min;
                default -> first;
            };
        }

        /**
         * 取更大/更小的非空值
         *
         * @param current 当前值
         * @param value   候选值
         * @param greater true=取大
         * @return 结果值
         */
        @SuppressWarnings({"unchecked", "rawtypes"})
        private static Object better(Object current, Object value, boolean greater) {
            if (current == null) {
                return value;
            }
            int compare = current instanceof Comparable comparable && current.getClass().isInstance(value)
                    ? comparable.compareTo(value) : String.valueOf(current).compareTo(String.valueOf(value));
            return (greater ? compare < 0 : compare > 0) ? value : current;
        }
    }
}

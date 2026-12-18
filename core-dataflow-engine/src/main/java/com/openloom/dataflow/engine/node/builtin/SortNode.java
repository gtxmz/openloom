package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.ColumnSchema;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.Materializer;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.Row;
import com.openloom.dataflow.engine.node.FieldRule;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import org.noear.solon.annotation.Component;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 排序节点：按多列排序（物化节点，受物化预算约束；空值排最后）。
 *
 * @since 0.0.1
 */
@Component
public class SortNode implements NodeHandler {

    @Override
    public String type() {
        return "builtin:sort";
    }

    @Override
    public String displayName() {
        return "排序";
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
        return "按列排序（需要物化全部输入行，受物化预算约束）";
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
                new PropertyField("orders", "排序项", "record-list", true, List.of(), null,
                        "[{\"column\":\"amount\",\"desc\":true}]",
                        "每行一个排序项：排序列、是否降序；行顺序即排序优先级")
                        .withItemFields(List.of(
                                new PropertyField("column", "排序列", "string", true, List.of(), null, null,
                                        "选择上游列").withColumnSource("input:0"),
                                new PropertyField("desc", "降序", "boolean", false, List.of(), false, null,
                                        "勾选为降序，否则升序")))
                        .withRule(FieldRule.itemsRequired("column", "存在未设置排序列的排序项"))
        );
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
        DataSet upstream = inputs.getFirst();
        List<Map<String, Object>> orders = Props.objectList(ctx.properties().get("orders"));
        List<ColumnSchema> columns = upstream.columns();
        Map<String, Integer> index = new LinkedHashMap<>();
        for (int i = 0; i < columns.size(); i++) {
            index.put(columns.get(i).name(), i);
        }
        List<Row> rows = Materializer.collect(upstream, ctx.budget(), ctx.nodeName());
        Comparator<Row> comparator = null;
        for (Map<String, Object> order : orders) {
            String column = String.valueOf(order.get("column"));
            Integer col = index.get(column);
            if (col == null) {
                throw new BusinessException("排序节点排序列不存在: " + column);
            }
            boolean desc = Boolean.parseBoolean(String.valueOf(order.get("desc")));
            Comparator<Row> current = (left, right) -> compareValues(left.get(col), right.get(col));
            if (desc) {
                current = current.reversed();
            }
            comparator = comparator == null ? current : comparator.thenComparing(current);
        }
        if (comparator != null) {
            rows.sort(comparator);
        }
        return new DataSet[]{DataSet.of(columns, rows)};
    }

    /**
     * 值比较（空值排最后）
     *
     * @param left  左值
     * @param right 右值
     * @return 比较结果
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private int compareValues(Object left, Object right) {
        if (left == null && right == null) {
            return 0;
        }
        if (left == null) {
            return 1;
        }
        if (right == null) {
            return -1;
        }
        if (left instanceof Comparable comparable && left.getClass().isInstance(right)) {
            return comparable.compareTo(right);
        }
        return String.valueOf(left).compareTo(String.valueOf(right));
    }
}

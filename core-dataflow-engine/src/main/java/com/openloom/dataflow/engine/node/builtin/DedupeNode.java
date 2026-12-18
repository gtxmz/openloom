package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.BatchIterators;
import com.openloom.dataflow.engine.ColumnSchema;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.MaterializeBudget;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.Row;
import com.openloom.dataflow.engine.RowKeys;
import com.openloom.dataflow.engine.StreamDataSet;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import org.noear.solon.annotation.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 去重节点：按列组合流式去重（保留首次出现；空配置按全列）。
 * <p>已见键集合受物化预算约束（键引用行值，超限抛明确异常，不静默截断）。</p>
 *
 * @since 0.0.1
 */
@Component
public class DedupeNode implements NodeHandler {

    @Override
    public String type() {
        return "builtin:dedupe";
    }

    @Override
    public String displayName() {
        return "去重";
    }

    @Override
    public String group() {
        return "process";
    }

    @Override
    public String description() {
        return "按列组合去重（保留首行；不配置列则按全列）";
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
                new PropertyField("columns", "去重列", "column-list", false, List.of(), null, null,
                        "为空按全列去重").withColumnSource("input:0")
        );
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
        DataSet upstream = inputs.getFirst();
        List<ColumnSchema> columns = upstream.columns();
        List<String> dedupeColumns = Props.stringList(ctx.properties().get("columns"));
        int[] index = new int[dedupeColumns.isEmpty() ? columns.size() : dedupeColumns.size()];
        if (dedupeColumns.isEmpty()) {
            for (int i = 0; i < index.length; i++) {
                index[i] = i;
            }
        } else {
            for (int i = 0; i < dedupeColumns.size(); i++) {
                String name = dedupeColumns.get(i);
                int found = -1;
                for (int j = 0; j < columns.size(); j++) {
                    if (columns.get(j).name().equals(name)) {
                        found = j;
                        break;
                    }
                }
                if (found < 0) {
                    throw new BusinessException("去重节点列不存在: " + name);
                }
                index[i] = found;
            }
        }
        long maxRows = ctx.budget().maxRows();
        long maxBytes = ctx.budget().maxBytes();
        Set<RowKeys.Key> seen = new HashSet<>();
        long[] retained = new long[1];
        DataSet result = StreamDataSet.wrap(upstream, columns, source ->
                BatchIterators.transform(source, rows -> {
                    List<Row> output = new ArrayList<>(rows.size());
                    for (Row row : rows) {
                        if (!seen.add(RowKeys.of(row, index))) {
                            continue;
                        }
                        retained[0] += MaterializeBudget.estimateBytes(row);
                        if (seen.size() > maxRows) {
                            throw new BusinessException("节点[" + ctx.nodeName() + "]去重需在内存保留已见行的键，"
                                    + "已超过平台上限 " + maxRows + " 行；请先在上游过滤或限行缩小数据范围");
                        }
                        if (retained[0] > maxBytes) {
                            throw new BusinessException("节点[" + ctx.nodeName() + "]去重需在内存保留已见行的键，"
                                    + "数据量已超过平台上限 " + maxBytes + " 字节（约 "
                                    + (maxBytes / (1024 * 1024)) + " MB）；请先在上游过滤或限行缩小数据范围");
                        }
                        output.add(row);
                    }
                    return output;
                }));
        return new DataSet[]{result};
    }
}

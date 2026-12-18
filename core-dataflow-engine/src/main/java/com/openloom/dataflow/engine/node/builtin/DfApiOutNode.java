package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.BatchIterators;
import com.openloom.dataflow.engine.ColumnSchema;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.Row;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.NodeScene;
import com.openloom.dataflow.engine.node.PropertyField;
import org.noear.solon.annotation.Component;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 接口输出节点：定义动态接口的返回内容（返回数据字段或上下文变量、最大行数），仅动态接口场景可用。
 * <p>收集型汇聚节点（无输出）：handle 内消费完上游并按规定收集返回行，结果写入运行上下文，
 * 运行结束后由服务层直接读取；推模型下该节点必然执行，因此上游整条链路也会被驱动执行。</p>
 *
 * @since 0.0.1
 */
@Component
public class DfApiOutNode implements NodeHandler {
    /**
     * 节点类型
     */
    public static final String TYPE = "builtin:apiOut";
    /**
     * 输出模式：返回上游数据行
     */
    public static final String MODE_DATA = "DATA";
    /**
     * 输出模式：返回上下文变量
     */
    public static final String MODE_VARS = "VARS";
    /**
     * 默认返回行数上限（0 表示不限制）
     */
    public static final int DEFAULT_MAX_ROWS = 0;

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public String displayName() {
        return "接口输出";
    }

    @Override
    public String group() {
        return "output";
    }

    @Override
    public String description() {
        return "定义接口返回内容：返回上游数据行（可勾选字段、限制行数）或上下文变量；仅动态接口需要，且必须是末端节点";
    }

    @Override
    public int inputArity() {
        return 1;
    }

    @Override
    public int outputArity() {
        return 0;
    }

    @Override
    public Set<NodeScene> scenes() {
        return Set.of(NodeScene.API);
    }

    @Override
    public List<PropertyField> propertySchema() {
        return List.of(
                new PropertyField("mode", "返回内容", "select", true,
                        List.of(new PropertyField.PropertyOption(MODE_DATA, "数据行"),
                                new PropertyField.PropertyOption(MODE_VARS, "上下文变量")),
                        MODE_DATA, null, "数据行=返回上游节点的数据；上下文变量=返回流运行过程中设置的变量"),
                new PropertyField("fields", "返回字段", "column-list", false, List.of(), null,
                        "未勾选=返回全部字段", "数据行模式下返回的字段清单；可从上游输出列选择")
                        .withVisibleWhen("mode == 'DATA'")
                        .withColumnSource("input:0"),
                new PropertyField("vars", "返回变量", "var-list", true, List.of(), null,
                        "从上下文变量中选择，或输入变量名后回车添加",
                        "上下文变量模式下返回的变量名清单；候选来自工具栏「上下文变量」清单")
                        .withVisibleWhen("mode == 'VARS'"),
                PropertyField.number("maxRows", "最大行数", DEFAULT_MAX_ROWS)
                        .withVisibleWhen("mode == 'DATA'")
        );
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
        OutputConfig config = readConfig(ctx.properties());
        boolean dataMode = MODE_DATA.equals(config.mode());
        // maxRows=0 表示不限制：收集上限取平台物化预算，超出抛明确异常（不再无界驻留内存）
        long limit = config.maxRows() > 0 ? config.maxRows() : ctx.budget().maxRows();
        boolean budgetLimited = config.maxRows() <= 0;
        DataSet upstream = inputs.isEmpty() ? DataSet.empty(List.of()) : inputs.getFirst();
        List<ColumnSchema> columns = upstream.columns();
        List<Map<String, Object>> rows = new ArrayList<>();
        long rowsIn = 0;
        Iterator<Row> iterator = BatchIterators.toRows(upstream);
        while (iterator.hasNext()) {
            Row row = iterator.next();
            rowsIn++;
            if (!dataMode) {
                continue;
            }
            if (rows.size() >= limit) {
                if (budgetLimited) {
                    throw new BusinessException("接口输出未设置最大行数，返回数据超过平台上限 " + limit
                            + " 行；请配置最大行数或在上游缩小数据范围");
                }
                continue;
            }
            Map<String, Object> map = new LinkedHashMap<>();
            for (int i = 0; i < columns.size() && i < row.size(); i++) {
                String name = columns.get(i).name();
                if (config.fields().isEmpty() || config.fields().contains(name)) {
                    map.put(name, row.get(i));
                }
            }
            rows.add(map);
        }
        ctx.putApiOutResult(rowsIn, rows);
        ctx.reportRows(rowsIn, rows.size());
        return new DataSet[0];
    }

    /**
     * 解析接口输出配置（供运行结束后的响应提取使用）
     *
     * @param properties 节点配置
     * @return 输出配置
     */
    public static OutputConfig readConfig(Map<String, Object> properties) {
        Map<String, Object> props = properties == null ? Map.of() : properties;
        var mode = props.get("mode") == null ? MODE_DATA : String.valueOf(props.get("mode")).trim().toUpperCase();
        if (!MODE_DATA.equals(mode) && !MODE_VARS.equals(mode)) {
            throw new BusinessException("接口输出节点返回内容不支持: " + mode);
        }
        var fields = Props.stringList(props.get("fields"));
        var vars = Props.stringList(props.get("vars"));
        int maxRows = DEFAULT_MAX_ROWS;
        Object maxRowsValue = props.get("maxRows");
        if (maxRowsValue instanceof Number number) {
            maxRows = number.intValue();
        } else if (maxRowsValue != null && !String.valueOf(maxRowsValue).isBlank()) {
            try {
                maxRows = Integer.parseInt(String.valueOf(maxRowsValue).trim());
            } catch (NumberFormatException e) {
                throw new BusinessException("接口输出节点最大行数不是合法数字: " + maxRowsValue);
            }
        }
        return new OutputConfig(mode, fields, vars, maxRows);
    }

    /**
     * 接口输出配置
     *
     * @param mode    输出模式（DATA/VARS）
     * @param fields  返回字段（空=全部列）
     * @param vars    返回变量名清单
     * @param maxRows 返回行数上限
     */
    public record OutputConfig(String mode, List<String> fields, List<String> vars, int maxRows) {
    }
}

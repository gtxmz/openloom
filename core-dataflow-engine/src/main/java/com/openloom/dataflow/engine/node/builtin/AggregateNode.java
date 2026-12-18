package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.BatchIterators;
import com.openloom.dataflow.engine.ColumnSchema;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.Row;
import com.openloom.dataflow.engine.RowKeys;
import com.openloom.dataflow.engine.node.FieldRule;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import org.noear.solon.annotation.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 聚合节点：按分组列流式累积（分组结果受物化预算约束），无需把整份输入读入内存。
 *
 * @since 0.0.1
 */
@Component
public class AggregateNode implements NodeHandler {

    @Override
    public String type() {
        return "builtin:aggregate";
    }

    @Override
    public String displayName() {
        return "聚合";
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
        return "按分组列汇总：COUNT/SUM/AVG/MIN/MAX/COUNT_DISTINCT；输入需整体物化（受物化预算限制）";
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
                new PropertyField("groupBy", "分组列", "column-list", false, List.of(), null, null,
                        "为空表示不分组（整体汇总为一行）").withColumnSource("input:0"),
                new PropertyField("metrics", "聚合指标", "record-list", true, List.of(), null,
                        "[{\"name\":\"total\",\"func\":\"SUM\",\"column\":\"amount\"}]",
                        "每行一个指标：输出列名、聚合函数、源列；COUNT 可统计行数（源列留空）")
                        .withItemFields(List.of(
                                new PropertyField("name", "输出列名", "string", true, List.of(), null, null,
                                        "聚合结果的列名"),
                                PropertyField.select("func", "聚合函数", List.of(
                                        new PropertyField.PropertyOption("COUNT", "计数"),
                                        new PropertyField.PropertyOption("SUM", "求和"),
                                        new PropertyField.PropertyOption("AVG", "平均"),
                                        new PropertyField.PropertyOption("MIN", "最小"),
                                        new PropertyField.PropertyOption("MAX", "最大"),
                                        new PropertyField.PropertyOption("COUNT_DISTINCT", "去重计数")), "COUNT"),
                                new PropertyField("column", "源列", "string", false, List.of(), null, null,
                                        "COUNT 可留空统计行数").withColumnSource("input:0"),
                                new PropertyField("distinct", "去重", "boolean", false, List.of(), false, null,
                                        "仅对非去重函数生效")
                                        .withVisibleWhen("func != 'COUNT_DISTINCT'")))
                        .withRules(List.of(
                                FieldRule.itemsRequired("name", "存在未设置输出列名的指标"),
                                FieldRule.itemOneOf("func",
                                        List.of("COUNT", "SUM", "AVG", "MIN", "MAX", "COUNT_DISTINCT"),
                                        "不支持的聚合函数")))
        );
    }

    /**
     * 执行聚合：整体物化输入后按分组端口输出（输出数据集所有权移交引擎，由引擎统一关闭）
     * <p>指标配置在行循环前一次性解析为 {@link MetricPlan}，行循环内只做下标取值与累积。</p>
     *
     * @param ctx    节点上下文
     * @param inputs 入边数据集
     * @return 输出数据集数组
     */
    @Override
    @SuppressWarnings("resource") // 返回的数据集所有权移交引擎（DataFlowContext.closeAll 统一关闭），此处不自行 close
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
        DataSet upstream = inputs.getFirst();
        List<ColumnSchema> inputColumns = upstream.columns();
        List<String> groupBy = Props.stringList(ctx.properties().get("groupBy"));
        int[] groupIndexes = new int[groupBy.size()];
        for (int i = 0; i < groupBy.size(); i++) {
            groupIndexes[i] = requireIndex(inputColumns, groupBy.get(i));
        }
        MetricPlan[] plans = planMetrics(Props.objectList(ctx.properties().get("metrics")), inputColumns);
        List<ColumnSchema> outputColumns = new ArrayList<>(groupIndexes.length + plans.length);
        for (int index : groupIndexes) {
            outputColumns.add(inputColumns.get(index));
        }
        for (MetricPlan plan : plans) {
            outputColumns.add(new ColumnSchema(plan.name(), plan.kind(), null));
        }
        Map<RowKeys.Key, Accumulator> groups = new LinkedHashMap<>();
        long rows = 0;
        Iterator<Row> iterator = BatchIterators.toRows(upstream);
        while (iterator.hasNext()) {
            Row row = iterator.next();
            rows++;
            RowKeys.Key key = RowKeys.of(row, groupIndexes);
            Accumulator accumulator = groups.get(key);
            if (accumulator == null) {
                if (groups.size() >= ctx.budget().maxRows()) {
                    throw new BusinessException("节点[" + ctx.nodeName() + "]聚合分组数超过平台上限 "
                            + ctx.budget().maxRows() + " 行；请先在上游过滤或限行缩小数据范围");
                }
                accumulator = new Accumulator(plans.length);
                groups.put(key, accumulator);
            }
            for (int i = 0; i < plans.length; i++) {
                MetricPlan plan = plans[i];
                accumulator.add(i, plan, plan.columnIndex() < 0 ? null : row.get(plan.columnIndex()));
            }
        }
        List<Row> output = new ArrayList<>(groups.size());
        for (Map.Entry<RowKeys.Key, Accumulator> entry : groups.entrySet()) {
            Object[] values = new Object[groupIndexes.length + plans.length];
            for (int i = 0; i < groupIndexes.length; i++) {
                values[i] = entry.getKey().value(i);
            }
            for (int i = 0; i < plans.length; i++) {
                values[groupIndexes.length + i] = entry.getValue().result(i, plans[i]);
            }
            output.add(new Row(values));
        }
        ctx.reportRows(rows, output.size());
        return new DataSet[]{DataSet.of(outputColumns, output)};
    }

    /**
     * 指标配置预编译：函数、去重、取值列与输出列信息一次性解析
     *
     * @param metrics      指标配置
     * @param inputColumns 输入列结构
     * @return 指标计划
     */
    private static MetricPlan[] planMetrics(List<Map<String, Object>> metrics, List<ColumnSchema> inputColumns) {
        MetricPlan[] plans = new MetricPlan[metrics.size()];
        for (int i = 0; i < metrics.size(); i++) {
            Map<String, Object> metric = metrics.get(i);
            Object funcValue = metric.get("func");
            String func = funcValue == null ? "COUNT" : String.valueOf(funcValue).trim().toUpperCase();
            Object column = metric.get("column");
            int columnIndex = column == null || String.valueOf(column).isBlank()
                    ? -1 : requireIndex(inputColumns, String.valueOf(column));
            boolean distinct = Boolean.parseBoolean(String.valueOf(metric.get("distinct")));
            plans[i] = new MetricPlan(String.valueOf(metric.get("name")), parseFunc(func), distinct,
                    columnIndex < 0, columnIndex, kindOf(func));
        }
        return plans;
    }

    /**
     * 聚合函数名解析
     *
     * @param func 函数名（大写）
     * @return 函数枚举，未识别为 UNKNOWN
     */
    private static AggFunc parseFunc(String func) {
        return switch (func) {
            case "COUNT" -> AggFunc.COUNT;
            case "COUNT_DISTINCT" -> AggFunc.COUNT_DISTINCT;
            case "SUM" -> AggFunc.SUM;
            case "AVG" -> AggFunc.AVG;
            case "MIN" -> AggFunc.MIN;
            case "MAX" -> AggFunc.MAX;
            default -> AggFunc.UNKNOWN;
        };
    }

    /**
     * 聚合输出列语义类型
     *
     * @param func 聚合函数
     * @return 列类型
     */
    private static DynamicColumnKind kindOf(String func) {
        return switch (func) {
            case "COUNT", "COUNT_DISTINCT" -> DynamicColumnKind.INT;
            default -> DynamicColumnKind.DECIMAL;
        };
    }

    /**
     * 列名查下标
     *
     * @param columns 列结构
     * @param name    列名
     * @return 下标
     */
    private static int requireIndex(List<ColumnSchema> columns, String name) {
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).name().equals(name)) {
                return i;
            }
        }
        throw new BusinessException("聚合节点引用的列不存在: " + name);
    }

    /**
     * 聚合函数
     */
    private enum AggFunc {
        COUNT, COUNT_DISTINCT, SUM, AVG, MIN, MAX, UNKNOWN
    }

    /**
     * 指标预编译计划（行循环内不再触碰配置 Map 与字符串解析）
     *
     * @param name        输出列名
     * @param function    聚合函数
     * @param distinct    配置的去重标志
     * @param countRows   源列未配置（COUNT 按行计数）
     * @param columnIndex 源列下标（-1=未配置）
     * @param kind        输出列语义类型
     */
    private record MetricPlan(String name, AggFunc function, boolean distinct, boolean countRows,
                              int columnIndex, DynamicColumnKind kind) {
        /**
         * 是否需要维护去重集合（仅 COUNT_DISTINCT 与去重 COUNT 有读者）
         *
         * @return 需要维护返回 true
         */
        private boolean trackDistinct() {
            return function == AggFunc.COUNT_DISTINCT || (distinct && function == AggFunc.COUNT);
        }
    }

    /**
     * 单分组指标累积状态
     */
    private static final class Accumulator {
        /**
         * 计数
         */
        private final long[] counts;
        /**
         * 求和
         */
        private final BigDecimal[] sums;
        /**
         * 最小值
         */
        private final Object[] mins;
        /**
         * 最大值
         */
        private final Object[] maxs;
        /**
         * 去重集合
         */
        private final Set<?>[] distincts;

        /**
         * 构造累积器
         *
         * @param size 指标个数
         */
        private Accumulator(int size) {
            counts = new long[size];
            sums = new BigDecimal[size];
            mins = new Object[size];
            maxs = new Object[size];
            distincts = new Set[size];
        }

        /**
         * 累积一行
         *
         * @param index 指标下标
         * @param plan  指标计划
         * @param value 列值
         */
        @SuppressWarnings("unchecked")
        private void add(int index, MetricPlan plan, Object value) {
            if (value != null && plan.trackDistinct()) {
                Set<Object> set = (Set<Object>) distincts[index];
                if (set == null) {
                    set = new LinkedHashSet<>();
                    distincts[index] = set;
                }
                set.add(value);
            }
            switch (plan.function()) {
                case COUNT, COUNT_DISTINCT -> {
                    if (value != null || (plan.countRows() && plan.function() == AggFunc.COUNT)) {
                        counts[index]++;
                    }
                }
                case SUM, AVG -> {
                    if (value instanceof Number number) {
                        sums[index] = (sums[index] == null ? BigDecimal.ZERO : sums[index])
                                .add(Numbers.decimalOf(number));
                        if (plan.function() == AggFunc.AVG) {
                            counts[index]++;
                        }
                    }
                }
                case MIN -> mins[index] = better(mins[index], value, false);
                case MAX -> maxs[index] = better(maxs[index], value, true);
                default -> {
                }
            }
        }

        /**
         * 指标结果
         *
         * @param index 指标下标
         * @param plan  指标计划
         * @return 聚合值
         */
        private Object result(int index, MetricPlan plan) {
            if (plan.trackDistinct()) {
                return distincts[index] == null ? 0L : (long) distincts[index].size();
            }
            return switch (plan.function()) {
                case COUNT -> counts[index];
                case SUM -> sums[index] == null ? BigDecimal.ZERO : sums[index];
                case AVG -> sums[index] == null || counts[index] == 0 ? null
                        : sums[index].divide(BigDecimal.valueOf(counts[index]), 6, RoundingMode.HALF_UP)
                        .stripTrailingZeros();
                case MIN -> mins[index];
                case MAX -> maxs[index];
                default -> null;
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
            if (value == null) {
                return current;
            }
            if (current == null) {
                return value;
            }
            int compare = current instanceof Comparable comparable && current.getClass().isInstance(value)
                    ? comparable.compareTo(value) : String.valueOf(current).compareTo(String.valueOf(value));
            return (greater ? compare < 0 : compare > 0) ? value : current;
        }
    }
}

package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.BatchIterators;
import com.openloom.dataflow.engine.ColumnSchema;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.MaterializeBudget;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.Row;
import com.openloom.dataflow.engine.node.FieldRule;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import org.noear.solon.annotation.Component;
import org.noear.solon.expression.snel.SnEL;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 变量输出节点：数据不自动进上下文，必须经本节点显式赋值（固定值/表达式/变量引用/聚合/整行/全部行）。
 * <p>消费全部输入行后写入上下文变量，并把上游数据原样输出给下游（无下游时保持流式消费、不物化）。</p>
 *
 * @since 0.0.1
 */
@Component
public class SetVarNode implements NodeHandler {

    /**
     * 取值方式：固定值
     */
    private static final String MODE_FIXED = "FIXED";
    /**
     * 取值方式：表达式求值
     */
    private static final String MODE_EXPR = "EXPR";
    /**
     * 取值方式：引用已有变量
     */
    private static final String MODE_REF = "REF";
    /**
     * 取值方式：聚合
     */
    private static final String MODE_AGG = "AGG";
    /**
     * 取值方式：整行（首行/末行/第 N 行）
     */
    private static final String MODE_ROW = "ROW";
    /**
     * 取值方式：全部行
     */
    private static final String MODE_ROWS = "ROWS";

    @Override
    public String type() {
        return "builtin:setVar";
    }

    @Override
    public String displayName() {
        return "变量输出";
    }

    @Override
    public String group() {
        return "var";
    }

    @Override
    public String description() {
        return "把固定值/表达式结果/变量引用/输入数据聚合或整行、全部行写入上下文变量（数据进变量的唯一入口），并把上游数据原样输出给下游";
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
    public boolean memResident() {
        return true;
    }

    @Override
    public List<PropertyField> propertySchema() {
        return List.of(
                new PropertyField("assignments", "赋值项", "setvar-assignments", true, List.of(), null,
                        "[{\"name\":\"total\",\"mode\":\"AGG\",\"agg\":\"SUM\",\"column\":\"amount\"},"
                                + "{\"name\":\"firstRow\",\"mode\":\"ROW\",\"rowSelect\":\"FIRST\"},"
                                + "{\"name\":\"allRows\",\"mode\":\"ROWS\",\"columns\":[\"id\",\"name\"],\"maxRows\":1000}]",
                        "mode=FIXED/EXPR/REF/AGG/ROW/ROWS；FIXED 取 value；EXPR 取 expr（可用上游首行列名与上下文变量）；"
                                + "REF 的 expr 填变量名；AGG 取 agg(COUNT/SUM/MAX/MIN/FIRST)+column；"
                                + "ROW 取 rowSelect(FIRST/LAST/INDEX)+rowIndex，columns 空=整行 Map、1 列=单值、多列=子集 Map；"
                                + "ROWS 收集全部行为列表，columns 可选、maxRows 可选（受平台物化预算约束）")
                        .withColumnSource("input:0")
                        .withRule(FieldRule.itemsRequired("name", "存在未设置变量名的赋值项"))
        );
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
        DataSet upstream = inputs.getFirst();
        List<ColumnSchema> columns = upstream.columns();
        Map<String, Object> vars = ctx.evalVars();
        List<Map<String, Object>> assignments = Props.objectList(ctx.properties().get("assignments"));
        int size = assignments.size();
        long[] counts = new long[size];
        BigDecimal[] sums = new BigDecimal[size];
        Object[] maxs = new Object[size];
        Object[] mins = new Object[size];
        /** 聚合列下标（-1=尚未解析；每个赋值项只解析一次，空输入保持不校验列的既有行为） */
        int[] aggregateColumns = new int[size];
        java.util.Arrays.fill(aggregateColumns, -1);
        /** 每项 ROW 方式选中的行 */
        Row[] chosenRows = new Row[size];
        /** 全部行收集上限（0=不限，按平台预算报错） */
        long userRowLimit = userRowLimit(assignments);
        boolean needAllRows = hasRowsMode(assignments);
        List<Map<String, Object>> collectedRows = needAllRows ? new ArrayList<>() : null;
        long collectedBytes = 0;
        /** 有下游时收集上游行用于透传（无下游保持流式，不物化） */
        List<Row> passthrough = ctx.hasDownstream() ? new ArrayList<>() : null;
        long passthroughBytes = 0;
        Row firstRow = null;
        long rows = 0;
        Iterator<Row> iterator = BatchIterators.toRows(upstream);
        while (iterator.hasNext()) {
            Row row = iterator.next();
            if (firstRow == null) {
                firstRow = row;
            }
            rows++;
            for (int i = 0; i < size; i++) {
                Map<String, Object> assignment = assignments.get(i);
                String mode = modeOf(assignment);
                if (MODE_AGG.equals(mode)) {
                    if (aggregateColumns[i] < 0) {
                        Integer resolved = indexOf(columns, strOf(assignment.get("column")));
                        if (resolved == null) {
                            throw new BusinessException("变量输出节点聚合列不存在: " + assignment.get("column"));
                        }
                        aggregateColumns[i] = resolved;
                    }
                    accumulateAggregate(assignment, row, aggregateColumns[i], i, counts, sums, maxs, mins);
                } else if (MODE_ROW.equals(mode)) {
                    chosenRows[i] = chooseRow(assignment, row, rows, chosenRows[i]);
                }
            }
            if (collectedRows != null && (userRowLimit <= 0 || collectedRows.size() < userRowLimit)) {
                if (collectedRows.size() >= ctx.budget().maxRows()) {
                    throw new BusinessException("变量输出节点「" + ctx.nodeName() + "」的全部行变量需把整份数据读入内存，"
                            + "已超过平台上限 " + ctx.budget().maxRows() + " 行；请在上游过滤或限行，或为赋值项设置最大行数");
                }
                collectedBytes += MaterializeBudget.estimateBytes(row);
                if (collectedBytes > ctx.budget().maxBytes()) {
                    throw new BusinessException("变量输出节点「" + ctx.nodeName() + "」的全部行变量需把整份数据读入内存，"
                            + "数据量已超过平台上限 " + ctx.budget().maxBytes() + " 字节（约 "
                            + (ctx.budget().maxBytes() / (1024 * 1024)) + " MB）；请在上游过滤或限行，或为赋值项设置最大行数");
                }
                collectedRows.add(rowMap(columns, row));
            }
            if (passthrough != null) {
                if (passthrough.size() >= ctx.budget().maxRows()) {
                    throw new BusinessException("变量输出节点「" + ctx.nodeName() + "」存在下游连线，需把上游数据读入内存透传，"
                            + "已超过平台上限 " + ctx.budget().maxRows() + " 行；请在上游过滤或限行");
                }
                passthroughBytes += MaterializeBudget.estimateBytes(row);
                if (passthroughBytes > ctx.budget().maxBytes()) {
                    throw new BusinessException("变量输出节点「" + ctx.nodeName() + "」存在下游连线，需把上游数据读入内存透传，"
                            + "数据量已超过平台上限 " + ctx.budget().maxBytes() + " 字节（约 "
                            + (ctx.budget().maxBytes() / (1024 * 1024)) + " MB）；请在上游过滤或限行");
                }
                passthrough.add(row);
            }
        }
        for (int i = 0; i < size; i++) {
            Map<String, Object> assignment = assignments.get(i);
            String name = strOf(assignment.get("name"));
            if (name.isEmpty()) {
                continue;
            }
            String mode = modeOf(assignment);
            Object value = switch (mode) {
                case MODE_EXPR -> evalExpression(assignment, vars, columns, firstRow);
                case MODE_REF -> vars.get(strOf(assignment.get("expr")));
                case MODE_AGG -> aggregateValue(assignment, columns, firstRow, counts[i], sums[i], maxs[i], mins[i]);
                case MODE_ROW -> rowValue(assignment, columns, chosenRows[i]);
                case MODE_ROWS -> rowsValue(assignment, columns, collectedRows == null ? List.of() : collectedRows);
                case MODE_FIXED -> assignment.get("value");
                default -> throw new BusinessException("变量输出节点不支持的取值方式: " + mode);
            };
            ctx.setVar(name, value);
        }
        ctx.reportRows(rows, passthrough == null ? 0 : rows);
        return new DataSet[]{passthrough == null ? DataSet.empty(columns) : DataSet.of(columns, passthrough)};
    }

    /**
     * 是否存在全部行取值项
     *
     * @param assignments 赋值项
     * @return 存在 ROWS 项为 true
     */
    private boolean hasRowsMode(List<Map<String, Object>> assignments) {
        for (Map<String, Object> assignment : assignments) {
            if (MODE_ROWS.equals(modeOf(assignment))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 全部行收集上限：任一 ROWS 项未配置最大行数时返回 0（不限，按平台预算报错）；
     * 否则取各项最大行数的最大值（用户显式截断，超出部分不再收集）。
     *
     * @param assignments 赋值项
     * @return 收集行数上限，0 表示不限
     */
    private long userRowLimit(List<Map<String, Object>> assignments) {
        long limit = 0;
        for (Map<String, Object> assignment : assignments) {
            if (!MODE_ROWS.equals(modeOf(assignment))) {
                continue;
            }
            int maxRows = intOf(assignment.get("maxRows"), 0);
            if (maxRows <= 0) {
                return 0;
            }
            limit = Math.max(limit, maxRows);
        }
        return limit;
    }

    /**
     * 聚合累加：按行更新计数、求和、极值。
     *
     * @param assignment  赋值项
     * @param row         当前行
     * @param columnIndex 聚合列下标（handle 内预解析）
     * @param index       赋值项下标
     * @param counts      计数累加器
     * @param sums        求和累加器
     * @param maxs        最大值累加器
     * @param mins        最小值累加器
     */
    private void accumulateAggregate(Map<String, Object> assignment, Row row, int columnIndex, int index,
                                     long[] counts, BigDecimal[] sums, Object[] maxs, Object[] mins) {
        Object value = row.get(columnIndex);
        String agg = String.valueOf(assignment.get("agg") == null ? "FIRST" : assignment.get("agg")).toUpperCase();
        switch (agg) {
            case "COUNT" -> counts[index]++;
            case "SUM" -> {
                if (value instanceof Number number) {
                    sums[index] = (sums[index] == null ? BigDecimal.ZERO : sums[index])
                            .add(Numbers.decimalOf(number));
                }
            }
            case "MAX" -> maxs[index] = better(maxs[index], value, true);
            case "MIN" -> mins[index] = better(mins[index], value, false);
            case "FIRST" -> {
                // 首行值在收尾阶段按 firstRow 计算
            }
            default -> throw new BusinessException("变量输出节点不支持的聚合方式: " + agg);
        }
    }

    /**
     * 选择 ROW 方式目标行：首行保留首个、末行持续覆盖、第 N 行仅在行号命中时写入。
     *
     * @param assignment 赋值项
     * @param row        当前行
     * @param rowNumber  当前行号（从 1 开始）
     * @param current    已选中的行
     * @return 更新后的目标行
     */
    private Row chooseRow(Map<String, Object> assignment, Row row, long rowNumber, Row current) {
        String select = rowSelectOf(assignment);
        return switch (select) {
            case "LAST" -> row;
            case "INDEX" -> rowNumber == rowIndexOf(assignment) ? row : current;
            default -> current == null ? row : current;
        };
    }

    /**
     * 表达式求值：有上游首行时按列名上下文求值，否则仅用变量通道。
     *
     * @param assignment 赋值项
     * @param vars       变量通道
     * @param columns    列结构
     * @param firstRow   上游首行
     * @return 表达式结果
     */
    private Object evalExpression(Map<String, Object> assignment, Map<String, Object> vars,
                                  List<ColumnSchema> columns, Row firstRow) {
        String expr = strOf(assignment.get("expr"));
        if (expr.isBlank()) {
            throw new BusinessException("变量输出节点赋值项[" + assignment.get("name") + "]未配置表达式");
        }
        return firstRow == null ? SnEL.eval(expr, vars) : RowContexts.eval(expr, vars, columns, firstRow);
    }

    /**
     * 整行取值：未指定列返回整行 Map；单列返回列值；多列返回子集 Map。
     *
     * @param assignment 赋值项
     * @param columns    列结构
     * @param row        选中的行（可为空）
     * @return 变量值
     */
    private Object rowValue(Map<String, Object> assignment, List<ColumnSchema> columns, Row row) {
        if (row == null) {
            return null;
        }
        List<String> picked = Props.stringList(assignment.get("columns"));
        if (picked.isEmpty()) {
            return rowMap(columns, row);
        }
        if (picked.size() == 1) {
            return row.get(columnIndexOf(columns, picked.getFirst()));
        }
        Map<String, Object> subset = new LinkedHashMap<>();
        for (String name : picked) {
            subset.put(name, row.get(columnIndexOf(columns, name)));
        }
        return subset;
    }

    /**
     * 全部行取值：按列子集与最大行数投影收集到的行清单。
     *
     * @param assignment    赋值项
     * @param columns       列结构
     * @param collectedRows 已收集的整行 Map
     * @return 行 Map 列表
     */
    private Object rowsValue(Map<String, Object> assignment, List<ColumnSchema> columns,
                             List<Map<String, Object>> collectedRows) {
        List<String> picked = Props.stringList(assignment.get("columns"));
        int maxRows = intOf(assignment.get("maxRows"), 0);
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> full : collectedRows) {
            if (maxRows > 0 && result.size() >= maxRows) {
                break;
            }
            if (picked.isEmpty()) {
                result.add(full);
                continue;
            }
            Map<String, Object> subset = new LinkedHashMap<>();
            for (String name : picked) {
                columnIndexOf(columns, name);
                subset.put(name, full.get(name));
            }
            result.add(subset);
        }
        return result;
    }

    /**
     * 行值转列名映射（列名重复时后者覆盖）。
     *
     * @param columns 列结构
     * @param row     行
     * @return 列名 → 值
     */
    private Map<String, Object> rowMap(List<ColumnSchema> columns, Row row) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < columns.size(); i++) {
            map.put(columns.get(i).name(), row.get(i));
        }
        return map;
    }

    /**
     * 聚合结果取值
     *
     * @param assignment 赋值项
     * @param columns    列结构
     * @param firstRow   上游首行
     * @param count      计数
     * @param sum        求和
     * @param max        最大值
     * @param min        最小值
     * @return 聚合值
     */
    private Object aggregateValue(Map<String, Object> assignment, List<ColumnSchema> columns, Row firstRow,
                                  long count, BigDecimal sum, Object max, Object min) {
        String agg = String.valueOf(assignment.get("agg") == null ? "FIRST" : assignment.get("agg")).toUpperCase();
        return switch (agg) {
            case "COUNT" -> count;
            case "SUM" -> sum == null ? BigDecimal.ZERO : sum;
            case "MAX" -> max;
            case "MIN" -> min;
            default -> firstRow == null ? null
                    : firstRow.get(columnIndexOf(columns, strOf(assignment.get("column"))));
        };
    }

    /**
     * 取更大/更小的非空值
     *
     * @param current 当前值
     * @param value   候选值
     * @param greater true=取大，false=取小
     * @return 结果值
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private Object better(Object current, Object value, boolean greater) {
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

    /**
     * 列名查下标
     *
     * @param columns 列结构
     * @param name    列名
     * @return 下标，不存在为 null
     */
    private Integer indexOf(List<ColumnSchema> columns, String name) {
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).name().equals(name)) {
                return i;
            }
        }
        return null;
    }

    /**
     * 列名查下标，不存在直接报错（配置列必须真实存在）
     *
     * @param columns 列结构
     * @param name    列名
     * @return 下标
     */
    private int columnIndexOf(List<ColumnSchema> columns, String name) {
        Integer index = indexOf(columns, name);
        if (index == null) {
            throw new BusinessException("变量输出节点列不存在: " + name);
        }
        return index;
    }

    /**
     * 读取取值方式（缺省固定值）
     *
     * @param assignment 赋值项
     * @return 大写的取值方式
     */
    private String modeOf(Map<String, Object> assignment) {
        Object mode = assignment.get("mode");
        return mode == null ? MODE_FIXED : String.valueOf(mode).trim().toUpperCase();
    }

    /**
     * 读取整行选择方式（缺省首行）
     *
     * @param assignment 赋值项
     * @return FIRST/LAST/INDEX
     */
    private String rowSelectOf(Map<String, Object> assignment) {
        Object select = assignment.get("rowSelect");
        String text = select == null ? "FIRST" : String.valueOf(select).trim().toUpperCase();
        return "LAST".equals(text) || "INDEX".equals(text) ? text : "FIRST";
    }

    /**
     * 读取第 N 行行号（从 1 开始，非法值按 1）
     *
     * @param assignment 赋值项
     * @return 行号
     */
    private long rowIndexOf(Map<String, Object> assignment) {
        return Math.max(intOf(assignment.get("rowIndex"), 1), 1);
    }

    /**
     * 配置值转文本（去空白）
     *
     * @param value 配置值
     * @return 文本
     */
    private String strOf(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    /**
     * 配置值转整数
     *
     * @param value        配置值
     * @param defaultValue 缺省值
     * @return 整数
     */
    private int intOf(Object value, int defaultValue) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            String text = strOf(value);
            return text.isEmpty() ? defaultValue : Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }
}

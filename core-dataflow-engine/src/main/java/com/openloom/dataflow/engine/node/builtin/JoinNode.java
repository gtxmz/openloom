package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.BatchIterators;
import com.openloom.dataflow.engine.ColumnSchema;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.MaterializeBudget;
import com.openloom.dataflow.engine.Materializer;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.Row;
import com.openloom.dataflow.engine.RowKeys;
import com.openloom.dataflow.engine.node.FieldRule;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import org.noear.solon.annotation.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 关联节点（双入边）：按等值键关联左右两路数据（INNER/LEFT/RIGHT/FULL）。
 * <p>端口约定：输入端口 0=左，1=右；输出列=左列 + 右列，右侧与左侧重名的列追加后缀。</p>
 * <p>内存策略：右表物化建索引（关联必需），左表按批流式迭代逐行匹配，输出与右表共同受物化预算约束，
 * 避免左右两侧全量同时驻留内存、也避免多对多匹配时输出无界膨胀。</p>
 *
 * @since 0.0.1
 */
@Component
public class JoinNode implements NodeHandler {

    @Override
    public String type() {
        return "builtin:join";
    }

    @Override
    public String displayName() {
        return "关联";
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
        return "两路数据按等值键关联（INNER/LEFT/RIGHT/FULL）；输入 0 为左，输入 1 为右";
    }

    @Override
    public int inputArity() {
        return 2;
    }

    @Override
    public int outputArity() {
        return 1;
    }

    @Override
    public List<PropertyField> propertySchema() {
        return List.of(
                PropertyField.select("joinType", "关联方式", List.of(
                        new PropertyField.PropertyOption("INNER", "内关联"),
                        new PropertyField.PropertyOption("LEFT", "左关联"),
                        new PropertyField.PropertyOption("RIGHT", "右关联"),
                        new PropertyField.PropertyOption("FULL", "全关联"))),
                new PropertyField("leftKeys", "左关联列", "column-list", true, List.of(), null, null,
                        "与右关联列按顺序一一对应").withColumnSource("input:0")
                        .withRule(FieldRule.sameLength("rightKeys", "左右关联列数量不一致")),
                new PropertyField("rightKeys", "右关联列", "column-list", true, List.of(), null, null,
                        "与左关联列按顺序一一对应").withColumnSource("input:1"),
                new PropertyField("rightSuffix", "右侧重名后缀", "string", false, List.of(), "_r", null,
                        "右侧与左侧同名列追加该后缀")
        );
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
        DataSet left = inputs.get(0);
        DataSet right = inputs.get(1);
        List<ColumnSchema> leftColumns = left.columns();
        List<ColumnSchema> rightColumns = right.columns();
        List<String> leftKeys = Props.stringList(ctx.properties().get("leftKeys"));
        List<String> rightKeys = Props.stringList(ctx.properties().get("rightKeys"));
        String joinType = ctx.str("joinType").isBlank() ? "INNER" : ctx.str("joinType").toUpperCase();
        String rightSuffix = ctx.str("rightSuffix").isBlank() ? "_r" : ctx.str("rightSuffix");
        int[] leftIndexes = new int[leftKeys.size()];
        for (int i = 0; i < leftKeys.size(); i++) {
            leftIndexes[i] = indexOf(leftColumns, leftKeys.get(i));
        }
        int[] rightIndexes = new int[rightKeys.size()];
        for (int i = 0; i < rightKeys.size(); i++) {
            rightIndexes[i] = indexOf(rightColumns, rightKeys.get(i));
        }
        List<ColumnSchema> outputColumns = new ArrayList<>(leftColumns.size() + rightColumns.size());
        outputColumns.addAll(leftColumns);
        Set<String> used = new LinkedHashSet<>();
        leftColumns.forEach(column -> used.add(column.name()));
        for (ColumnSchema column : rightColumns) {
            String name = column.name();
            while (used.contains(name)) {
                name = name + rightSuffix;
            }
            used.add(name);
            outputColumns.add(new ColumnSchema(name, column.kind(), column.physicalType()));
        }
        List<Row> rightRows = Materializer.collect(right, ctx.budget(), ctx.nodeName() + "(右)");
        Map<RowKeys.Key, List<Integer>> rightIndex = index(rightRows, rightIndexes);
        boolean[] rightMatched = new boolean[rightRows.size()];
        List<Row> output = new ArrayList<>();
        long outputBytes = 0L;
        long leftCount = 0L;
        Iterator<Row> leftIterator = BatchIterators.toRows(left);
        while (leftIterator.hasNext()) {
            Row leftRow = leftIterator.next();
            leftCount++;
            List<Integer> matches = rightIndex.get(RowKeys.ofNonNull(leftRow, leftIndexes));
            if (matches != null) {
                for (int rightIndexValue : matches) {
                    rightMatched[rightIndexValue] = true;
                    outputBytes = append(output, merge(leftRow, rightRows.get(rightIndexValue),
                            leftColumns.size(), rightColumns.size()), outputBytes, ctx);
                }
            } else if ("LEFT".equals(joinType) || "FULL".equals(joinType)) {
                outputBytes = append(output, merge(leftRow, null, leftColumns.size(), rightColumns.size()), outputBytes, ctx);
            }
        }
        if ("RIGHT".equals(joinType) || "FULL".equals(joinType)) {
            for (int i = 0; i < rightRows.size(); i++) {
                if (!rightMatched[i]) {
                    outputBytes = append(output, merge(null, rightRows.get(i), leftColumns.size(), rightColumns.size()),
                            outputBytes, ctx);
                }
            }
        }
        ctx.reportRows(leftCount + rightRows.size(), output.size());
        return new DataSet[]{DataSet.of(outputColumns, output)};
    }

    /**
     * 追加输出行并按物化预算校验，匹配多行时防止笛卡尔积膨胀耗尽内存
     *
     * @param output      输出行清单
     * @param row         待追加行
     * @param bytes       已累计字节
     * @param ctx         节点上下文
     * @return 累计字节
     */
    private static long append(List<Row> output, Row row, long bytes, NodeContext ctx) {

        MaterializeBudget budget = ctx.budget();
        if (output.size() >= budget.maxRows()) {
            throw new BusinessException("节点[" + ctx.nodeName() + "]关联结果行数超过平台上限 " + budget.maxRows()
                    + " 行（多对多匹配会放大行数）；请先在上游过滤或限行，或确保关联键唯一");
        }
        long next = bytes + MaterializeBudget.estimateBytes(row);
        if (next > budget.maxBytes()) {
            throw new BusinessException("节点[" + ctx.nodeName() + "]关联结果超过平台上限 "
                    + budget.maxBytes() + " 字节（约 " + (budget.maxBytes() / (1024 * 1024)) + " MB）；"
                    + "请先在上游过滤或限行，或确保关联键唯一");
        }
        output.add(row);
        return next;
    }

    /**
     * 按关联列构建行索引（关联值含空则不入索引，对齐 SQL 等值关联不含空语义）
     *
     * @param rows    行清单
     * @param indexes 关联列下标
     * @return 关联键 → 行下标清单
     */
    private static Map<RowKeys.Key, List<Integer>> index(List<Row> rows, int[] indexes) {
        Map<RowKeys.Key, List<Integer>> index = new HashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            RowKeys.Key key = RowKeys.ofNonNull(rows.get(i), indexes);
            if (key != null) {
                index.computeIfAbsent(key, k -> new ArrayList<>()).add(i);
            }
        }
        return index;
    }

    /**
     * 合并左右行为输出行（缺侧补空）
     *
     * @param left         左行，可空
     * @param right        右行，可空
     * @param leftWidth    左宽
     * @param rightWidth   右宽
     * @return 输出行
     */
    private static Row merge(Row left, Row right, int leftWidth, int rightWidth) {
        Object[] values = new Object[leftWidth + rightWidth];
        for (int i = 0; i < leftWidth; i++) {
            values[i] = left == null ? null : left.get(i);
        }
        for (int i = 0; i < rightWidth; i++) {
            values[leftWidth + i] = right == null ? null : right.get(i);
        }
        return new Row(values);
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
        throw new BusinessException("关联节点引用的列不存在: " + name);
    }
}

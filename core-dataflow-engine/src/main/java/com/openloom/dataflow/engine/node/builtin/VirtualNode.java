package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import com.openloom.dataflow.engine.Batch;
import com.openloom.dataflow.engine.ColumnSchema;
import com.openloom.dataflow.engine.DataSet;
import com.openloom.dataflow.engine.NodeContext;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.PropertyField;
import org.noear.solon.annotation.Component;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * 虚拟节点：空操作。多条入边按顺序合并为一条数据流（UNION ALL）后透传，
 * 输入与输出锚点均可复用，用于「多分支汇聚后再分出多分支」的编排场景。
 * <p>合并要求各入边列结构一致（列名与顺序相同），不一致视为配置错误直接失败。</p>
 *
 * @since 0.0.1
 */
@Component
public class VirtualNode implements NodeHandler {

    @Override
    public String type() {
        return "builtin:virtual";
    }

    @Override
    public String displayName() {
        return "虚拟节点";
    }

    @Override
    public String group() {
        return "flow";
    }

    @Override
    public String description() {
        return "空操作：多条入边按顺序合并后透传（要求列结构一致），"
                + "输入与输出锚点均可复用，用于多分支汇聚再扇出的编排";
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
    public boolean reusableInputs() {
        return true;
    }

    @Override
    public boolean reusableOutputs() {
        return true;
    }

    @Override
    public boolean memResident() {
        return false;
    }

    @Override
    public List<PropertyField> propertySchema() {
        return List.of();
    }

    @Override
    public DataSet[] handle(NodeContext ctx, List<DataSet> inputs) {
        List<DataSet> sources = new ArrayList<>();
        for (DataSet input : inputs) {
            if (input != null && !input.columns().isEmpty()) {
                sources.add(input);
            }
        }
        if (sources.isEmpty()) {
            return new DataSet[]{DataSet.empty(List.of())};
        }
        if (sources.size() == 1) {
            return new DataSet[]{sources.getFirst()};
        }
        List<ColumnSchema> columns = sources.getFirst().columns();
        for (int i = 1; i < sources.size(); i++) {
            assertSameColumns(columns, sources.get(i).columns());
        }
        return new DataSet[]{new UnionAllDataSet(sources, columns)};
    }

    /**
     * 校验列结构一致（列名与顺序）
     *
     * @param expected 基准列
     * @param actual   待校验列
     */
    private void assertSameColumns(List<ColumnSchema> expected, List<ColumnSchema> actual) {
        if (expected.size() != actual.size()) {
            throw new BusinessException("虚拟节点合并的上游列数不一致：基准 " + expected.size()
                    + " 列，实际 " + actual.size() + " 列");
        }
        for (int i = 0; i < expected.size(); i++) {
            if (!expected.get(i).name().equals(actual.get(i).name())) {
                throw new BusinessException("虚拟节点合并的上游列不一致：第 " + (i + 1) + " 列期望["
                        + expected.get(i).name() + "]，实际[" + actual.get(i).name() + "]");
            }
        }
    }

    /**
     * 多数据集顺序拼接（UNION ALL）：按入边顺序依次读完再切下一条，不物化
     */
    private static final class UnionAllDataSet implements DataSet {

        /**
         * 数据来源（按入边顺序）
         */
        private final List<DataSet> sources;

        /**
         * 输出列结构（取第一个来源）
         */
        private final List<ColumnSchema> columns;

        /**
         * 是否已迭代
         */
        private boolean iterated;

        /**
         * @param sources 数据来源
         * @param columns 输出列结构
         */
        private UnionAllDataSet(List<DataSet> sources, List<ColumnSchema> columns) {
            this.sources = sources;
            this.columns = columns;
        }

        @Override
        public List<ColumnSchema> columns() {
            return columns;
        }

        @Override
        public Iterator<Batch> batches() {
            if (iterated) {
                throw new IllegalStateException("数据流数据集只能消费一次");
            }
            iterated = true;
            return new Iterator<>() {
                /**
                 * 下一个待打开的来源下标
                 */
                private int index;
                /**
                 * 当前来源下标（-1=尚未打开）
                 */
                private int opened = -1;
                /**
                 * 当前来源批迭代器
                 */
                private Iterator<Batch> current;
                /**
                 * 输出批号（跨来源连续重编号）
                 */
                private long batchNumber;

                /**
                 * 推进到下一个有批的来源（读完的来源立即释放）
                 */
                private void advance() {
                    while ((current == null || !current.hasNext()) && index < sources.size()) {
                        if (opened >= 0) {
                            sources.get(opened).close();
                        }
                        current = sources.get(index).batches();
                        opened = index;
                        index++;
                    }
                }

                @Override
                public boolean hasNext() {
                    advance();
                    return current != null && current.hasNext();
                }

                @Override
                public Batch next() {
                    if (!hasNext()) {
                        throw new NoSuchElementException();
                    }
                    Batch batch = current.next();
                    return new Batch(batchNumber++, batch.rows());
                }
            };
        }

        @Override
        public long estimatedRows() {
            long sum = 0L;
            for (DataSet source : sources) {
                long rows = source.estimatedRows();
                if (rows < 0) {
                    return -1;
                }
                sum += rows;
            }
            return sum;
        }

        @Override
        public void close() {
            for (DataSet source : sources) {
                try {
                    source.close();
                } catch (Exception ignored) {
                    // 释放失败不影响收尾
                }
            }
        }

        @Override
        public void releaseRows() {
            for (DataSet source : sources) {
                try {
                    source.releaseRows();
                } catch (Exception ignored) {
                    // 释放失败不影响收尾
                }
            }
        }
    }
}

package com.openloom.dataflow.engine;

import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * 数据通道载体：列结构 + 惰性批迭代器（DbRead 为 JDBC ResultSet 游标，处理节点为包装批迭代器）。
 * <p>批是取数/调度单元，业务计数（行数、采样、循环次数）一律按行。数据集只在节点连线间流动，
 * 不自动进入上下文变量；进入变量必须经"设置变量"节点显式赋值。</p>
 * <p>{@link #close()} 级联关闭上游，释放 JDBC 资源；引擎在节点结束/异常/取消时统一调用。</p>
 *
 * @since 0.0.1
 */
public interface DataSet extends AutoCloseable {

    /**
     * 列结构
     *
     * @return 列数组（顺序与 {@link Row#values()} 一致）
     */
    List<ColumnSchema> columns();

    /**
     * 批迭代器（只能消费一次）
     *
     * @return 批迭代器
     */
    Iterator<Batch> batches();

    /**
     * 预估行数（-1=未知；仅用于预算与展示，不保证精确）
     *
     * @return 预估行数
     */
    default long estimatedRows() {
        return -1;
    }

    /**
     * 已消费行数（-1=不支持统计；JDBC 游标等惰性数据源在迭代时计数，供运行记录统计 rows_read）
     *
     * @return 已消费行数
     */
    default long consumedRows() {
        return -1;
    }

    /**
     * 释放资源并级联关闭上游
     */
    @Override
    void close();

    /**
     * 释放行数据（保留列结构与已消费计数）：运行期产物推完后由引擎调用，降低多物化节点内存峰值；
     * 预览等需要回读行数据的场景由引擎跳过
     */
    default void releaseRows() {
    }

    /**
     * 已物化的整表行（仅内存型数据集提供；引擎据此免去对内存型节点输出的二次收集扫描）
     *
     * @return 行列清单的不可变视图，不支持时返回 null
     */
    default List<Row> materializedRows() {
        return null;
    }

    /**
     * 空数据集
     *
     * @param columns 列结构
     * @return 空数据集
     */
    static DataSet empty(List<ColumnSchema> columns) {
        return new DataSet() {
            @Override
            public List<ColumnSchema> columns() {
                return columns;
            }

            @Override
            public Iterator<Batch> batches() {
                return Collections.emptyIterator();
            }

            @Override
            public long estimatedRows() {
                return 0;
            }

            @Override
            public void close() {
                // 无资源
            }
        };
    }

    /**
     * 内存数据集（常量节点/处理节点产出的情景；调用方保证行数受物化预算约束）
     * <p>按 {@link Batch#DEFAULT_SIZE} 以 {@link List#subList} 零拷贝切批。</p>
     *
     * @param columns 列结构
     * @param rows    行清单
     * @return 数据集
     */
    static DataSet of(List<ColumnSchema> columns, List<Row> rows) {
        return new DataSet() {
            /**
             * 是否已迭代
             */
            private boolean iterated;
            /**
             * 行数（释放行数据后仍保留，供展示与预算判断）
             */
            private final long rowCount = rows.size();
            /**
             * 行数据（releaseRows 后置空，保留列结构）
             */
            private List<Row> remaining = rows;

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
                // 迭代开始即快照，释放行数据不影响正在进行的读取
                List<Row> data = remaining;
                return new Iterator<>() {
                    /**
                     * 当前行偏移
                     */
                    private int offset;

                    @Override
                    public boolean hasNext() {
                        return offset < data.size();
                    }

                    @Override
                    public Batch next() {
                        if (!hasNext()) {
                            throw new NoSuchElementException();
                        }
                        int end = Math.min(data.size(), offset + Batch.DEFAULT_SIZE);
                        Batch batch = new Batch((long) offset / Batch.DEFAULT_SIZE, data.subList(offset, end));
                        offset = end;
                        return batch;
                    }
                };
            }

            @Override
            public long estimatedRows() {
                return rowCount;
            }

            @Override
            public void close() {
                // 无资源
            }

            @Override
            public void releaseRows() {
                remaining = List.of();
            }

            @Override
            public List<Row> materializedRows() {
                return Collections.unmodifiableList(remaining);
            }
        };
    }

    /**
     * 整表单批数据集：内存型节点（{@code memResident}）把全量结果整体交给下游时使用，
     * 整表只产生一个批（区别于 {@link #of} 的 {@link Batch#DEFAULT_SIZE} 行切批）。
     * <p>调用方保证行数受物化预算约束。</p>
     *
     * @param columns 列结构
     * @param rows    行清单
     * @return 数据集
     */
    static DataSet whole(List<ColumnSchema> columns, List<Row> rows) {
        return new DataSet() {
            /**
             * 是否已迭代
             */
            private boolean iterated;
            /**
             * 行数（释放行数据后仍保留，供展示与预算判断）
             */
            private final long rowCount = rows.size();
            /**
             * 行数据（releaseRows 后置空，保留列结构）
             */
            private List<Row> remaining = rows;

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
                List<Row> data = remaining;
                if (data.isEmpty()) {
                    return Collections.emptyIterator();
                }
                return Collections.singletonList(new Batch(0, data)).iterator();
            }

            @Override
            public long estimatedRows() {
                return rowCount;
            }

            @Override
            public void close() {
                // 无资源
            }

            @Override
            public void releaseRows() {
                remaining = List.of();
            }

            @Override
            public List<Row> materializedRows() {
                return Collections.unmodifiableList(remaining);
            }
        };
    }

    /**
     * 以列名生成空行（设置变量等无需行的场景）
     *
     * @param names 列名
     * @return 列结构清单
     */
    static List<ColumnSchema> columnsOf(String... names) {
        return Arrays.stream(names).map(ColumnSchema::of).toList();
    }
}

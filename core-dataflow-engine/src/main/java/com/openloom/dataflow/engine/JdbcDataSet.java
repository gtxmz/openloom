package com.openloom.dataflow.engine;

import com.openloom.common.exception.BusinessException;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.utils.DbUtils;

import java.sql.Clob;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

/**
 * JDBC 游标数据集：按批惰性读取 ResultSet，close 时级联释放 ResultSet/Statement/Connection（连接归还池）。
 * <p>只能消费一次；消费行数实时计数供运行记录统计。是否真正流式取决于驱动与连接参数
 * （MySQL 需 useCursorFetch，PostgreSQL 需关闭 autocommit）。</p>
 *
 * @since 0.0.1
 */
public final class JdbcDataSet implements DataSet {
    /**
     * 数据库连接
     */
    private final Connection connection;
    /**
     * 语句
     */
    private final PreparedStatement statement;
    /**
     * 结果集
     */
    private final ResultSet resultSet;
    /**
     * 列结构
     */
    private final List<ColumnSchema> columns;
    /**
     * 每批行数
     */
    private final int batchSize;
    /**
     * 取消检查（可空）
     */
    private final BooleanSupplier canceled;
    /**
     * 已消费行数
     */
    private final AtomicLong consumed = new AtomicLong();
    /**
     * 是否已迭代
     */
    private boolean iterated;
    /**
     * 是否已关闭
     */
    private volatile boolean closed;

    /**
     * 构造游标数据集（按默认批大小读取）
     *
     * @param connection 数据库连接（关闭时归还）
     * @param statement  语句
     * @param resultSet  结果集
     * @throws SQLException 读取元数据失败时
     */
    public JdbcDataSet(Connection connection, PreparedStatement statement, ResultSet resultSet) throws SQLException {
        this(connection, statement, resultSet, Batch.DEFAULT_SIZE, null);
    }

    /**
     * 构造游标数据集
     *
     * @param connection 数据库连接（关闭时归还）
     * @param statement  语句
     * @param resultSet  结果集
     * @param batchSize  每批行数（非正数按 1 兜底）
     * @throws SQLException 读取元数据失败时
     */
    public JdbcDataSet(Connection connection, PreparedStatement statement, ResultSet resultSet, int batchSize)
            throws SQLException {
        this(connection, statement, resultSet, batchSize, null);
    }

    /**
     * 构造游标数据集
     *
     * @param connection 数据库连接（关闭时归还）
     * @param statement  语句
     * @param resultSet  结果集
     * @param batchSize  每批行数（非正数按 1 兜底）
     * @param canceled   取消检查（可空）
     * @throws SQLException 读取元数据失败时
     */
    public JdbcDataSet(Connection connection, PreparedStatement statement, ResultSet resultSet, int batchSize,
                       BooleanSupplier canceled) throws SQLException {
        this.connection = connection;
        this.statement = statement;
        this.resultSet = resultSet;
        this.batchSize = batchSize > 0 ? batchSize : 1;
        this.canceled = canceled;
        var metaData = resultSet.getMetaData();
        List<ColumnSchema> list = new ArrayList<>(metaData.getColumnCount());
        for (int i = 1; i <= metaData.getColumnCount(); i++) {
            list.add(new ColumnSchema(metaData.getColumnLabel(i), kindOf(metaData.getColumnType(i)),
                    metaData.getColumnTypeName(i)));
        }
        this.columns = List.copyOf(list);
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
             * 已预取的批
             */
            private Batch nextBatch;
            /**
             * 是否已到末尾
             */
            private boolean finished;
            /**
             * 下一批批号
             */
            private long batchNumber;

            /**
             * 预取下一批（攒满 batchSize 或读完）
             */
            private void advance() {
                if (nextBatch != null || finished) {
                    return;
                }
                if (closed) {
                    finished = true;
                    return;
                }
                List<Row> rows = new ArrayList<>(Math.min(batchSize, 1024));
                try {
                    while (rows.size() < batchSize) {
                        if (canceled != null && canceled.getAsBoolean()) {
                            throw new BusinessException("节点读取数据库数据已取消");
                        }
                        if (!resultSet.next()) {
                            break;
                        }
                        rows.add(toRow(resultSet, columns.size()));
                    }
                } catch (SQLException e) {
                    consumed.addAndGet(rows.size());
                    throw new IllegalStateException("读取结果集失败（第 " + batchNumber + " 批）：" + e.getMessage(), e);
                } catch (RuntimeException e) {
                    consumed.addAndGet(rows.size());
                    throw e;
                }
                consumed.addAndGet(rows.size());
                if (rows.isEmpty()) {
                    finished = true;
                    return;
                }
                nextBatch = new Batch(batchNumber++, rows);
            }

            @Override
            public boolean hasNext() {
                advance();
                return nextBatch != null;
            }

            @Override
            public Batch next() {
                advance();
                if (nextBatch == null) {
                    throw new NoSuchElementException();
                }
                Batch batch = nextBatch;
                nextBatch = null;
                return batch;
            }
        };
    }

    @Override
    public long estimatedRows() {
        return -1;
    }

    @Override
    public long consumedRows() {
        return consumed.get();
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        closeQuietly(resultSet);
        closeQuietly(statement);
        closeQuietly(connection);
    }

    /**
     * JDBC 类型 → 平台语义列类型（未知类型归一为 AUTO）
     *
     * @param sqlType {@link java.sql.Types} 常量
     * @return 语义列类型
     */
    private static DynamicColumnKind kindOf(int sqlType) {
        return switch (sqlType) {
            case Types.BIGINT -> DynamicColumnKind.ID;
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER -> DynamicColumnKind.INT;
            case Types.NUMERIC, Types.DECIMAL, Types.FLOAT, Types.REAL, Types.DOUBLE ->
                    DynamicColumnKind.DECIMAL;
            case Types.CHAR, Types.VARCHAR, Types.NCHAR, Types.NVARCHAR -> DynamicColumnKind.STRING;
            case Types.LONGVARCHAR, Types.LONGNVARCHAR, Types.CLOB, Types.NCLOB ->
                    DynamicColumnKind.LONG_TEXT;
            case Types.DATE -> DynamicColumnKind.DATE;
            case Types.TIME, Types.TIME_WITH_TIMEZONE -> DynamicColumnKind.TIME;
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> DynamicColumnKind.DATETIME;
            case Types.BOOLEAN, Types.BIT -> DynamicColumnKind.BOOLEAN;
            default -> DynamicColumnKind.AUTO;
        };
    }

    /**
     * 结果集行 → 行对象（Clob 归一化为字符串）
     *
     * @param resultSet 结果集（游标在有效行）
     * @param columns   列数
     * @return 行
     * @throws SQLException 读取失败时
     */
    private static Row toRow(ResultSet resultSet, int columns) throws SQLException {
        Object[] values = new Object[columns];
        for (int i = 0; i < columns; i++) {
            Object value = resultSet.getObject(i + 1);
            values[i] = value instanceof Clob clob ? DbUtils.clobToString(clob) : value;
        }
        return new Row(values);
    }

    /**
     * 静默关闭 JDBC 资源
     *
     * @param closeable 资源
     */
    private static void closeQuietly(AutoCloseable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception ignored) {
            // 释放失败不影响收尾
        }
    }
}

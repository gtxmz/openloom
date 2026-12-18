package com.openloom.dataflow.engine;

import com.openloom.core.dataflow.engine.node.builtin.DbWriteNode;
import com.openloom.dataflow.engine.node.builtin.DbWriteSqlBuilder;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 数据库输出节点四写入模式的 H2 真执行回归：表名与列名均为保留字（{@code order}/{@code describe}），
 * 语句由 {@link DbWriteSqlBuilder} 生成，验证引用后的语句可执行、绑定顺序与列顺序一致。
 *
 * @since 0.0.1
 */
class DbWriteQuotedExecuteTest {

    private static final String TABLE = "order";

    private static final List<ColumnSchema> COLUMNS = List.of(
            ColumnSchema.of("id"), ColumnSchema.of("describe"));

    private Connection connection;

    @AfterEach
    void tearDown() throws SQLException {
        if (connection != null && !connection.isClosed()) {
            connection.close();
        }
    }

    @Test
    void insertWritesRowsWithReservedIdentifiers() throws Exception {
        connection = openDatabase();
        DataSet input = rowsOf(new Object[]{1, "a"}, new Object[]{2, "b"});

        long written = invoke(connection, "INSERT", input, List.of());

        assertEquals(2, written);
        assertEquals(Map.of(1, "a", 2, "b"), selectAll(connection));
    }

    @Test
    void updateByKeyUpdatesMatchedRows() throws Exception {
        connection = openDatabase();
        seed(connection, "INSERT INTO \"order\" VALUES (1, 'a'), (2, 'b')");
        DataSet input = rowsOf(new Object[]{1, "x"}, new Object[]{2, "y"});

        long written = invoke(connection, "UPDATE_BY_KEY", input, List.of("id"));

        assertEquals(2, written);
        assertEquals(Map.of(1, "x", 2, "y"), selectAll(connection));
    }

    @Test
    void upsertUpdatesMatchedAndInsertsMissing() throws Exception {
        connection = openDatabase();
        seed(connection, "INSERT INTO \"order\" VALUES (1, 'old')");
        DataSet input = rowsOf(new Object[]{1, "u1"}, new Object[]{2, "u2"});

        long written = invoke(connection, "UPSERT", input, List.of("id"));

        assertEquals(2, written);
        assertEquals(Map.of(1, "u1", 2, "u2"), selectAll(connection));
    }

    @Test
    void deleteByKeyRemovesRows() throws Exception {
        connection = openDatabase();
        seed(connection, "INSERT INTO \"order\" VALUES (1, 'a'), (2, 'b')");
        DataSet input = rowsOf(new Object[]{2, "b"});

        long written = invoke(connection, "DELETE_BY_KEY", input, List.of("id"));

        assertEquals(1, written);
        assertEquals(Map.of(1, "a"), selectAll(connection));
    }

    /**
     * 打开 H2 内存库并建保留字表/列
     *
     * @return 连接（自动提交）
     */
    private Connection openDatabase() throws SQLException {
        Connection raw = DriverManager.getConnection(
                "jdbc:h2:mem:quoted_" + System.nanoTime() + ";DB_CLOSE_DELAY=-1", "sa", "");
        try (Statement statement = raw.createStatement()) {
            statement.execute("CREATE TABLE \"order\" (\"id\" INT PRIMARY KEY, \"describe\" VARCHAR(50))");
        }
        return raw;
    }

    /**
     * 预置数据
     *
     * @param target    连接
     * @param insertSql 插入语句
     */
    private void seed(Connection target, String insertSql) throws SQLException {
        try (Statement statement = target.createStatement()) {
            statement.execute(insertSql);
        }
    }

    /**
     * 反射调用节点私有 execute（语句由构建器生成，验证真实执行）
     *
     * @param target 连接
     * @param mode   写入模式
     * @param input  输入数据
     * @param keys   主键列
     * @return 写入行数
     */
    private long invoke(Connection target, String mode, DataSet input, List<String> keys) throws Exception {
        LinkedHashMap<String, Integer> targetToSource = new LinkedHashMap<>();
        targetToSource.put("id", 0);
        targetToSource.put("describe", 1);
        String sql = DbWriteSqlBuilder.build(DynamicDatabase.H2, null, TABLE, mode, targetToSource, keys);
        var node = new DbWriteNode();
        var method = DbWriteNode.class.getDeclaredMethod("execute", Connection.class, String.class, String.class,
                LinkedHashMap.class, List.class, DataSet.class, int.class, long.class, NodeContext.class);
        method.setAccessible(true);
        try {
            return (long) method.invoke(node, target, sql, mode, targetToSource, keys, input,
                    100, 0L, context());
        } catch (InvocationTargetException e) {
            throw (Exception) e.getCause();
        }
    }

    /**
     * 构造节点上下文
     *
     * @return 节点上下文
     */
    private static NodeContext context() {
        var flow = new DataFlowContext(TriggerContext.manual(1L, "测试", 1L, "127.0.0.1", Map.of()),
                null, Set.of(""), null, MaterializeBudget.DEFAULT, null);
        return new NodeContext(flow, "node", "测试", "builtin:dbWrite", Map.of(), false);
    }

    /**
     * 查询全表（引用保留字标识符）
     *
     * @param target 连接
     * @return id → describe
     */
    private static Map<Integer, String> selectAll(Connection target) throws SQLException {
        Map<Integer, String> rows = new LinkedHashMap<>();
        try (Statement statement = target.createStatement();
             ResultSet resultSet = statement.executeQuery(
                     "SELECT \"id\", \"describe\" FROM \"order\" ORDER BY \"id\"")) {
            while (resultSet.next()) {
                rows.put(resultSet.getInt(1), resultSet.getString(2));
            }
        }
        return rows;
    }

    /**
     * 构造内存输入
     *
     * @param values 行值
     * @return 数据集
     */
    private static DataSet rowsOf(Object[]... values) {
        List<Row> rows = new ArrayList<>(values.length);
        for (Object[] value : values) {
            rows.add(new Row(value));
        }
        return DataSet.of(COLUMNS, rows);
    }
}

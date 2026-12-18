package com.openloom.dataflow.engine;

import com.openloom.core.dataflow.engine.node.builtin.DbWriteNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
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
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 数据库输出节点 UPSERT 批量化回归：复用 UPDATE/INSERT 语句的两段式语义（先更新后插入）、
 * 未命中行批量新增、按行数阈值分段提交，以及分段提交后失败时已提交段不丢。
 *
 * @since 0.0.1
 */
class DbWriteUpsertTest {

    private static final String UPSERT_SQL =
            "UPDATE t SET v = ? WHERE id = ?\nINSERT INTO t (id, v) VALUES (?, ?)";

    private static final List<ColumnSchema> COLUMNS = List.of(
            ColumnSchema.of("id"), ColumnSchema.of("v"));

    private Connection connection;

    @AfterEach
    void tearDown() throws SQLException {
        if (connection != null && !connection.isClosed()) {
            connection.close();
        }
    }

    @Test
    void upsertUpdatesMatchedAndInsertsMissing() throws Exception {
        connection = openDatabase(false);
        seed(connection, "INSERT INTO t VALUES (1, 'old1'), (2, 'old2')");
        DataSet input = rowsOf(
                new Object[]{1, "new1"},
                new Object[]{2, "new2"},
                new Object[]{3, "new3"},
                new Object[]{4, "new4"});

        long written = invokeUpsert(connection, input, 2, 0);

        assertEquals(4, written, "命中更新 + 未命中新增都应计入写入行数");
        assertEquals(Map.of(1, "new1", 2, "new2", 3, "new3", 4, "new4"), selectAll(connection));
    }

    @Test
    void upsertCommitsPerConfiguredRows() throws Exception {
        connection = openDatabase(false);
        seed(connection, "INSERT INTO t VALUES (1, 'old1')");
        AtomicInteger commits = new AtomicInteger();
        Connection counting = countCommits(connection, commits);
        DataSet input = rowsOf(
                new Object[]{1, "n1"},
                new Object[]{2, "n2"},
                new Object[]{3, "n3"},
                new Object[]{4, "n4"});

        long written = invokeUpsert(counting, input, 2, 2);

        assertEquals(4, written);
        assertEquals(2, commits.get(), "每 2 行提交一次，4 行应提交 2 次");
        assertEquals(4, selectAll(connection).size());
    }

    @Test
    void failureAfterSegmentCommitKeepsCommittedRows() throws Exception {
        connection = openDatabase(false);
        seed(connection, "INSERT INTO t VALUES (1, 'old1'), (2, 'old2')");
        // 第二批中的 id=3 值为 null 违反 NOT NULL，触发批量新增失败
        DataSet input = rowsOf(
                new Object[]{1, "c1"},
                new Object[]{2, "c2"},
                new Object[]{3, null},
                new Object[]{4, "c4"});
        AtomicInteger commits = new AtomicInteger();

        assertThrows(SQLException.class, () -> invokeUpsert(countCommits(connection, commits), input, 2, 2));
        assertEquals(1, commits.get(), "仅第一段提交成功，失败段未提交");
        // 与节点 handle 的失败分支一致：未提交段回滚，已提交段不受影响
        connection.rollback();

        Map<Integer, String> rows = selectAll(connection);
        assertEquals(2, rows.size(), "已提交段保留，未提交段回滚");
        assertEquals("c1", rows.get(1), "第一批更新已提交");
        assertEquals("c2", rows.get(2));
        assertTrue(!rows.containsKey(3) && !rows.containsKey(4), "未提交段不应落库");
    }

    /**
     * 打开 H2 内存库并建表
     *
     * @param autoCommit 自动提交开关
     * @return 连接
     */
    private Connection openDatabase(boolean autoCommit) throws SQLException {
        Connection raw = DriverManager.getConnection(
                "jdbc:h2:mem:upsert_" + System.nanoTime() + ";DB_CLOSE_DELAY=-1", "sa", "");
        try (Statement statement = raw.createStatement()) {
            statement.execute("CREATE TABLE t (id INT PRIMARY KEY, v VARCHAR(50) NOT NULL)");
        }
        raw.setAutoCommit(autoCommit);
        return raw;
    }

    /**
     * 预置数据并提交
     *
     * @param target    连接
     * @param insertSql 插入语句
     */
    private void seed(Connection target, String insertSql) throws SQLException {
        boolean autoCommit = target.getAutoCommit();
        try (Statement statement = target.createStatement()) {
            statement.execute(insertSql);
        }
        if (!autoCommit) {
            target.commit();
        }
    }

    /**
     * 反射调用 UPSERT 批量执行
     *
     * @param target        连接
     * @param input         输入数据
     * @param batchSize     批量大小
     * @param commitRows    分段提交行数（0=不分段）
     * @return 写入行数
     */
    private long invokeUpsert(Connection target, DataSet input, int batchSize, long commitRows) throws Exception {
        var node = new DbWriteNode();
        var method = DbWriteNode.class.getDeclaredMethod("executeUpsert", Connection.class, String.class,
                LinkedHashMap.class, List.class, DataSet.class, int.class, long.class, NodeContext.class);
        method.setAccessible(true);
        LinkedHashMap<String, Integer> targetToSource = new LinkedHashMap<>();
        targetToSource.put("id", 0);
        targetToSource.put("v", 1);
        try {
            return (long) method.invoke(node, target, UPSERT_SQL, targetToSource, List.of("id"), input,
                    batchSize, commitRows, context());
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
     * 包装连接并统计 commit 次数
     *
     * @param real    真实连接
     * @param commits 计数
     * @return 代理连接
     */
    private static Connection countCommits(Connection real, AtomicInteger commits) {
        return (Connection) Proxy.newProxyInstance(DbWriteUpsertTest.class.getClassLoader(),
                new Class<?>[]{Connection.class}, (proxy, method, args) -> {
                    if ("commit".equals(method.getName())) {
                        commits.incrementAndGet();
                    }
                    try {
                        return method.invoke(real, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    /**
     * 查询全表
     *
     * @param target 连接
     * @return id → v
     */
    private static Map<Integer, String> selectAll(Connection target) throws SQLException {
        Map<Integer, String> rows = new LinkedHashMap<>();
        try (Statement statement = target.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT id, v FROM t ORDER BY id")) {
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

package com.openloom.dataflow.engine;

import com.openloom.core.dataflow.engine.node.builtin.DbWriteNode;
import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.DynamicIndex;
import com.openloom.core.service.impl.schema.DynamicTableFacade;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 自动建表继承：唯一上游选表读取时继承列类型/非空/注释/主键与索引，列映射可显式覆盖；
 * 继承计划在 H2 上真执行，校验主键、非空、注释与索引落库。
 *
 * @since 0.0.1
 */
class DbWriteCreateTableTest {

    private Connection connection;

    @AfterEach
    void tearDown() throws SQLException {
        if (connection != null && !connection.isClosed()) {
            connection.close();
        }
    }

    /**
     * 构造节点上下文
     *
     * @param properties 节点属性
     * @return 节点上下文
     */
    private static NodeContext context(Map<String, Object> properties) {
        var flow = new DataFlowContext(TriggerContext.manual(1L, "测试", 1L, "127.0.0.1", Map.of()),
                null, Set.of(""), null, MaterializeBudget.DEFAULT, null);
        return new NodeContext(flow, "node", "测试", "builtin:dbWrite", properties, false);
    }

    /**
     * 构造继承列属性
     *
     * @return 继承列
     */
    private static List<Map<String, Object>> inheritedColumns() {
        var id = new LinkedHashMap<String, Object>();
        id.put("name", "id");
        id.put("kind", "ID");
        id.put("notNull", true);
        id.put("primaryKey", true);
        id.put("comment", "主键");
        var name = new LinkedHashMap<String, Object>();
        name.put("name", "name");
        name.put("kind", "STRING");
        name.put("length", 64);
        name.put("notNull", true);
        name.put("comment", "姓名");
        return List.of(id, name);
    }

    /**
     * 反射调用 buildDdlPlan
     *
     * @param props          节点属性
     * @param inputColumns   上游列
     * @param columnMappings 列映射
     * @return [列定义, 主键列]
     */
    @SuppressWarnings("unchecked")
    private static Object[] buildDdlPlan(Map<String, Object> props, List<ColumnSchema> inputColumns,
                                         List<Map<String, Object>> columnMappings) {
        try {
            Method method = DbWriteNode.class.getDeclaredMethod("buildDdlPlan", NodeContext.class,
                    List.class, List.class);
            method.setAccessible(true);
            Object plan = method.invoke(new DbWriteNode(), context(props), inputColumns, columnMappings);
            Method columns = plan.getClass().getDeclaredMethod("columns");
            columns.setAccessible(true);
            Method keys = plan.getClass().getDeclaredMethod("primaryKeyColumns");
            keys.setAccessible(true);
            return new Object[]{columns.invoke(plan), keys.invoke(plan)};
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 反射调用 buildIndexes
     *
     * @param props   节点属性
     * @param table   目标表
     * @param columns 目标列定义
     * @return 索引定义
     */
    @SuppressWarnings("unchecked")
    private static List<DynamicIndex> buildIndexes(Map<String, Object> props, String table,
                                                   List<DynamicColumn> columns) {
        try {
            Method method = DbWriteNode.class.getDeclaredMethod("buildIndexes", NodeContext.class,
                    String.class, List.class);
            method.setAccessible(true);
            return (List<DynamicIndex>) method.invoke(new DbWriteNode(), context(props), table, columns);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void uniqueUpstreamInheritsColumnStructure() {
        var props = new LinkedHashMap<String, Object>();
        props.put("tableMode", "CREATE");
        props.put("createColumns", inheritedColumns());
        var input = List.of(
                new ColumnSchema("id", DynamicColumnKind.AUTO, null),
                new ColumnSchema("name", DynamicColumnKind.AUTO, null));

        Object[] plan = buildDdlPlan(props, input, List.of());
        @SuppressWarnings("unchecked")
        var columns = (List<DynamicColumn>) plan[0];
        @SuppressWarnings("unchecked")
        var keys = (List<String>) plan[1];

        assertEquals(2, columns.size());
        DynamicColumn id = columns.get(0);
        assertEquals(DynamicColumnKind.ID, id.getKind(), "类型按继承的主键类型");
        assertTrue(id.isNotNull(), "继承非空");
        assertEquals("主键", id.getComment(), "继承注释");
        DynamicColumn name = columns.get(1);
        assertEquals(DynamicColumnKind.STRING, name.getKind());
        assertEquals(64, name.getLength(), "继承长度");
        assertTrue(name.isNotNull());
        assertEquals("姓名", name.getComment());
        assertEquals(List.of("id"), keys, "继承主键列");
    }

    @Test
    void mappingExplicitNotNullFalseOverridesInherited() {
        var props = new LinkedHashMap<String, Object>();
        props.put("tableMode", "CREATE");
        props.put("createColumns", inheritedColumns());
        var mapping = new LinkedHashMap<String, Object>();
        mapping.put("source", "name");
        mapping.put("target", "name");
        mapping.put("notNull", false);

        Object[] plan = buildDdlPlan(props, List.of(new ColumnSchema("name", DynamicColumnKind.STRING, null)),
                List.of(mapping));
        @SuppressWarnings("unchecked")
        var columns = (List<DynamicColumn>) plan[0];

        assertEquals(1, columns.size());
        DynamicColumn name = columns.get(0);
        assertFalse(name.isNotNull(), "映射显式 notNull=false 覆盖继承的非空");
        assertEquals(64, name.getLength(), "长度仍从同名继承");
        assertEquals("姓名", name.getComment(), "注释仍从同名继承");
    }

    @Test
    void withoutInheritanceColumnsFollowUpstreamKind() {
        var props = new LinkedHashMap<String, Object>();
        props.put("tableMode", "CREATE");
        Object[] plan = buildDdlPlan(props, List.of(
                new ColumnSchema("id", DynamicColumnKind.ID, null),
                new ColumnSchema("amount", DynamicColumnKind.DECIMAL, null)), List.of());
        @SuppressWarnings("unchecked")
        var columns = (List<DynamicColumn>) plan[0];
        @SuppressWarnings("unchecked")
        var keys = (List<String>) plan[1];

        assertEquals(DynamicColumnKind.ID, columns.get(0).getKind());
        assertEquals(DynamicColumnKind.DECIMAL, columns.get(1).getKind());
        assertFalse(columns.get(0).isNotNull(), "无继承时默认可为空");
        assertTrue(keys.isEmpty(), "无继承时没有主键");
    }

    @Test
    void indexesInheritedWithTablePrefixAndDeduplicated() {
        var props = new LinkedHashMap<String, Object>();
        props.put("tableMode", "CREATE");
        var unique = new LinkedHashMap<String, Object>();
        unique.put("name", "uk_name");
        unique.put("unique", true);
        unique.put("columns", List.of("name"));
        var duplicate = new LinkedHashMap<String, Object>();
        duplicate.put("name", "uk_name");
        duplicate.put("unique", false);
        duplicate.put("columns", List.of("name"));
        props.put("createIndexes", List.of(unique, duplicate));

        var columns = List.of(DynamicColumn.of("id", DynamicColumnKind.ID),
                DynamicColumn.of("name", DynamicColumnKind.STRING).length(64));
        var indexes = buildIndexes(props, "t_user_2", columns);

        assertEquals(2, indexes.size());
        assertEquals("t_user_2_uk_name", indexes.get(0).getName());
        assertTrue(indexes.get(0).isUnique());
        assertEquals(List.of("name"), indexes.get(0).getColumns());
        assertEquals("t_user_2_uk_name_2", indexes.get(1).getName(), "重名追加序号");
    }

    @Test
    void indexWithMissingColumnIsSkipped() {
        var props = new LinkedHashMap<String, Object>();
        var raw = new LinkedHashMap<String, Object>();
        raw.put("name", "idx_missing");
        raw.put("unique", false);
        raw.put("columns", List.of("not_exists"));
        props.put("createIndexes", List.of(raw));

        var indexes = buildIndexes(props, "t_user_2", List.of(DynamicColumn.of("id", DynamicColumnKind.ID)));
        assertTrue(indexes.isEmpty(), "索引列不在目标列集合时跳过");
    }

    @Test
    void createPlanExecutesOnH2WithPrimaryKeyNotNullCommentAndIndex() throws Exception {
        var props = new LinkedHashMap<String, Object>();
        props.put("tableMode", "CREATE");
        props.put("createColumns", inheritedColumns());
        var raw = new LinkedHashMap<String, Object>();
        raw.put("name", "uk_name");
        raw.put("unique", true);
        raw.put("columns", List.of("name"));
        props.put("createIndexes", List.of(raw));
        Object[] plan = buildDdlPlan(props, List.of(
                new ColumnSchema("id", DynamicColumnKind.AUTO, null),
                new ColumnSchema("name", DynamicColumnKind.AUTO, null)), List.of());
        @SuppressWarnings("unchecked")
        var columns = (List<DynamicColumn>) plan[0];
        @SuppressWarnings("unchecked")
        var keys = (List<String>) plan[1];
        var indexes = buildIndexes(props, "t_user_2", columns);

        connection = DriverManager.getConnection(
                "jdbc:h2:mem:create_" + System.nanoTime() + ";DB_CLOSE_DELAY=-1", "sa", "");
        executePlan(DynamicDatabase.H2, "t_user_2", columns, indexes);
        String pkSql = DynamicDatabase.H2.addPrimaryKeySql("t_user_2", keys);
        assertNotNull(pkSql);
        execute(pkSql);

        DatabaseMetaData meta = connection.getMetaData();
        List<String> pkColumns = new ArrayList<>();
        try (ResultSet rs = meta.getPrimaryKeys(connection.getCatalog(), null, "t_user_2")) {
            while (rs.next()) {
                pkColumns.add(rs.getString("COLUMN_NAME"));
            }
        }
        assertEquals(List.of("id"), pkColumns, "主键继承并落库");

        boolean nameNotNull = false;
        String nameComment = null;
        try (ResultSet rs = meta.getColumns(connection.getCatalog(), null, "t_user_2", "name")) {
            if (rs.next()) {
                nameNotNull = rs.getInt("NULLABLE") == DatabaseMetaData.columnNoNulls;
                nameComment = rs.getString("REMARKS");
            }
        }
        assertTrue(nameNotNull, "继承的 not null 落库");
        assertEquals("姓名", nameComment, "继承的列注释落库");

        boolean indexFound = false;
        try (ResultSet rs = meta.getIndexInfo(connection.getCatalog(), null, "t_user_2", false, false)) {
            while (rs.next()) {
                if ("t_user_2_uk_name".equals(rs.getString("INDEX_NAME"))) {
                    indexFound = true;
                    assertEquals(0, rs.getInt("NON_UNIQUE"), "继承的唯一索引落库");
                }
            }
        }
        assertTrue(indexFound, "继承的索引落库");
    }

    @Test
    void createTableWritesTableCommentOnH2() throws Exception {
        var columns = List.of(DynamicColumn.of("id", DynamicColumnKind.ID),
                DynamicColumn.of("name", DynamicColumnKind.STRING).length(64));
        connection = DriverManager.getConnection(
                "jdbc:h2:mem:comment_" + System.nanoTime() + ";DB_CLOSE_DELAY=-1", "sa", "");
        executePlan(DynamicDatabase.H2, "t_order_arch", "订单归档表", columns, List.of());

        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("select remarks from information_schema.tables "
                     + "where table_name = 't_order_arch'")) {
            assertTrue(rs.next(), "表已创建");
            assertEquals("订单归档表", rs.getString(1), "表描述作为表注释落库");
        }
    }

    /**
     * 反射调用建表语句计划并在 H2 上执行
     *
     * @param dialect 方言
     * @param table   表名
     * @param columns 列定义
     * @param indexes 索引定义
     */
    private void executePlan(DynamicDatabase dialect, String table, List<DynamicColumn> columns,
                             List<DynamicIndex> indexes) throws Exception {
        executePlan(dialect, table, null, columns, indexes);
    }

    /**
     * 反射调用建表语句计划并在 H2 上执行（带表描述）
     *
     * @param dialect      方言
     * @param table        表名
     * @param tableComment 表描述
     * @param columns      列定义
     * @param indexes      索引定义
     */
    private void executePlan(DynamicDatabase dialect, String table, String tableComment,
                             List<DynamicColumn> columns, List<DynamicIndex> indexes) throws Exception {
        Method method = DynamicTableFacade.class.getDeclaredMethod("planCreateTable", DynamicDatabase.class,
                String.class, String.class, List.class, List.class);
        method.setAccessible(true);
        Object plan;
        try {
            plan = method.invoke(null, dialect, table, tableComment, columns, indexes);
        } catch (InvocationTargetException e) {
            throw (Exception) e.getCause();
        }
        Method tableStatements = plan.getClass().getDeclaredMethod("tableStatements");
        tableStatements.setAccessible(true);
        @SuppressWarnings("unchecked")
        var statements = (List<String>) tableStatements.invoke(plan);
        for (String sql : statements) {
            execute(sql);
        }
        Method indexPlans = plan.getClass().getDeclaredMethod("indexPlans");
        indexPlans.setAccessible(true);
        @SuppressWarnings("unchecked")
        var plans = (List<Object>) indexPlans.invoke(plan);
        for (Object indexPlan : plans) {
            Method indexStatements = indexPlan.getClass().getDeclaredMethod("statements");
            indexStatements.setAccessible(true);
            @SuppressWarnings("unchecked")
            var indexSqls = (List<String>) indexStatements.invoke(indexPlan);
            for (String sql : indexSqls) {
                execute(sql);
            }
        }
    }

    /**
     * 执行一条 DDL
     *
     * @param sql 语句
     */
    private void execute(String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}

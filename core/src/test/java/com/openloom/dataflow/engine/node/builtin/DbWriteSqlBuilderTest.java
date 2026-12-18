package com.openloom.dataflow.engine.node.builtin;

import com.openloom.common.exception.BusinessException;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 数据库输出节点写入语句构建：四模式在各方言下的表名/列名引用、占位符与两段式 UPSERT 文本断言。
 *
 * @since 0.0.1
 */
class DbWriteSqlBuilderTest {

    /**
     * 目标列（含保留字列）
     *
     * @param targets 键值对：列名, 输入下标
     * @return 列映射
     */
    private static LinkedHashMap<String, Integer> targets(Object... targets) {
        var map = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < targets.length; i += 2) {
            map.put((String) targets[i], (Integer) targets[i + 1]);
        }
        return map;
    }

    /**
     * 各方言的 INSERT 期望文本（表 t，列 id/name）
     *
     * @return 方言与期望语句
     */
    static Stream<Arguments> insertCases() {
        return Stream.of(
                Arguments.of(DynamicDatabase.MYSQL,
                        "INSERT INTO `t` (`id`, `name`) VALUES (?, ?)"),
                Arguments.of(DynamicDatabase.POSTGRESQL,
                        "INSERT INTO \"t\" (\"id\", \"name\") VALUES (?, ?)"),
                Arguments.of(DynamicDatabase.SQLSERVER,
                        "INSERT INTO [t] ([id], [name]) VALUES (?, ?)"),
                Arguments.of(DynamicDatabase.ORACLE,
                        "INSERT INTO \"t\" (\"id\", \"name\") VALUES (?, ?)"),
                Arguments.of(DynamicDatabase.H2,
                        "INSERT INTO \"t\" (\"id\", \"name\") VALUES (?, ?)"),
                Arguments.of(DynamicDatabase.DB2,
                        "INSERT INTO \"t\" (\"id\", \"name\") VALUES (?, ?)"));
    }

    @ParameterizedTest(name = "{0} INSERT 引用表与列")
    @MethodSource("insertCases")
    void insertQuotesTableAndColumns(DynamicDatabase dialect, String expected) {
        String sql = DbWriteSqlBuilder.build(dialect, null, "t", DbWriteSqlBuilder.MODE_INSERT,
                targets("id", 0, "name", 1), List.of());
        assertEquals(expected, sql);
    }

    @Test
    void insertQuotesReservedWords() {
        String sql = DbWriteSqlBuilder.build(DynamicDatabase.MYSQL, null, "t_user",
                DbWriteSqlBuilder.MODE_INSERT, targets("describe", 0, "password", 1, "order", 2), List.of());
        assertEquals("INSERT INTO `t_user` (`describe`, `password`, `order`) VALUES (?, ?, ?)", sql);
    }

    @Test
    void insertQuotesSchemaQualifiedTable() {
        assertEquals("INSERT INTO `db1`.`t` (`id`) VALUES (?)",
                DbWriteSqlBuilder.build(DynamicDatabase.MYSQL, "db1", "t",
                        DbWriteSqlBuilder.MODE_INSERT, targets("id", 0), List.of()));
        assertEquals("INSERT INTO [dbo].[t] ([id]) VALUES (?)",
                DbWriteSqlBuilder.build(DynamicDatabase.SQLSERVER, "dbo", "t",
                        DbWriteSqlBuilder.MODE_INSERT, targets("id", 0), List.of()));
        assertEquals("INSERT INTO \"public\".\"t\" (\"id\") VALUES (?)",
                DbWriteSqlBuilder.build(DynamicDatabase.POSTGRESQL, "public", "t",
                        DbWriteSqlBuilder.MODE_INSERT, targets("id", 0), List.of()));
    }

    @Test
    void insertEscapesDelimiterInsideIdentifier() {
        assertEquals("INSERT INTO `a``b` (`c``d`) VALUES (?)",
                DbWriteSqlBuilder.build(DynamicDatabase.MYSQL, null, "a`b",
                        DbWriteSqlBuilder.MODE_INSERT, targets("c`d", 0), List.of()));
        assertEquals("INSERT INTO \"a\"\"b\" (\"c\"\"d\") VALUES (?)",
                DbWriteSqlBuilder.build(DynamicDatabase.POSTGRESQL, null, "a\"b",
                        DbWriteSqlBuilder.MODE_INSERT, targets("c\"d", 0), List.of()));
        assertEquals("INSERT INTO [a]]b] ([c]]d]) VALUES (?)",
                DbWriteSqlBuilder.build(DynamicDatabase.SQLSERVER, null, "a]b",
                        DbWriteSqlBuilder.MODE_INSERT, targets("c]d", 0), List.of()));
    }

    @Test
    void updateByKeyQuotesSetAndWhere() {
        String sql = DbWriteSqlBuilder.build(DynamicDatabase.MYSQL, null, "t",
                DbWriteSqlBuilder.MODE_UPDATE_BY_KEY, targets("id", 0, "order", 1), List.of("id"));
        assertEquals("UPDATE `t` SET `order` = ? WHERE `id` = ?", sql);
    }

    @Test
    void updateByKeySupportsCompositeKeys() {
        String sql = DbWriteSqlBuilder.build(DynamicDatabase.ORACLE, null, "t",
                DbWriteSqlBuilder.MODE_UPDATE_BY_KEY, targets("k1", 0, "k2", 1, "v", 2), List.of("k1", "k2"));
        assertEquals("UPDATE \"t\" SET \"v\" = ? WHERE \"k1\" = ? AND \"k2\" = ?", sql);
    }

    @Test
    void upsertIsTwoSegmentsSeparatedByNewline() {
        String sql = DbWriteSqlBuilder.build(DynamicDatabase.POSTGRESQL, "public", "t",
                DbWriteSqlBuilder.MODE_UPSERT, targets("id", 0, "v", 1), List.of("id"));
        assertEquals("UPDATE \"public\".\"t\" SET \"v\" = ? WHERE \"id\" = ?\n"
                + "INSERT INTO \"public\".\"t\" (\"id\", \"v\") VALUES (?, ?)", sql);
    }

    @Test
    void upsertExcludesKeyFromSetClause() {
        String sql = DbWriteSqlBuilder.build(DynamicDatabase.MYSQL, null, "t",
                DbWriteSqlBuilder.MODE_UPSERT, targets("id", 0, "code", 1, "name", 2), List.of("id", "code"));
        assertEquals("UPDATE `t` SET `name` = ? WHERE `id` = ? AND `code` = ?\n"
                + "INSERT INTO `t` (`id`, `code`, `name`) VALUES (?, ?, ?)", sql);
    }

    @Test
    void deleteByKeyQuotesTableAndColumns() {
        String sql = DbWriteSqlBuilder.build(DynamicDatabase.MYSQL, null, "t",
                DbWriteSqlBuilder.MODE_DELETE_BY_KEY, null, List.of("id"));
        assertEquals("DELETE FROM `t` WHERE `id` = ?", sql);
        assertEquals("DELETE FROM \"t\" WHERE \"order\" = ? AND \"describe\" = ?",
                DbWriteSqlBuilder.build(DynamicDatabase.ORACLE, null, "t",
                        DbWriteSqlBuilder.MODE_DELETE_BY_KEY, null, List.of("order", "describe")));
    }

    @Test
    void blankModeFallsBackToInsert() {
        assertEquals("INSERT INTO `t` (`id`) VALUES (?)",
                DbWriteSqlBuilder.build(DynamicDatabase.MYSQL, null, "t", null, targets("id", 0), List.of()));
        assertEquals("INSERT INTO `t` (`id`) VALUES (?)",
                DbWriteSqlBuilder.build(DynamicDatabase.MYSQL, null, "t", "  ", targets("id", 0), List.of()));
    }

    @Test
    void blankSchemaIgnoresQualification() {
        assertEquals("DELETE FROM `t` WHERE `id` = ?",
                DbWriteSqlBuilder.build(DynamicDatabase.MYSQL, "  ", "t",
                        DbWriteSqlBuilder.MODE_DELETE_BY_KEY, null, List.of("id")));
    }

    @Test
    void keyedModesRejectEmptyKeys() {
        assertThrows(BusinessException.class, () -> DbWriteSqlBuilder.build(DynamicDatabase.MYSQL, null, "t",
                DbWriteSqlBuilder.MODE_UPDATE_BY_KEY, targets("id", 0), List.of()));
        assertThrows(BusinessException.class, () -> DbWriteSqlBuilder.build(DynamicDatabase.MYSQL, null, "t",
                DbWriteSqlBuilder.MODE_UPSERT, targets("id", 0), List.of()));
        assertThrows(BusinessException.class, () -> DbWriteSqlBuilder.build(DynamicDatabase.MYSQL, null, "t",
                DbWriteSqlBuilder.MODE_DELETE_BY_KEY, null, List.of()));
    }

    @Test
    void unknownModeIsRejected() {
        assertThrows(BusinessException.class, () -> DbWriteSqlBuilder.build(DynamicDatabase.MYSQL, null, "t",
                "MERGE", targets("id", 0), List.of()));
    }

    @Test
    void blankTableIsRejected() {
        assertThrows(BusinessException.class, () -> DbWriteSqlBuilder.build(DynamicDatabase.MYSQL, null, " ",
                DbWriteSqlBuilder.MODE_INSERT, targets("id", 0), List.of()));
    }
}

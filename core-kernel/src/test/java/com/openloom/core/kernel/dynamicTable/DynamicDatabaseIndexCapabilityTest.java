package com.openloom.core.kernel.dynamicTable;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.DynamicIndex;

/**
 * 方言索引能力与大对象判定测试。
 *
 * <p>重点是三条防漂移钉子：{@code indexSupported} 必须与 {@link DynamicDatabase#createIndexSql} 的 null 分支一致
 * （漂移了就变成「声称不支持索引却生成了 SQL」）；{@code metadataQueryable} 必须涵盖所有写了
 * {@link DynamicDatabase#listIndexesSql()} 的方言（漂移了就变成「有查询 SQL 却声称查不到」）；
 * {@code isLobColumn} 必须与 {@link DynamicDatabase#columnType} 的 STRING 超长降级同步
 * （漂移了就变成「物理上是 longtext 却按 varchar 算索引键长度」）。</p>
 */
class DynamicDatabaseIndexCapabilityTest {

    /** 物理长文本类型可直接建索引的方言（longtext/text 在它们那里不是大对象） */
    private static final List<DynamicDatabase> LONG_TEXT_INDEXABLE = List.of(
            DynamicDatabase.SQLITE, DynamicDatabase.POSTGRESQL, DynamicDatabase.KINGBASE,
            DynamicDatabase.GAUSS, DynamicDatabase.DUCKDB, DynamicDatabase.SQL92);

    /** 物理长文本类型是大对象、必须指定前缀长度才能建索引的方言 */
    private static final List<DynamicDatabase> LONG_TEXT_IS_LOB = List.of(
            DynamicDatabase.MYSQL, DynamicDatabase.ORACLE, DynamicDatabase.SQLSERVER,
            DynamicDatabase.H2, DynamicDatabase.DAMENG, DynamicDatabase.DB2);

    /** 不支持通用二级索引语法的方言，必须与 createIndexSql 的 null 分支严格一致 */
    private static final List<DynamicDatabase> INDEX_UNSUPPORTED = List.of(
            DynamicDatabase.CLICKHOUSE, DynamicDatabase.TDENGINE);

    // ===================== 能力开关与 DDL 生成的一致性 =====================

    @ParameterizedTest
    @EnumSource(DynamicDatabase.class)
    void indexSupportedMatchesCreateIndexSql(DynamicDatabase dialect) {
        var index = DynamicIndex.of("idx_t_c", false, List.of("c"));
        assertEquals(dialect.indexCapability().indexSupported(), dialect.createIndexSql("t", index) != null,
                dialect + " 的 indexSupported 与 createIndexSql 是否返回 null 不一致");
    }

    @ParameterizedTest
    @EnumSource(DynamicDatabase.class)
    void indexUnsupportedIsExactlyClickHouseAndTdengine(DynamicDatabase dialect) {
        assertEquals(INDEX_UNSUPPORTED.contains(dialect), !dialect.indexCapability().indexSupported());
        assertEquals(INDEX_UNSUPPORTED.contains(dialect), dialect.dropIndexSql("t", "idx") == null);
    }

    @ParameterizedTest
    @EnumSource(DynamicDatabase.class)
    void metadataQueryableCoversEveryHandWrittenSql(DynamicDatabase dialect) {
        //写了索引清单查询 SQL 的方言必然可查；反之不成立（H2/DuckDB/SQL92 靠 JDBC 元数据兜底）
        if (dialect.listIndexesSql() != null) {
            assertTrue(dialect.indexCapability().metadataQueryable(),
                    dialect + " 有 listIndexesSql 却声称索引元数据不可查");
        }
        assertEquals(INDEX_UNSUPPORTED.contains(dialect), !dialect.indexCapability().metadataQueryable(),
                dialect + " 的 metadataQueryable 应只对 ClickHouse/TDengine 为 false");
    }

    @Test
    void onlyMysqlEnforcesLimitAtDdlTime() {
        for (var dialect : DynamicDatabase.values()) {
            assertEquals(dialect == DynamicDatabase.MYSQL, dialect.indexCapability().ddlTimeEnforced(),
                    dialect + " 的 ddlTimeEnforced 不符：只有 MySQL 的上限数值被实际部署验证过，其余一律只警告");
        }
    }

    @Test
    void maxIndexKeyBytesIsUnsetForUnsupportedDialects() {
        INDEX_UNSUPPORTED.forEach(d -> assertEquals(0, d.indexCapability().maxIndexKeyBytes()));
        //无固定文档值的方言用 MAX_VALUE 表达「不做长度判定」，不能是 0（0 会让所有列都超限）
        for (var dialect : List.of(DynamicDatabase.H2, DynamicDatabase.SQLITE, DynamicDatabase.DUCKDB, DynamicDatabase.SQL92)) {
            assertEquals(Integer.MAX_VALUE, dialect.indexCapability().maxIndexKeyBytes());
        }
        assertEquals(3072, DynamicDatabase.MYSQL.indexCapability().maxIndexKeyBytes());
        assertEquals(6398, DynamicDatabase.ORACLE.indexCapability().maxIndexKeyBytes());
        assertEquals(1700, DynamicDatabase.SQLSERVER.indexCapability().maxIndexKeyBytes());
        assertEquals(2704, DynamicDatabase.POSTGRESQL.indexCapability().maxIndexKeyBytes());
        assertEquals(4096, DynamicDatabase.DB2.indexCapability().maxIndexKeyBytes());
        assertEquals(4096, DynamicDatabase.DAMENG.indexCapability().maxIndexKeyBytes());
    }

    @Test
    void noteIsAlwaysPresent() {
        for (var dialect : DynamicDatabase.values()) {
            var note = dialect.indexCapability().note();
            assertTrue(note != null && note.length() > 10, dialect + " 缺少能力口径说明，管理员无法判断结论依据");
        }
    }

    // ===================== 索引注释 =====================

    @Test
    void indexCommentRenderedPerDialect() {
        var index = DynamicIndex.of("idx_t_c", false, List.of("c"), "备注");
        assertTrue(DynamicDatabase.MYSQL.createIndexSql("t", index).contains("comment '备注'"),
                "MySQL 无改注释的独立语法，应在建索引时内联");
        assertNull(DynamicDatabase.MYSQL.indexCommentSql("t", index), "MySQL 注释已内联，不应再生成独立语句");
        assertEquals(1, DynamicDatabase.MYSQL.createIndexDdl("t", index).size());

        assertEquals("comment on index \"idx_t_c\" is '备注'", DynamicDatabase.POSTGRESQL.indexCommentSql("t", index));
        assertEquals(2, DynamicDatabase.POSTGRESQL.createIndexDdl("t", index).size());
        for (var dialect : List.of(DynamicDatabase.ORACLE, DynamicDatabase.DAMENG, DynamicDatabase.KINGBASE,
                DynamicDatabase.GAUSS, DynamicDatabase.DB2, DynamicDatabase.DUCKDB)) {
            assertTrue(dialect.indexCommentSql("t", index) != null, dialect + " 应支持独立索引注释语句");
        }
    }

    @Test
    void indexCommentSkippedForDialectsWithoutSyntax() {
        var index = DynamicIndex.of("idx_t_c", false, List.of("c"), "备注");
        for (var dialect : List.of(DynamicDatabase.H2, DynamicDatabase.SQLITE, DynamicDatabase.SQLSERVER,
                DynamicDatabase.SQL92, DynamicDatabase.CLICKHOUSE, DynamicDatabase.TDENGINE)) {
            assertNull(dialect.indexCommentSql("t", index), dialect + " 无原生索引注释语法，应跳过");
        }
    }

    @Test
    void indexWithoutCommentProducesSingleStatement() {
        var index = DynamicIndex.of("idx_t_c", false, List.of("c"));
        assertEquals(1, DynamicDatabase.POSTGRESQL.createIndexDdl("t", index).size(), "无备注时只有建索引语句");
        assertTrue(DynamicDatabase.TDENGINE.createIndexDdl("t", index).isEmpty(), "不支持建索引的方言应返回空清单");
    }

    @Test
    void indexCommentIsTruncatedToDialectSafeLength() {
        var index = DynamicIndex.of("idx_t_c", false, List.of("c"), "  " + "字".repeat(1200) + "  ");
        assertEquals(1000, index.getComment().length(), "索引注释应裁到 1000 字符以覆盖各方言上限");
        assertNull(DynamicIndex.of("idx_t_c", false, List.of("c"), "   ").getComment(), "空白备注视为未声明");
    }

    // ===================== 每字符字节数 =====================

    @Test
    void bytesPerCharMatchesPhysicalStringType() {
        for (var dialect : DynamicDatabase.values()) {
            var expected = switch (dialect) {
                //nvarchar2/nvarchar 固定 UTF-16，BMP 内每字符 2 字节
                case ORACLE, SQLSERVER -> 2;
                //VARCHAR(n) 的 n 按字节计（DB2 默认 CODEUNITS8、达梦默认 LENGTH_IN_CHAR=0）
                case DB2, DAMENG, TDENGINE -> 1;
                //其余按 UTF-8 最长的 4 字节保守估算
                default -> 4;
            };
            assertEquals(expected, dialect.indexCapability().bytesPerChar(), dialect + " 的每字符字节数不符");
        }
    }

    // ===================== 展示名 =====================

    @Test
    void displayNamesAreUniqueAndReadable() {
        var names = new HashSet<String>();
        for (var dialect : DynamicDatabase.values()) {
            var name = dialect.displayName();
            assertFalse(name == null || name.isBlank(), dialect + " 缺少展示名");
            assertTrue(names.add(name), "展示名重复：" + name);
        }
        assertEquals(DynamicDatabase.values().length, names.size());
    }

    // ===================== 大对象判定 =====================

    @ParameterizedTest
    @EnumSource(DynamicDatabase.class)
    void longTextLobVerdictByDialect(DynamicDatabase dialect) {
        var column = DynamicColumn.of("c", DynamicColumnKind.LONG_TEXT);
        if (LONG_TEXT_IS_LOB.contains(dialect)) {
            assertTrue(dialect.isLobColumn(column), dialect + " 的长文本物理类型是大对象");
        } else {
            assertFalse(dialect.isLobColumn(column), dialect + " 的长文本物理类型是普通 text/String，可直接建索引");
        }
    }

    @Test
    void lobListsCoverAllDialectsExactlyOnce() {
        var all = new HashSet<DynamicDatabase>();
        all.addAll(LONG_TEXT_IS_LOB);
        all.addAll(LONG_TEXT_INDEXABLE);
        assertEquals(LONG_TEXT_IS_LOB.size() + LONG_TEXT_INDEXABLE.size(), all.size(), "两张清单有重叠");
        //ClickHouse/TDengine 不支持建索引，其长文本判定不参与任何结论，归入非大对象一侧
        all.addAll(INDEX_UNSUPPORTED);
        assertEquals(DynamicDatabase.values().length, all.size(), "两张清单未覆盖全部方言");
    }

    @ParameterizedTest
    @EnumSource(DynamicDatabase.class)
    void stringOverVarcharLimitDegradesToLongText(DynamicDatabase dialect) {
        //H2 的 varchar 上限是 2048、Oracle/SQLServer 是 4000，5000 在这些方言下已降级为长文本；达梦 8188、DB2 32672 未降级
        var degraded = DynamicColumn.of("c", DynamicColumnKind.STRING).length(5000);
        var expected = switch (dialect) {
            case ORACLE, SQLSERVER, H2 -> true;
            default -> false;
        };
        assertEquals(expected, dialect.isLobColumn(degraded), dialect + " 下 STRING(5000) 的降级判定不符");
    }

    @Test
    void plainVarcharIsNeverLob() {
        for (var dialect : DynamicDatabase.values()) {
            assertFalse(dialect.isLobColumn(DynamicColumn.of("c", DynamicColumnKind.STRING).length(255)));
            assertFalse(dialect.isLobColumn(DynamicColumn.of("c", DynamicColumnKind.STRING)));
        }
    }

    @Test
    void nonStringKindsAreNeverLob() {
        for (var dialect : DynamicDatabase.values()) {
            for (var kind : List.of(DynamicColumnKind.ID, DynamicColumnKind.INT, DynamicColumnKind.DECIMAL,
                    DynamicColumnKind.DATE, DynamicColumnKind.TIME, DynamicColumnKind.DATETIME,
                    DynamicColumnKind.BOOLEAN, DynamicColumnKind.AUTO)) {
                assertFalse(dialect.isLobColumn(DynamicColumn.of("c", kind)), dialect + " 的 " + kind + " 不该判为大对象");
            }
        }
    }

    @Test
    void dbTypeColumnIsNeverLob() {
        //物理类型写死时无法判定，一律放行由调用方确认（与引入 isLobColumn 前的行为一致）
        for (var dialect : DynamicDatabase.values()) {
            assertFalse(dialect.isLobColumn(DynamicColumn.of("c", DynamicColumnKind.LONG_TEXT).dbType("text")));
            assertFalse(dialect.isLobColumn(DynamicColumn.of("c", DynamicColumnKind.STRING).length(99999).dbType("varchar(99999)")));
        }
    }

    /**
     * 防漂移钉子：STRING 列的物理类型与 LONG_TEXT 列相同时，说明它已超长降级，两者的 LOB 判定必须一致；
     * 物理类型不同时说明它还是定长 varchar，绝不是大对象。
     * 只用公开 API 表达「是否降级」，因此 columnType 的降级阈值一旦改动而 isLobColumn 未跟上，本用例立刻失败
     *
     * @param dialect 方言
     */
    @ParameterizedTest
    @EnumSource(DynamicDatabase.class)
    void lobVerdictFollowsPhysicalTypeDegradation(DynamicDatabase dialect) {
        var longText = DynamicColumn.of("c", DynamicColumnKind.LONG_TEXT);
        var longTextType = dialect.columnType(longText);
        for (var length : List.of(1, 2048, 2049, 4000, 4001, 8188, 8189, 16383, 16384, 32672, 65534)) {
            var string = DynamicColumn.of("c", DynamicColumnKind.STRING).length(length);
            var label = dialect + " STRING(" + length + ")";
            if (dialect.columnType(string).equals(longTextType)) {
                assertEquals(dialect.isLobColumn(longText), dialect.isLobColumn(string), label + " 已降级为长文本，LOB 判定应与 LONG_TEXT 一致");
            } else {
                assertFalse(dialect.isLobColumn(string), label + " 物理类型是 " + dialect.columnType(string) + "，不是大对象");
            }
        }
    }
}

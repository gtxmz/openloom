package com.openloom.core.kernel.dynamicTable;

import com.openloom.core.kernel.dynamicTable.IndexKeyRules.IndexVerdict;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.bizData.BizDataService;
import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.kernel.dynamicTable.IndexKeyRules;

/**
 * 索引键长度规则测试。
 *
 * <p>本类的核心职责是钉住两件事：一是 MySQL 的判定结论必须与引入方言能力前的固定 768 字符规则<b>完全等价</b>
 * （MySQL 是唯一 {@code ddlTimeEnforced=true} 的方言，也是当前唯一被实际部署验证过的方言，不允许有任何回归）；
 * 二是其余方言的差异必须是<b>放宽</b>方向或<b>只警告不拦截</b>方向——即历史行为拦下的，新规则要么放行要么给警告，
 * 绝不出现「历史放行、新规则拦截」的格子，那样会让存量配置突然保存不了。</p>
 */
class IndexKeyRulesTest {

    /**
     * 构造字符串列
     *
     * @param length 长度，负数表示不设置（走 columnType 的 255 默认值）
     * @return 列定义
     */
    private static DynamicColumn string(int length) {
        var column = DynamicColumn.of("c", DynamicColumnKind.STRING);
        return length < 0 ? column : column.length(length);
    }

    // ===================== 历史规则（legacy）逐条钉住 =====================

    @Test
    void legacyRejectsLongText() {
        var verdict = IndexKeyRules.legacy(DynamicColumn.of("c", DynamicColumnKind.LONG_TEXT));
        assertFalse(verdict.indexable());
        assertEquals("长文本列建索引需指定前缀长度，暂不支持", verdict.reason());
        assertNull(verdict.warning());
    }

    @Test
    void legacyRejectsStringOver768() {
        var verdict = IndexKeyRules.legacy(string(769));
        assertFalse(verdict.indexable());
        assertEquals("长度769超出单列索引长度上限768个字符", verdict.reason());
    }

    @Test
    void legacyAllowsStringAt768() {
        assertTrue(IndexKeyRules.legacy(string(768)).indexable());
    }

    @Test
    void legacyAllowsStringWithoutLength() {
        assertTrue(IndexKeyRules.legacy(string(-1)).indexable());
    }

    @Test
    void legacyAllowsNonStringKinds() {
        for (var kind : List.of(DynamicColumnKind.ID, DynamicColumnKind.INT, DynamicColumnKind.DECIMAL,
                DynamicColumnKind.DATE, DynamicColumnKind.TIME, DynamicColumnKind.DATETIME,
                DynamicColumnKind.BOOLEAN, DynamicColumnKind.AUTO)) {
            assertTrue(IndexKeyRules.legacy(DynamicColumn.of("c", kind)).indexable(), kind + " 历史上可建索引");
        }
    }

    // ===================== 方言为 null 时回落历史规则 =====================

    @ParameterizedTest
    @MethodSource("sampleColumns")
    void nullDialectIsExactlyLegacy(DynamicColumn column) {
        assertEquals(IndexKeyRules.legacy(column), IndexKeyRules.ofColumn(null, column));
    }

    @ParameterizedTest
    @MethodSource("sampleColumns")
    void nullDialectIndexIsNeverStricterThanLegacy(DynamicColumn column) {
        var verdict = IndexKeyRules.ofIndex(null, List.of(column, string(100)));
        var legacy = IndexKeyRules.legacy(column);
        //无方言信息时不做总长判定，结论只可能来自逐列的历史规则
        assertEquals(legacy.indexable(), verdict.indexable());
        assertEquals(0, verdict.keyBytes());
    }

    /**
     * 样本列（覆盖各语义类型与长度边界）
     *
     * @return 列定义流
     */
    private static Stream<Arguments> sampleColumns() {
        return Stream.of(
                Arguments.of(string(-1)), Arguments.of(string(1)), Arguments.of(string(255)),
                Arguments.of(string(500)), Arguments.of(string(768)), Arguments.of(string(769)),
                Arguments.of(string(1000)), Arguments.of(string(2000)), Arguments.of(string(16383)),
                Arguments.of(string(16384)),
                Arguments.of(DynamicColumn.of("c", DynamicColumnKind.LONG_TEXT)),
                Arguments.of(DynamicColumn.of("c", DynamicColumnKind.ID)),
                Arguments.of(DynamicColumn.of("c", DynamicColumnKind.INT)),
                Arguments.of(DynamicColumn.of("c", DynamicColumnKind.DECIMAL).length(18).scale(2)),
                Arguments.of(DynamicColumn.of("c", DynamicColumnKind.DATE)),
                Arguments.of(DynamicColumn.of("c", DynamicColumnKind.TIME)),
                Arguments.of(DynamicColumn.of("c", DynamicColumnKind.DATETIME)),
                Arguments.of(DynamicColumn.of("c", DynamicColumnKind.BOOLEAN)),
                Arguments.of(DynamicColumn.of("c", DynamicColumnKind.AUTO).dbType("geometry"))
        );
    }

    // ===================== MySQL 零回归 =====================

    /**
     * MySQL 是唯一的 ddlTimeEnforced 方言，其字符串列判定必须与历史 768 字符规则逐值等价：
     * 3072 字节 / 每字符 4 字节 = 768 字符，两套口径的临界点重合
     *
     * @param length 字符串长度
     */
    @ParameterizedTest
    @ValueSource(ints = {1, 100, 255, 500, 767, 768, 769, 1000, 2000, 4000, 16383, 16384, 20000})
    void mysqlStringVerdictMatchesLegacy(int length) {
        var column = string(length);
        assertEquals(IndexKeyRules.legacy(column).indexable(),
                IndexKeyRules.ofColumn(DynamicDatabase.MYSQL, column).indexable(),
                "MySQL 下长度" + length + "的字符串列判定与历史规则不一致");
    }

    @Test
    void mysqlAllowsStringAt768AndRejectsAt769() {
        var allowed = IndexKeyRules.ofColumn(DynamicDatabase.MYSQL, string(768));
        assertTrue(allowed.indexable());
        assertNull(allowed.warning());
        assertEquals(3072, allowed.keyBytes());

        var rejected = IndexKeyRules.ofColumn(DynamicDatabase.MYSQL, string(769));
        assertFalse(rejected.indexable());
        assertNull(rejected.warning(), "MySQL 确信会报错，必须是拦截而不是警告");
        assertTrue(rejected.reason().contains("3072"), rejected.reason());
    }

    @Test
    void mysqlTreatsDefaultStringLengthAs255() {
        //columnType 对未指定长度的 STRING 按 255 处理，估算口径必须一致
        assertEquals(255 * 4, IndexKeyRules.ofColumn(DynamicDatabase.MYSQL, string(-1)).keyBytes());
    }

    // ===================== 各方言 × 各类型的行为差异表 =====================

    /**
     * 改造前后行为差异表的每一格一条断言。
     * 列类型对应 BizDataService.toColumn 的实际产物：TEXT→STRING(≤2000)、CODE→STRING(≤500)、
     * 数组(1000)→STRING(1000)、BILL_NO→STRING(64)、LONG_TEXT→LONG_TEXT
     *
     * @param dialectName     方言名
     * @param kindName        语义类型名
     * @param length          长度，负数表示不设置
     * @param expectIndexable 期望是否可建索引
     * @param expectWarning   期望是否只给警告（可建索引但按保守估算超限）
     */
    @ParameterizedTest
    @CsvSource({
            //TEXT(2000)：MySQL 历史与新规则都拦；Oracle nvarchar2(2000)=4000 字节未超 6398 故放行（历史误拦）；
            //SQLServer/PG 超限但 ddlTimeEnforced=false 只警告；H2/SQLite 无固定上限放行
            "MYSQL, STRING, 2000, false, false",
            "ORACLE, STRING, 2000, true, false",
            "SQLSERVER, STRING, 2000, true, true",
            "POSTGRESQL, STRING, 2000, true, true",
            "H2, STRING, 2000, true, false",
            "SQLITE, STRING, 2000, true, false",
            //TEXT(255)：所有方言都放行，与历史一致
            "MYSQL, STRING, 255, true, false",
            "ORACLE, STRING, 255, true, false",
            "SQLSERVER, STRING, 255, true, false",
            "POSTGRESQL, STRING, 255, true, false",
            "H2, STRING, 255, true, false",
            "SQLITE, STRING, 255, true, false",
            //数组(1000)：MySQL 拦（4000>3072）；Oracle 放行（2000<6398）；SQLServer/PG 警告；H2 未超 varchar 上限放行
            "MYSQL, STRING, 1000, false, false",
            "ORACLE, STRING, 1000, true, false",
            "SQLSERVER, STRING, 1000, true, true",
            "POSTGRESQL, STRING, 1000, true, true",
            "H2, STRING, 1000, true, false",
            "SQLITE, STRING, 1000, true, false",
            //CODE(500)：所有方言都放行，与历史一致
            "MYSQL, STRING, 500, true, false",
            "ORACLE, STRING, 500, true, false",
            "SQLSERVER, STRING, 500, true, false",
            "POSTGRESQL, STRING, 500, true, false",
            "H2, STRING, 500, true, false",
            "SQLITE, STRING, 500, true, false",
            //LONG_TEXT：物理类型为大对象的方言拦；PG 族/SQLite 的长文本就是普通 text 可直接建索引，历史误拦
            "MYSQL, LONG_TEXT, -1, false, false",
            "ORACLE, LONG_TEXT, -1, false, false",
            "SQLSERVER, LONG_TEXT, -1, false, false",
            "H2, LONG_TEXT, -1, false, false",
            "POSTGRESQL, LONG_TEXT, -1, true, false",
            "SQLITE, LONG_TEXT, -1, true, false"
    })
    void perDialectVerdict(String dialectName, String kindName, int length, boolean expectIndexable, boolean expectWarning) {
        var dialect = DynamicDatabase.valueOf(dialectName);
        var column = DynamicColumn.of("c", DynamicColumnKind.valueOf(kindName));
        if (length >= 0) {
            column.length(length);
        }
        var verdict = IndexKeyRules.ofColumn(dialect, column);
        assertEquals(expectIndexable, verdict.indexable(), dialectName + " " + kindName + "(" + length + ") 的可索引结论不符");
        assertEquals(expectWarning, verdict.warning() != null, dialectName + " " + kindName + "(" + length + ") 的警告结论不符");
        assertVerdictConsistent(verdict);
    }

    /**
     * 历史放行、新规则不得拦截：这是「不会因为改造导致存量索引配置突然保存不了」的底线
     *
     * @param dialect 方言
     * @param column  列定义
     */
    @ParameterizedTest
    @MethodSource("legacyAllowedCombinations")
    void neverStricterThanLegacy(DynamicDatabase dialect, DynamicColumn column) {
        assertTrue(IndexKeyRules.legacy(column).indexable(), "用例前提：该列在历史规则下可建索引");
        assertTrue(IndexKeyRules.ofColumn(dialect, column).indexable(),
                dialect.displayName() + " 下 " + column.getKind() + "(" + column.getLength() + ") 被新规则拦下，历史行为是放行的");
    }

    /**
     * 历史规则放行的「方言 × 列」组合
     *
     * @return 参数化用例
     */
    private static Stream<Arguments> legacyAllowedCombinations() {
        var columns = List.of(string(64), string(255), string(500), string(768),
                DynamicColumn.of("c", DynamicColumnKind.ID),
                DynamicColumn.of("c", DynamicColumnKind.INT),
                DynamicColumn.of("c", DynamicColumnKind.DECIMAL).length(18).scale(2),
                DynamicColumn.of("c", DynamicColumnKind.DATE),
                DynamicColumn.of("c", DynamicColumnKind.DATETIME),
                DynamicColumn.of("c", DynamicColumnKind.BOOLEAN));
        return Stream.of(DynamicDatabase.values())
                //不支持通用二级索引语法的方言本来就没有「可建索引」的历史语义，不在本用例范围
                .filter(d -> d.indexCapability().indexSupported())
                .flatMap(d -> columns.stream().map(c -> Arguments.of(d, c)));
    }

    // ===================== 三态互斥 =====================

    /**
     * 判定结论的三态互斥性：被拒必有原因且无警告，带警告必然可建索引且无原因
     *
     * @param dialect 方言
     */
    @ParameterizedTest
    @EnumSource(DynamicDatabase.class)
    void verdictIsAlwaysOneOfThreeStates(DynamicDatabase dialect) {
        for (var length : List.of(-1, 1, 255, 500, 768, 769, 1000, 2000, 4000, 4001, 8188, 16383, 16384, 20000, 65534)) {
            assertVerdictConsistent(IndexKeyRules.ofColumn(dialect, string(length)));
        }
        for (var kind : DynamicColumnKind.values()) {
            assertVerdictConsistent(IndexKeyRules.ofColumn(dialect, DynamicColumn.of("c", kind)));
            assertVerdictConsistent(IndexKeyRules.ofIndex(dialect,
                    List.of(DynamicColumn.of("c", kind), string(100))));
        }
    }

    /**
     * 断言三态互斥
     *
     * @param verdict 判定结论
     */
    private static void assertVerdictConsistent(IndexVerdict verdict) {
        if (!verdict.indexable()) {
            assertNotNull(verdict.reason(), "被拒时必须给出原因");
            assertFalse(verdict.reason().isBlank(), "被拒时原因不能为空串");
            assertNull(verdict.warning(), "被拒时不该再带警告");
        } else if (verdict.warning() != null) {
            assertNull(verdict.reason(), "带警告时不该同时有拒绝原因");
            assertTrue(verdict.keyBytes() > 0, "带警告说明算出了字节数，不该为 0");
        }
    }

    // ===================== ddlTimeEnforced 决定拦截还是警告 =====================

    @Test
    void onlyEnforcingDialectsRejectOnOverLimit() {
        //20000 字符在所有方言都超限（未超 varchar 上限的方言按字节算也超索引键上限）
        var column = string(2000);
        for (var dialect : DynamicDatabase.values()) {
            if (!dialect.indexCapability().indexSupported()) {
                continue;
            }
            var verdict = IndexKeyRules.ofColumn(dialect, column);
            var overLimit = verdict.keyBytes() > dialect.indexCapability().maxIndexKeyBytes();
            if (!overLimit) {
                continue;
            }
            assertEquals(dialect.indexCapability().ddlTimeEnforced(), !verdict.indexable(),
                    dialect.displayName() + " 超限时" + (dialect.indexCapability().ddlTimeEnforced() ? "应拦截" : "应只警告"));
        }
    }

    @Test
    void unsupportedDialectsRejectWithTheirOwnReason() {
        for (var dialect : List.of(DynamicDatabase.CLICKHOUSE, DynamicDatabase.TDENGINE)) {
            var verdict = IndexKeyRules.ofColumn(dialect, string(10));
            assertFalse(verdict.indexable());
            assertEquals("数据库[" + dialect.displayName() + "]不支持通用二级索引语法", verdict.reason());
        }
    }

    // ===================== 组合索引总键长 =====================

    @Test
    void mysqlRejectsCompositeOverTotalLimit() {
        //3 × CODE(300) = 3 × 1200 = 3600 字节 > 3072，单列各自合法但合计超限
        var columns = List.of(string(300), string(300), string(300));
        columns.forEach(c -> assertTrue(IndexKeyRules.ofColumn(DynamicDatabase.MYSQL, c).indexable(), "单列应当合法"));
        var verdict = IndexKeyRules.ofIndex(DynamicDatabase.MYSQL, columns);
        assertFalse(verdict.indexable());
        assertEquals(3600, verdict.keyBytes());
        assertTrue(verdict.reason().contains("合计约3600字节"), verdict.reason());
    }

    @Test
    void oracleAllowsSameCompositeThatMysqlRejects() {
        //同样 3 × CODE(300) 在 Oracle 是 3 × 600 = 1800 字节 < 6398，必须放行
        var verdict = IndexKeyRules.ofIndex(DynamicDatabase.ORACLE, List.of(string(300), string(300), string(300)));
        assertTrue(verdict.indexable());
        assertNull(verdict.warning());
        assertEquals(1800, verdict.keyBytes());
    }

    @Test
    void compositeWarningOnNonEnforcingDialect() {
        //3 × TEXT(2000) 在 PG 是 24000 字节 > 2704，但 PG 的上限数值无法连库确认，只警告
        var verdict = IndexKeyRules.ofIndex(DynamicDatabase.POSTGRESQL, List.of(string(2000), string(2000), string(2000)));
        assertTrue(verdict.indexable());
        assertNotNull(verdict.warning());
        assertEquals(24000, verdict.keyBytes());
    }

    @Test
    void compositeReturnsSingleColumnReasonFirst() {
        //长文本列（单列即被拒）与超长字符串列（合计超限）并存时，交回更具体的单列原因
        var verdict = IndexKeyRules.ofIndex(DynamicDatabase.MYSQL,
                List.of(DynamicColumn.of("c", DynamicColumnKind.LONG_TEXT), string(2000)));
        assertFalse(verdict.indexable());
        assertEquals("长文本列建索引需指定前缀长度，暂不支持", verdict.reason());
    }

    @Test
    void compositeSumsNonStringKinds() {
        var verdict = IndexKeyRules.ofIndex(DynamicDatabase.MYSQL, List.of(
                DynamicColumn.of("id", DynamicColumnKind.ID),
                DynamicColumn.of("n", DynamicColumnKind.INT),
                DynamicColumn.of("d", DynamicColumnKind.DATETIME),
                DynamicColumn.of("b", DynamicColumnKind.BOOLEAN),
                DynamicColumn.of("m", DynamicColumnKind.DECIMAL).length(18).scale(2)));
        assertTrue(verdict.indexable());
        //8 + 4 + 8 + 1 + (18/2+1) = 31
        assertEquals(31, verdict.keyBytes());
    }

    /**
     * 配置期与同步期的合计键长判定必须一致
     * <p>同步期 {@code BizDataService.tableIndexes} 拿得到完整列定义，走 {@link IndexKeyRules#ofIndex}；
     * 配置期 {@code BizDesignService.normalizeIndexes} 只有物理列 DTO 上的字节数估算，走 {@link IndexKeyRules#ofKeyBytes}。
     * 两处一旦各自维护阈值，「索引配置存得下、同步到数据库必然失败」就会重新出现</p>
     */
    @ParameterizedTest
    @EnumSource(DynamicDatabase.class)
    void compositeVerdictMatchesSumOfColumnBytes(DynamicDatabase dialect) {
        var combinations = List.of(
                List.of(string(100)),
                List.of(string(300), string(300), string(300)),
                List.of(string(2000), string(2000), string(2000)),
                List.of(DynamicColumn.of("id", DynamicColumnKind.ID), string(500),
                        DynamicColumn.of("d", DynamicColumnKind.DATETIME)),
                List.of(DynamicColumn.of("m", DynamicColumnKind.DECIMAL).length(38).scale(6), string(1000)),
                List.of(DynamicColumn.of("t", DynamicColumnKind.LONG_TEXT)));
        for (var columns : combinations) {
            var total = 0;
            var allIndexable = true;
            for (var column : columns) {
                var verdict = IndexKeyRules.ofColumn(dialect, column);
                allIndexable &= verdict.indexable();
                total += verdict.keyBytes();
            }
            if (!allIndexable) {
                //有列被单列规则拒掉时两处都交回单列原因，不是本用例要钉的合计口径
                continue;
            }
            assertEquals(IndexKeyRules.ofKeyBytes(dialect, total), IndexKeyRules.ofIndex(dialect, columns),
                    dialect + " 下" + columns.size() + "列组合的合计判定在配置期与同步期不一致");
        }
    }

    @Test
    void dbTypeColumnIsNotJudged() {
        //dbType 写死物理类型时无法估算，沿用历史的放行行为
        var verdict = IndexKeyRules.ofColumn(DynamicDatabase.MYSQL,
                DynamicColumn.of("c", DynamicColumnKind.AUTO).dbType("geometry"));
        assertTrue(verdict.indexable());
        assertNull(verdict.warning());
        assertEquals(0, verdict.keyBytes());
    }
}

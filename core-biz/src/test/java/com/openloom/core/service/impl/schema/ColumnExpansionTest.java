package com.openloom.core.service.impl.schema;

import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 列扩容自动执行判定与加密列容量下界比对口径的防漂移钉子。
 * <p>背景：「同步到数据库」对字符串列容量扩大（如字段开启加密后列长按密文膨胀上界换算）自动执行改型，
 * 缩减与类型变更仍只出 SQL 交人工。本测试钉住 {@link DynamicTableFacade#capacityGrows} 的判定口径：
 * 只认字符串体系（varchar 组内长度增大、长文本对 varchar）且容量方向为扩大，无数据截断风险才放行。</p>
 * <p>另钉住加密列（{@link DynamicColumn#capacityAtLeast()} 标记）的类型比对口径：声明长度为最小容量，
 * 物理容量 ≥ 声明即视为对齐（红点灭、不生成缩列 SQL）；物理 &lt; 声明仍报差异走扩容链路；
 * 未标记的普通列维持严格比长。</p>
 */
class ColumnExpansionTest {

    /**
     * 构造物理列元数据（列名列固定为 c，标度统一不参与字符串判定）
     *
     * @param typeName 物理类型基本名
     * @param size     物理长度，读不到时传 null
     * @return 物理列元数据
     */
    private static DynamicTableFacade.PhysicalColumn physical(String typeName, Integer size) {
        return new DynamicTableFacade.PhysicalColumn("c", typeName, size, null, null);
    }

    /**
     * 构造 DATETIME 族物理列元数据（小数秒精度由类型名括号或 scale 承载）
     *
     * @param typeName 物理类型名
     * @param scale    小数秒精度，读不到时传 null
     * @return 物理列元数据
     */
    private static DynamicTableFacade.PhysicalColumn temporal(String typeName, Integer scale) {
        return new DynamicTableFacade.PhysicalColumn("c", typeName, null, scale, null);
    }

    /**
     * DATETIME 秒级物理列遇到毫秒声明（length=3）→ 报差异且按无损扩宽自动执行
     */
    @Test
    void datetimeMillisGrowIsExpansion() {
        var col = DynamicColumn.of("c", DynamicColumnKind.DATETIME).length(3);
        var problem = DynamicTableFacade.columnTypeProblem(DynamicDatabase.MYSQL, col, temporal("datetime", 0));
        assertNotNull(problem, "秒级列与毫秒声明应报差异");
        assertTrue(problem.actionable());
        assertTrue(DynamicTableFacade.capacityGrows(DynamicDatabase.MYSQL, col, temporal("datetime", 0)),
                "秒 → 毫秒不截断数据，应走自动扩宽");
    }

    /**
     * 物理精度已满足声明（MySQL column_type 带括号）→ 无差异、不扩容
     */
    @Test
    void datetimeMillisAlreadyMatches() {
        var col = DynamicColumn.of("c", DynamicColumnKind.DATETIME).length(3);
        assertNull(DynamicTableFacade.columnTypeProblem(DynamicDatabase.MYSQL, col, temporal("datetime(3)", 3)));
    }

    /**
     * 物理精度高于声明（历史库已是微秒）：不报差异、不缩精度
     */
    @Test
    void datetimeHigherPhysicalPrecisionIsNotShrunk() {
        var col = DynamicColumn.of("c", DynamicColumnKind.DATETIME).length(3);
        assertNull(DynamicTableFacade.columnTypeProblem(DynamicDatabase.MYSQL, col, temporal("datetime", 6)));
        assertFalse(DynamicTableFacade.capacityGrows(DynamicDatabase.MYSQL, col, temporal("datetime", 6)));
    }

    /**
     * 物理为 date 等同族类型：日期时间族内差异不出结论（维持原有口径）
     */
    @Test
    void datePhysicalIsNotCompared() {
        var col = DynamicColumn.of("c", DynamicColumnKind.DATETIME).length(3);
        assertNull(DynamicTableFacade.columnTypeProblem(DynamicDatabase.MYSQL, col, temporal("date", null)));
    }

    /**
     * TOKEN 加密列典型：TEXT(255) 开启加密后声明 varchar(1530)，物理仍是 varchar(255) → 扩容放行
     */
    @Test
    void varcharLengthGrowIsExpansion() {
        var col = DynamicColumn.of("c", DynamicColumnKind.STRING).length(1530);
        assertTrue(DynamicTableFacade.capacityGrows(DynamicDatabase.MYSQL, col, physical("varchar", 255)));
    }

    /**
     * 声明短于物理（如加密关闭回退：1530 → 255）→ 缩减，不自动执行
     */
    @Test
    void varcharLengthShrinkIsNotExpansion() {
        var col = DynamicColumn.of("c", DynamicColumnKind.STRING).length(255);
        assertFalse(DynamicTableFacade.capacityGrows(DynamicDatabase.MYSQL, col, physical("varchar", 1530)));
    }

    /**
     * 声明超方言 varchar 上限降级长文本（H2 上限 2048：TEXT(400) 开 Token 后声明 2400 → clob），
     * 长文本容量必然大于 varchar → 扩容放行
     */
    @Test
    void declaredLobOverPhysicalVarcharIsExpansion() {
        var col = DynamicColumn.of("c", DynamicColumnKind.STRING).length(2400);
        assertTrue(DynamicTableFacade.capacityGrows(DynamicDatabase.H2, col, physical("varchar", 400)));
    }

    /**
     * 声明 varchar、物理已是长文本（超限降级回退）→ 缩减，不自动执行
     */
    @Test
    void declaredVarcharOverPhysicalLobIsNotExpansion() {
        var col = DynamicColumn.of("c", DynamicColumnKind.STRING).length(1530);
        assertFalse(DynamicTableFacade.capacityGrows(DynamicDatabase.H2, col, physical("clob", null)));
    }

    /**
     * 非字符串类型不自动执行：decimal 精度扩大同样顺向，但越过「字符变长」口径一律交人工
     */
    @Test
    void decimalPrecisionGrowIsNotExpansion() {
        var col = DynamicColumn.of("c", DynamicColumnKind.DECIMAL).length(20).scale(2);
        assertFalse(DynamicTableFacade.capacityGrows(DynamicDatabase.MYSQL, col, physical("decimal", 18)));
    }

    /**
     * 物理长度读不到：证明不了扩容，保守交人工
     */
    @Test
    void unknownPhysicalSizeIsNotExpansion() {
        var col = DynamicColumn.of("c", DynamicColumnKind.STRING).length(1530);
        assertFalse(DynamicTableFacade.capacityGrows(DynamicDatabase.MYSQL, col, physical("varchar", null)));
    }

    /**
     * 方言同义组内比对：Oracle nvarchar2(1530) 对物理 varchar2(255) 同样按扩容放行
     */
    @Test
    void oracleSynonymGroupGrowIsExpansion() {
        var col = DynamicColumn.of("c", DynamicColumnKind.STRING).length(1530);
        assertTrue(DynamicTableFacade.capacityGrows(DynamicDatabase.ORACLE, col, physical("varchar2", 255)));
    }

    /**
     * 无法归组的方言私有类型：判定依据不成立，不自动执行
     */
    @Test
    void unknownPhysicalTypeIsNotExpansion() {
        var col = DynamicColumn.of("c", DynamicColumnKind.STRING).length(1530);
        assertFalse(DynamicTableFacade.capacityGrows(DynamicDatabase.MYSQL, col, physical("geography", null)));
    }

    /**
     * 加密列容量下界（capacityAtLeast）：声明 208（明文 32 的 AES 放大上界）对物理 varchar(255)（存量宽列）
     * 与 varchar(208)（按当前声明建列）都视为对齐，无差异
     */
    @Test
    void capacityAtLeastAcceptsLargerOrEqualPhysical() {
        var col = DynamicColumn.of("c", DynamicColumnKind.STRING).length(208).capacityAtLeast();
        assertNull(DynamicTableFacade.columnTypeProblem(DynamicDatabase.MYSQL, col, physical("varchar", 255)),
                "物理容量大于声明上界视为对齐（存量宽列不报差异）");
        assertNull(DynamicTableFacade.columnTypeProblem(DynamicDatabase.MYSQL, col, physical("varchar", 208)));
    }

    /**
     * 加密列容量下界：物理 varchar(32) 容量不足 → 报差异且可自动执行扩容（声明 208 方向为扩大）
     */
    @Test
    void capacityAtLeastReportsInsufficientPhysical() {
        var col = DynamicColumn.of("c", DynamicColumnKind.STRING).length(208).capacityAtLeast();
        var problem = DynamicTableFacade.columnTypeProblem(DynamicDatabase.MYSQL, col, physical("varchar", 32));
        assertNotNull(problem, "物理容量小于加密列声明上界时报差异");
        assertTrue(problem.actionable());
        assertTrue(DynamicTableFacade.capacityGrows(DynamicDatabase.MYSQL, col, physical("varchar", 32)),
                "方向为扩容，应走自动执行链路");
    }

    /**
     * 普通列（无 capacityAtLeast 标记）维持严格比长：声明 208 对物理 255 仍报差异
     */
    @Test
    void plainColumnStillRequiresExactLength() {
        var col = DynamicColumn.of("c", DynamicColumnKind.STRING).length(208);
        assertNotNull(DynamicTableFacade.columnTypeProblem(DynamicDatabase.MYSQL, col, physical("varchar", 255)));
    }
}

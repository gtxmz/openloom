package com.openloom.core.service.impl.schema;

import com.openloom.core.kernel.dynamicTable.DynamicColumn;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import com.openloom.core.service.impl.schema.DynamicTableFacade.ColumnIssue;
import com.openloom.core.service.impl.schema.DynamicTableFacade.PhysicalColumn;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 结构差异的可空性比对口径测试。
 *
 * <p>只做「模型必填 → 物理可空」单向检测：模型非必填但物理 NOT NULL 不提示（避免误删约束），
 * 物理可空性读不到时不出结论（避免误报），方言不支持在线收紧时仍出差异但 SQL 为空。</p>
 */
class ColumnNullableInspectionTest {

    @Test
    void requiredModelColumnAgainstNullablePhysicalReportsMismatch() {
        var issue = DynamicTableFacade.nullableIssueOf(DynamicDatabase.MYSQL, "t_order",
                column().notNull(), new PhysicalColumn("amount", "decimal", 10, 2, true));

        assertNotNull(issue);
        assertEquals(ColumnIssue.Kind.NULLABLE_MISMATCH, issue.kind());
        assertEquals("not null", issue.declared());
        assertEquals("null", issue.actual());
        assertTrue(issue.affectsNeedSync(), "可空性差异计入同步红点");
        assertNotNull(issue.sql(), "支持在线收紧的方言应带可执行 SQL");
    }

    @Test
    void optionalModelColumnAgainstNotNullPhysicalIsIgnored() {
        assertNull(DynamicTableFacade.nullableIssueOf(DynamicDatabase.MYSQL, "t_order",
                column(), new PhysicalColumn("amount", "decimal", 10, 2, false)));
    }

    @Test
    void unknownPhysicalNullableProducesNoConclusion() {
        assertNull(DynamicTableFacade.nullableIssueOf(DynamicDatabase.MYSQL, "t_order",
                column().notNull(), new PhysicalColumn("amount", "decimal", 10, 2, null)));
    }

    @Test
    void unsupportedDialectKeepsIssueWithoutSql() {
        var issue = DynamicTableFacade.nullableIssueOf(DynamicDatabase.SQLITE, "t_order",
                column().notNull(), new PhysicalColumn("amount", "real", null, null, true));

        assertNotNull(issue);
        assertNull(issue.sql(), "SQLite 不支持在线加 NOT NULL");
        assertTrue(issue.messages().stream().anyMatch(m -> m.contains("人工迁移")), "需提示人工迁移");
    }

    private static DynamicColumn column() {
        return DynamicColumn.of("amount", DynamicColumnKind.DECIMAL).length(10).scale(2);
    }
}

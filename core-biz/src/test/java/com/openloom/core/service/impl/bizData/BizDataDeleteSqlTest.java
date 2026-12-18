package com.openloom.core.service.impl.bizData;

import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 业务数据物理删除语句的方言钉子。
 *
 * <p>主数据按主键单条件删；子表行按「主键 + 主表列」双条件删——双条件是越界保护，
 * 少了 {@code master_id} 会把其他主数据的明细一起删掉。两条语句都用 {@code ?} 占位，
 * 标识符按方言引用，否则 Oracle 里 {@code order} 之类的保留字直接报错。</p>
 */
class BizDataDeleteSqlTest {

    /**
     * 主数据删除只有主键一个条件，无 AND 子句
     */
    @Test
    void deleteByIdHasSingleCondition() {
        assertEquals("DELETE FROM `biz_expense_item` WHERE `id` = ?",
                BizDataRowSupport.deleteByIdSql(DynamicDatabase.MYSQL, "biz_expense_item", "id"));
    }

    /**
     * 子表行删除是 id + master_id 双条件，两个占位分别对应行ID与主表ID
     */
    @Test
    void deleteSubRowHasIdAndMasterConditions() {
        assertEquals("DELETE FROM `biz_expense_item` WHERE `id` = ? AND `master_id` = ?",
                BizDataRowSupport.deleteSubRowSql(DynamicDatabase.MYSQL, "biz_expense_item", "id", "master_id"));
    }

    /**
     * Oracle/PostgreSQL 走双引号，表名与两个列名都要加引用
     */
    @Test
    void ansiDialectsQuoteAllIdentifiers() {
        assertEquals("DELETE FROM \"biz_expense_item\" WHERE \"id\" = ?",
                BizDataRowSupport.deleteByIdSql(DynamicDatabase.ORACLE, "biz_expense_item", "id"));
        assertEquals("DELETE FROM \"biz_expense_item\" WHERE \"id\" = ? AND \"master_id\" = ?",
                BizDataRowSupport.deleteSubRowSql(DynamicDatabase.POSTGRESQL, "biz_expense_item", "id", "master_id"));
    }

    /**
     * 保留字列名（order/describe/group）加引用后仍保持原有条件顺序
     */
    @Test
    void reservedColumnNamesAreQuoted() {
        assertEquals("DELETE FROM `order` WHERE `describe` = ?",
                BizDataRowSupport.deleteByIdSql(DynamicDatabase.MYSQL, "order", "describe"));
        assertEquals("DELETE FROM \"order\" WHERE \"describe\" = ? AND \"group\" = ?",
                BizDataRowSupport.deleteSubRowSql(DynamicDatabase.ORACLE, "order", "describe", "group"));
    }
}

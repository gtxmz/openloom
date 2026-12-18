package com.openloom.core.service.impl.configSync;

import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 配置同步清空/批量删除语句的方言钉子。
 *
 * <p>清空语句不能带 WHERE（带条件就成了误删保护的反面）；批量删除的占位符个数必须与传入值个数严格一致，
 * 多一个 {@code ?} 会导致驱动报参数缺失，少一个会静默少删。标识符由方言引用，
 * SQL Server 用方括号、MySQL 用反引号、其余用双引号。</p>
 */
class ConfigSyncDeleteSqlTest {

    /**
     * 清空语句只有表名，绝不带 WHERE 子句
     */
    @Test
    void deleteAllHasNoWhereClause() {
        assertEquals("DELETE FROM `sys_role`", ConfigSyncTargetService.deleteAllSql(DynamicDatabase.MYSQL, "sys_role"));
        assertEquals("DELETE FROM \"sys_role\"",
                ConfigSyncTargetService.deleteAllSql(DynamicDatabase.ORACLE, "sys_role"));
    }

    /**
     * IN 占位符数量 == 入参个数，逗号之间无空格
     */
    @Test
    void deleteInPlaceholderCountMatchesValues() {
        assertEquals("DELETE FROM `sys_role` WHERE `id` IN (?,?,?)",
                ConfigSyncTargetService.deleteInSql(DynamicDatabase.MYSQL, "sys_role", "id", 3));
    }

    /**
     * 单个值的退化形态仍带括号，不会是裸等号
     */
    @Test
    void deleteInSingleValueKeepsParentheses() {
        assertEquals("DELETE FROM `sys_role` WHERE `id` IN (?)",
                ConfigSyncTargetService.deleteInSql(DynamicDatabase.MYSQL, "sys_role", "id", 1));
    }

    /**
     * 三种引用风格：MySQL 反引号、SQL Server 方括号、Oracle 双引号
     */
    @Test
    void deleteInQuotesPerDialect() {
        assertEquals("DELETE FROM `sys_role` WHERE `id` IN (?,?)",
                ConfigSyncTargetService.deleteInSql(DynamicDatabase.MYSQL, "sys_role", "id", 2));
        assertEquals("DELETE FROM [sys_role] WHERE [id] IN (?,?)",
                ConfigSyncTargetService.deleteInSql(DynamicDatabase.SQLSERVER, "sys_role", "id", 2));
        assertEquals("DELETE FROM \"sys_role\" WHERE \"id\" IN (?,?,?,?)",
                ConfigSyncTargetService.deleteInSql(DynamicDatabase.ORACLE, "sys_role", "id", 4));
    }

    /**
     * 保留字表名/列名仍要加引用；清空语句同样处理
     */
    @Test
    void reservedWordsAreQuoted() {
        assertEquals("DELETE FROM `order`", ConfigSyncTargetService.deleteAllSql(DynamicDatabase.MYSQL, "order"));
        assertEquals("DELETE FROM `order` WHERE `describe` IN (?,?)",
                ConfigSyncTargetService.deleteInSql(DynamicDatabase.MYSQL, "order", "describe", 2));
        assertEquals("DELETE FROM \"order\" WHERE \"describe\" IN (?)",
                ConfigSyncTargetService.deleteInSql(DynamicDatabase.ORACLE, "order", "describe", 1));
    }
}

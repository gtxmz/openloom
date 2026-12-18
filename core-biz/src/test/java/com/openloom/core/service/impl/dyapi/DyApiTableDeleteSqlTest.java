package com.openloom.core.service.impl.dyapi;

import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 表绑定接口物理删除语句的方言钉子。
 *
 * <p>该语句由执行器的参数化执行通道消费：值走 {@code {0}}/{@code {1}} 占位，标识符必须由方言自行加引用，
 * 否则 Oracle/达梦会把未加引号的名字转大写导致表或列不存在。语句为小写 {@code delete from} 形态，
 * 租户列只在租户模型上存在时才追加 {@code and} 条件——多拼或漏拼都会删错行。</p>
 */
class DyApiTableDeleteSqlTest {

    /**
     * 无租户列时只有主键条件，且值是 {0} 占位
     */
    @Test
    void noTenantOnlyIdCondition() {
        assertEquals("delete from `biz_order` where `id` = {0}",
                DyApiTableExecutor.deleteSql(DynamicDatabase.MYSQL, "biz_order", "id", null));
        assertEquals("delete from \"biz_order\" where \"id\" = {0}",
                DyApiTableExecutor.deleteSql(DynamicDatabase.ORACLE, "biz_order", "id", null));
    }

    /**
     * 有租户列时以 and 追加第二个条件，占位顺延为 {1}
     */
    @Test
    void tenantColumnAppendsAndCondition() {
        assertEquals("delete from `biz_order` where `id` = {0} and `comp_id` = {1}",
                DyApiTableExecutor.deleteSql(DynamicDatabase.MYSQL, "biz_order", "id", "comp_id"));
    }

    /**
     * MySQL 用反引号；Oracle 与 PostgreSQL 用双引号，两段标识符都要加引用
     */
    @Test
    void mysqlAndAnsiDialectsQuoteDifferently() {
        assertEquals("delete from `biz_order` where `id` = {0} and `comp_id` = {1}",
                DyApiTableExecutor.deleteSql(DynamicDatabase.MYSQL, "biz_order", "id", "comp_id"));
        assertEquals("delete from \"biz_order\" where \"id\" = {0} and \"comp_id\" = {1}",
                DyApiTableExecutor.deleteSql(DynamicDatabase.ORACLE, "biz_order", "id", "comp_id"));
        assertEquals("delete from \"biz_order\" where \"id\" = {0} and \"comp_id\" = {1}",
                DyApiTableExecutor.deleteSql(DynamicDatabase.POSTGRESQL, "biz_order", "id", "comp_id"));
    }

    /**
     * 保留字表名/列名必须靠引用才能落地，不加引用在 MySQL/Oracle 上都是语法错误
     */
    @Test
    void reservedWordsAreQuoted() {
        assertEquals("delete from `order` where `describe` = {0}",
                DyApiTableExecutor.deleteSql(DynamicDatabase.MYSQL, "order", "describe", null));
        assertEquals("delete from \"order\" where \"describe\" = {0} and \"group\" = {1}",
                DyApiTableExecutor.deleteSql(DynamicDatabase.ORACLE, "order", "describe", "group"));
    }
}

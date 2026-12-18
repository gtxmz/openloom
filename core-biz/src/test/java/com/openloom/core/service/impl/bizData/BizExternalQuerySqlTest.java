package com.openloom.core.service.impl.bizData;

import com.openloom.common.exception.ArgumentException;
import com.openloom.core.domain.bizData.BizDataOrder;
import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 外部只读模型 SQL 片段的精确文本测试（不连库）。
 *
 * <p>覆盖范围说明：{@code where(...)} 与对象名限定依赖注入的 {@code IBizExtSourceService}/
 * {@code IDynamicDataSourceService}，无 Solon 容器时无法进入；本测试覆盖不依赖注入的包级静态方法
 * {@code selectList}/{@code keyProjection}/{@code orderBy}（分页包装见 {@code BizExternalQueryHelperPagingTest}）。
 * 断言口径：列名一律先过标识符白名单再按方言引用，结果行键（字段键）与物理列名分属两侧。</p>
 */
class BizExternalQuerySqlTest {

    /**
     * MySQL 投影：物理列 AS 字段键，反引号引用保留字列名
     */
    @Test
    void mysqlSelectListQuotesPhysicalColumnsAndKeys() {
        var context = context(DynamicDatabase.MYSQL);

        assertEquals("`id` as `id`, `order_no` as `orderNo`, `describe` as `name`",
                BizExternalQueryHelper.selectList(context));
    }

    /**
     * PostgreSQL 投影：双引号引用
     */
    @Test
    void postgresSelectListQuotesByDoubleQuote() {
        var context = context(DynamicDatabase.POSTGRESQL);

        assertEquals("\"id\" as \"id\", \"order_no\" as \"orderNo\", \"describe\" as \"name\"",
                BizExternalQueryHelper.selectList(context));
    }

    /**
     * 外层投影（Oracle rownum 分页用）：只输出字段键
     */
    @Test
    void keyProjectionListsQuotedFieldKeys() {
        assertEquals("`id`, `orderNo`, `name`",
                BizExternalQueryHelper.keyProjection(context(DynamicDatabase.MYSQL)));
        assertEquals("[id], [orderNo], [name]",
                BizExternalQueryHelper.keyProjection(context(DynamicDatabase.SQLSERVER)));
    }

    /**
     * 未指定排序：恒按主键升序，保证分页稳定
     */
    @Test
    void orderByFallsBackToPrimaryKeyAscending() {
        assertEquals(" order by `id` asc", BizExternalQueryHelper.orderBy(context(DynamicDatabase.MYSQL), null));
        assertEquals(" order by `id` asc",
                BizExternalQueryHelper.orderBy(context(DynamicDatabase.MYSQL), List.of()));
        assertEquals(" order by \"id\" asc",
                BizExternalQueryHelper.orderBy(context(DynamicDatabase.POSTGRESQL), null));
    }

    /**
     * 指定排序：按请求顺序拼接，方向仅 asc/desc（大小写不敏感）
     */
    @Test
    void orderByFollowsRequestedFieldsAndDirections() {
        var orders = List.of(order("orderNo", "DESC"), order("name", "asc"));

        assertEquals(" order by `order_no` desc, `describe` asc",
                BizExternalQueryHelper.orderBy(context(DynamicDatabase.MYSQL), orders));
        assertEquals(" order by \"order_no\" desc, \"describe\" asc",
                BizExternalQueryHelper.orderBy(context(DynamicDatabase.POSTGRESQL), orders));
        assertEquals(" order by [order_no] desc, [describe] asc",
                BizExternalQueryHelper.orderBy(context(DynamicDatabase.SQLSERVER), orders));
    }

    /**
     * 排序字段未映射：拒绝并列出可用字段键
     */
    @Test
    void orderByRejectsUnmappedField() {
        var context = context(DynamicDatabase.MYSQL);
        var e = assertThrows(ArgumentException.class,
                () -> BizExternalQueryHelper.orderBy(context, List.of(order("missing", "asc"))));

        assertEquals("外部只读模型不支持按字段[missing]排序（未映射外部列），可用字段：id、orderNo、name",
                e.getMessage());
    }

    /**
     * 构造取数上下文：仅填投影所需字段（模型/外部源/连接池在静态片段中不被读取）
     *
     * @param dialect 方言
     * @return 取数上下文
     */
    private static BizExternalQueryHelper.ExtContext context(DynamicDatabase dialect) {
        var columns = new LinkedHashMap<String, BizExternalQueryHelper.FieldColumn>();
        columns.put("id", new BizExternalQueryHelper.FieldColumn("id", "id", "主键", "ID", null));
        columns.put("orderNo", new BizExternalQueryHelper.FieldColumn("orderNo", "order_no", "订单号", "TEXT", null));
        columns.put("name", new BizExternalQueryHelper.FieldColumn("name", "describe", "名称", "TEXT", null));
        return new BizExternalQueryHelper.ExtContext(null, null, dialect, null,
                dialect.quote("t_ext"), columns);
    }

    /**
     * 排序条件
     *
     * @param field 字段键
     * @param dir   方向
     * @return 排序条件
     */
    private static BizDataOrder order(String field, String dir) {
        var order = new BizDataOrder();
        order.setField(field);
        order.setDir(dir);
        return order;
    }
}

package com.openloom.core.service.impl.bizData;

import com.openloom.core.kernel.dynamicTable.DynamicDatabase;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 外部只读模型分页 SQL 的形态与参数顺序测试（不连库）。
 *
 * <p>分页是唯一按方言分三档生成的子句：Oracle/达梦走 rownum 双层包装（11g 没有
 * {@code offset ... fetch next}），SQL Server/DB2/SQL92 走 {@code offset fetch}，其余走 limit/offset。
 * 参数顺序错位不会报语法错，只会静默返回错误的页数据，因此必须按方言逐一钉死。</p>
 */
class BizExternalQueryHelperPagingTest {

    /**
     * 不含分页子句的完整查询（已排序）
     */
    private static final String CORE = "select \"id\" from \"t\" order by \"id\" asc";

    /**
     * Oracle/达梦外层投影（按内层输出列名取）
     */
    private static final String PROJECTION = "\"id\", \"name\"";

    @ParameterizedTest
    @EnumSource(DynamicDatabase.class)
    void pagingShapeAndParamOrderMatchDialect(DynamicDatabase dialect) {
        var sql = BizExternalQueryHelper.pagedSql(dialect, CORE, PROJECTION);
        var params = new ArrayList<>();
        BizExternalQueryHelper.appendPagingParams(dialect, params, 20L, 10);
        switch (dialect) {
            case ORACLE, DAMENG -> {
                //rownum 分页：上限与下界必须分属两层（同层 where 不能与 rownum 别名共存），且外层按传入投影取列
                assertTrue(sql.startsWith("select " + PROJECTION + " from ("), dialect + " 外层投影缺失：" + sql);
                assertTrue(sql.contains(CORE), dialect + " 内层查询缺失：" + sql);
                assertTrue(sql.contains("rownum t_rn"), dialect + " 未使用 rownum：" + sql);
                assertTrue(sql.endsWith("where t_rn > ?"), dialect + " rownum 下界缺失：" + sql);
                assertFalse(sql.contains("fetch next"), dialect + " 11g 不支持 fetch next：" + sql);
                assertEquals(List.of(30L, 20L), params, dialect + " 参数应先上限(offset+limit)再下界(offset)");
            }
            case SQLSERVER, DB2, SQL92 -> {
                assertEquals(CORE + " offset ? rows fetch next ? rows only", sql, dialect + " 分页子句不符");
                assertEquals(List.of(20L, 10L), params, dialect + " 参数应先 offset 后 limit");
            }
            default -> {
                assertEquals(CORE + " limit ? offset ?", sql, dialect + " 分页子句不符");
                assertEquals(List.of(10L, 20L), params, dialect + " 参数应先 limit 后 offset");
            }
        }
    }
}

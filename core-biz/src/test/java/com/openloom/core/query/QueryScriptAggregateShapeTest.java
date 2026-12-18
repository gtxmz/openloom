package com.openloom.core.query;

import com.openloom.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.openloom.core.domain.bizQuery.BizQueryConstants.ERR_QUERY_DENIED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 聚合脚本返回值校验钉子（R6）：聚合脚本必须交出「不含 rows/data 的 Map」，
 * 分页形态或非 Map 一律 609 显式失败，绝不把分页结果当聚合指标透给前端。
 * <p>纯逻辑用例，不启动 Solon 容器。</p>
 */
class QueryScriptAggregateShapeTest {
    @Test
    void aggregateMapIsAccepted() {
        var ret = new LinkedHashMap<String, Object>();
        ret.put("count", 12L);
        ret.put("amount", 88.5);
        var aggregate = QueryScriptExecutor.requireAggregate(ret);
        assertEquals(12L, aggregate.get("count"));
        assertEquals(88.5, aggregate.get("amount"));
    }

    @Test
    void rowsShapeIsRejected() {
        var ret = new LinkedHashMap<String, Object>();
        ret.put("rows", List.of());
        ret.put("total", 0);
        var ex = assertThrows(BusinessException.class, () -> QueryScriptExecutor.requireAggregate(ret));
        assertEquals(ERR_QUERY_DENIED, ex.getCode());
        assertTrue(ex.getMsg().contains("聚合 Map"), "拒绝原因必须可读：" + ex.getMsg());
    }

    @Test
    void dataShapeIsRejected() {
        var ret = new LinkedHashMap<String, Object>();
        ret.put("data", List.of(Map.of("id", 1L)));
        assertThrows(BusinessException.class, () -> QueryScriptExecutor.requireAggregate(ret));
    }

    @Test
    void nonMapIsRejected() {
        var ex = assertThrows(BusinessException.class, () -> QueryScriptExecutor.requireAggregate(List.of(1, 2)));
        assertEquals(ERR_QUERY_DENIED, ex.getCode());
    }

    @Test
    void nullIsRejected() {
        assertThrows(BusinessException.class, () -> QueryScriptExecutor.requireAggregate(null));
    }

    @Test
    void extractAggregateReturnsNullForNonAggregateShape() {
        assertNull(QueryScriptExecutor.extractAggregate("count"));
        assertNull(QueryScriptExecutor.extractAggregate(Map.of("rows", List.of())));
        assertNotNull(QueryScriptExecutor.extractAggregate(Map.of("count", 1)));
    }
}

package com.openloom.core.service.impl.bizQuery;

import com.openloom.core.domain.bizData.BizDataFilter;
import com.openloom.core.domain.bizData.BizDataFilterOp;
import com.openloom.core.domain.bizData.BizDataPageQuery;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.bizQuery.BizQueryService;

/**
 * 平台注入条件逐行校验钉子（R8）：脚本/钩子结果回到平台后必须按注入条件再过滤一次，
 * 数值按 BigDecimal 比较、集合/数组按包含判定、like 忽略大小写、空值用 isNull/isNotNull。
 * <p>纯逻辑用例，不启动 Solon 容器。</p>
 */
class BizQueryServiceInjectedFiltersTest {
    /**
     * 构造筛选条件
     *
     * @param field  字段键
     * @param op     算子
     * @param value  条件值
     * @param value2 between 的第二个值
     * @return 筛选条件
     */
    private static BizDataFilter filter(String field, String op, Object value, Object value2) {
        var filter = new BizDataFilter();
        filter.setField(field);
        filter.setOp(BizDataFilterOp.valueOf(op));
        filter.setValue(value);
        filter.setValue2(value2);
        return filter;
    }

    /**
     * 构造数据行
     *
     * @param key   字段键
     * @param value 字段值
     * @return 数据行
     */
    private static Map<String, Object> row(String key, Object value) {
        var row = new LinkedHashMap<String, Object>();
        row.put(key, value);
        return row;
    }

    @Test
    void numericEqualsUsesBigDecimalComparison() {
        //库内返回的数值类型不统一（Integer/Long/BigDecimal/字符串），等值必须按数值口径比较
        assertTrue(BizQueryService.matchesInjectedFilters(row("amount", 100),
                List.of(filter("amount", "eq", new BigDecimal("100.00"), null))));
        assertTrue(BizQueryService.matchesInjectedFilters(row("amount", 100L),
                List.of(filter("amount", "eq", "100", null))));
        assertFalse(BizQueryService.matchesInjectedFilters(row("amount", 101),
                List.of(filter("amount", "eq", 100, null))));
    }

    @Test
    void numericRangeComparesByValueNotText() {
        //字符串比较会把 "9" 排在 "10" 之后，这里钉住按数值比较
        var geTen = filter("amount", "ge", 10, null);
        assertFalse(BizQueryService.matchesInjectedFilters(row("amount", 9.5), List.of(geTen)));
        assertTrue(BizQueryService.matchesInjectedFilters(row("amount", 10), List.of(geTen)));
        assertTrue(BizQueryService.matchesInjectedFilters(row("amount", "12"), List.of(geTen)));
    }

    @Test
    void stringEqualsIsExactMatch() {
        assertTrue(BizQueryService.matchesInjectedFilters(row("status", "open"),
                List.of(filter("status", "eq", "open", null))));
        assertFalse(BizQueryService.matchesInjectedFilters(row("status", "OPEN"),
                List.of(filter("status", "eq", "open", null))));
    }

    @Test
    void likeIgnoresCaseAndWildcards() {
        assertTrue(BizQueryService.matchesInjectedFilters(row("name", "华东仓库"),
                List.of(filter("name", "like", "华东", null))));
        assertTrue(BizQueryService.matchesInjectedFilters(row("code", "ABC-01"),
                List.of(filter("code", "like", "%abc%", null))));
        assertFalse(BizQueryService.matchesInjectedFilters(row("code", "XYZ"),
                List.of(filter("code", "like", "%abc%", null))));
    }

    @Test
    void inMatchesAnyCandidateValue() {
        var in = filter("status", "in", List.of("open", "doing"), null);
        assertTrue(BizQueryService.matchesInjectedFilters(row("status", "doing"), List.of(in)));
        assertFalse(BizQueryService.matchesInjectedFilters(row("status", "closed"), List.of(in)));
        //逗号串条件值等价于多值
        assertTrue(BizQueryService.matchesInjectedFilters(row("status", "closed"),
                List.of(filter("status", "in", "open,closed", null))));
    }

    @Test
    void notInRejectsListedValues() {
        var notIn = filter("status", "notIn", List.of("deleted"), null);
        assertTrue(BizQueryService.matchesInjectedFilters(row("status", "open"), List.of(notIn)));
        assertFalse(BizQueryService.matchesInjectedFilters(row("status", "deleted"), List.of(notIn)));
    }

    @Test
    void betweenIsInclusiveOnBothEnds() {
        var between = filter("amount", "between", 10, 20);
        assertTrue(BizQueryService.matchesInjectedFilters(row("amount", 10), List.of(between)));
        assertTrue(BizQueryService.matchesInjectedFilters(row("amount", 20), List.of(between)));
        assertFalse(BizQueryService.matchesInjectedFilters(row("amount", 21), List.of(between)));
        assertFalse(BizQueryService.matchesInjectedFilters(row("amount", 9), List.of(between)));
    }

    @Test
    void betweenAcceptsTwoElementCollection() {
        var between = filter("amount", "between", List.of(10, 20), null);
        assertTrue(BizQueryService.matchesInjectedFilters(row("amount", 15), List.of(between)));
    }

    @Test
    void nullSemanticsFollowIsNullOperators() {
        assertTrue(BizQueryService.matchesInjectedFilters(row("ownerId", null),
                List.of(filter("ownerId", "isNull", null, null))));
        assertFalse(BizQueryService.matchesInjectedFilters(row("ownerId", 1L),
                List.of(filter("ownerId", "isNull", null, null))));
        assertTrue(BizQueryService.matchesInjectedFilters(row("ownerId", 1L),
                List.of(filter("ownerId", "isNotNull", null, null))));
        //缺失列按 null 处理，isNotNull 不命中
        assertFalse(BizQueryService.matchesInjectedFilters(new LinkedHashMap<>(), List.of(filter("ownerId", "isNotNull", null, null))));
        //range/like 遇到空值一律不命中，避免空值被放行
        assertFalse(BizQueryService.matchesInjectedFilters(row("amount", null),
                List.of(filter("amount", "ge", 0, null))));
        assertFalse(BizQueryService.matchesInjectedFilters(row("amount", null),
                List.of(filter("amount", "like", "1", null))));
    }

    @Test
    void collectionAndArrayFieldsMatchByContainment() {
        assertTrue(BizQueryService.matchesInjectedFilters(row("tags", List.of("a", "b")),
                List.of(filter("tags", "eq", "b", null))));
        assertTrue(BizQueryService.matchesInjectedFilters(row("tags", new Object[]{"a", "b"}),
                List.of(filter("tags", "in", List.of("b", "c"), null))));
        assertFalse(BizQueryService.matchesInjectedFilters(row("tags", List.of("a")),
                List.of(filter("tags", "eq", "b", null))));
    }

    @Test
    void multipleFiltersMustAllMatch() {
        var row = new LinkedHashMap<String, Object>();
        row.put("status", "open");
        row.put("amount", 50);
        assertTrue(BizQueryService.matchesInjectedFilters(row,
                List.of(filter("status", "eq", "open", null), filter("amount", "lt", 100, null))));
        assertFalse(BizQueryService.matchesInjectedFilters(row,
                List.of(filter("status", "eq", "open", null), filter("amount", "gt", 100, null))));
    }

    @Test
    void unsupportedOperatorsFailClosed() {
        //fset/jset 未纳入逐行校验：宁可少展示也不放行
        assertFalse(BizQueryService.matchesInjectedFilters(row("tags", List.of("a")),
                List.of(filter("tags", "fset", "a", null))));
    }

    @Test
    void hookOverridesIgnoresUnknownKeysAndClampsPaging() {
        var source = new BizDataPageQuery();
        source.setModelId(1L);
        source.setPageNum(1);
        source.setPageSize(20);
        source.setParams(new LinkedHashMap<>(Map.of("keyword", "old")));

        var overrides = new LinkedHashMap<String, Object>();
        overrides.put("pageNum", "3");
        overrides.put("pageSize", 10_000);
        overrides.put("unknown", "ignored");
        overrides.put("keyword", "new");
        var effective = BizQueryService.hookOverrides(source, overrides);

        assertEquals(3, effective.getPageNum());
        assertEquals(BizQueryService.HOOK_MAX_PAGE_SIZE, effective.getPageSize());
        assertEquals("new", effective.getParams().get("keyword"));
        assertFalse(effective.getParams().containsKey("unknown"));
        //原请求对象不被修改
        assertEquals(1, source.getPageNum());
        assertEquals(20, source.getPageSize());
        assertEquals("old", source.getParams().get("keyword"));
    }

    @Test
    void hookQueryKeyWhitelistIsMinimal() {
        //钩子只能改这 6 个查询上下文键，新增允许键必须先评审越权面
        assertEquals(Set.of("filters", "orders", "keyword", "pageNum", "pageSize", "params"),
                BizQueryService.HOOK_QUERY_KEYS);
    }

    @Test
    void hookOverridesKeepsQueryWhenResultEmpty() {
        var source = new BizDataPageQuery();
        source.setModelId(1L);
        source.setPageNum(2);
        source.setPageSize(30);
        var effective = BizQueryService.hookOverrides(source, Map.of());
        assertEquals(2, effective.getPageNum());
        assertEquals(30, effective.getPageSize());
        assertNull(effective.getFilters());
    }

    @Test
    void mergeInjectedFiltersOverridesSameField() {
        //与前端 mergeRequestFilters 同口径：同字段注入覆盖、不同字段追加（同字段 AND 两个条件会恒空）
        var source = new BizDataPageQuery();
        source.setModelId(1L);
        source.setFilters(new ArrayList<>(List.of(
                filter("status", "eq", "draft", null), filter("amount", "ge", 10, null))));
        source.setInjectedFilters(List.of(filter("status", "eq", "open", null)));

        var merged = BizQueryService.mergeInjectedFilters(source);
        var filters = merged.getFilters();

        assertEquals(2, filters.size());
        assertEquals("amount", filters.get(0).getField());
        assertEquals("status", filters.get(1).getField());
        assertEquals("open", filters.get(1).getValue());
        //原请求对象不被修改
        assertEquals(2, source.getFilters().size());
        assertEquals("draft", source.getFilters().get(0).getValue());
    }

    @Test
    void mergeInjectedFiltersReturnsSameQueryWhenNoInjection() {
        var source = new BizDataPageQuery();
        source.setModelId(1L);
        source.setFilters(List.of(filter("status", "eq", "draft", null)));
        assertTrue(source == BizQueryService.mergeInjectedFilters(source));
    }
}

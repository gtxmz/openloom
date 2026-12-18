package com.openloom.core.service.impl.flow;

import com.openloom.common.exception.ArgumentException;
import com.openloom.core.domain.bizDesign.FlowTitleRule;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.bizData.BizDataService;

/**
 * 流程标题规则拼接的纯函数测试。
 *
 * <p>流程标题在发起时冻结，拼错即固化到实例上，规则段语义必须在不连库的情况下被钉死；
 * 数据库那一侧（工作流配置读取、模块名缓存）只是取数，语义全在 {@link BizDataService#joinFlowTitleRule}。</p>
 */
class FlowTitleRuleTest {

    @Test
    void allSegmentTypesAreJoined() {
        //分隔符由用户拖固定文本段表达，段间直接相连
        var rules = List.of(rule("text", "CG-"), rule("date", "yyyyMMdd"), rule("text", "-"),
                rule("moduleName", null), rule("text", "-"), rule("businessName", null),
                rule("text", "-"), rule("submitter", null));
        var today = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        assertEquals("CG-" + today + "-销售-客户管理-张三",
                BizDataService.joinFlowTitleRule(rules, "销售", "客户管理", "张三"));
    }

    @Test
    void missingContextSegmentsAreSkipped() {
        //上下文取值缺失（模块被删、匿名发起等）时跳过该段，不产生 null 文本
        var rules = List.of(rule("moduleName", null), rule("text", "-"), rule("submitter", null));
        assertEquals("-", BizDataService.joinFlowTitleRule(rules, null, "客户管理", null));
    }

    @Test
    void allEmptyContextYieldsEmptyTitle() {
        //全部片段无值：返回空串，由调用方决定回退默认拼接
        var rules = List.of(rule("moduleName", null), rule("submitter", null));
        assertEquals("", BizDataService.joinFlowTitleRule(rules, null, null, null));
    }

    @Test
    void emptyRulesYieldEmptyTitle() {
        assertEquals("", BizDataService.joinFlowTitleRule(List.of(), "销售", "客户管理", "张三"));
    }

    @Test
    void nullContentTextSegmentIsTreatedAsEmpty() {
        assertEquals("A", BizDataService.joinFlowTitleRule(List.of(rule("text", null), rule("text", "A")), null, null, null));
    }

    @Test
    void nullDateFormatDefaultsToYyyyMMdd() {
        var rules = List.of(rule("date", null));
        var today = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        assertEquals(today, BizDataService.joinFlowTitleRule(rules, null, null, null));
    }

    @Test
    void illegalDateFormatIsRejected() {
        var rules = List.of(rule("date", "yyyyJ"));
        var e = assertThrows(ArgumentException.class,
                () -> BizDataService.joinFlowTitleRule(rules, null, null, null));
        assertTrue(e.getMessage().contains("流程标题规则日期格式不合法"));
    }

    @Test
    void unknownSegmentTypeIsRejected() {
        //serial 是单据号专属片段，流程标题规则不支持
        var rules = List.of(rule("serial", null));
        var e = assertThrows(ArgumentException.class,
                () -> BizDataService.joinFlowTitleRule(rules, null, null, null));
        assertTrue(e.getMessage().contains("流程标题规则类型不合法"));
    }

    private static FlowTitleRule rule(String type, String value) {
        var r = new FlowTitleRule();
        r.setType(type);
        if ("text".equals(type)) {
            r.setContent(value);
        } else if ("date".equals(type)) {
            r.setFormat(value);
        }
        return r;
    }
}

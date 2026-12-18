package com.openloom.core.domain.flow.definition;

import com.openloom.core.domain.flow.definition.FlowRefScanner.FlowRefSignals;
import com.openloom.core.domain.flow.definition.FlowRefScanner.RefSource;
import com.openloom.core.service.impl.flow.FlowNodeHandler;
import com.openloom.core.service.impl.flow.FlowNodeRegistry;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 工作流引用信号扫描器测试。
 *
 * <p>重点钉住三件容易写错的事：</p>
 * <ol>
 * <li><b>四个此前完全漏掉的引用源</b>（发起表单字段、审批表单字段、字段权限规则、子流程参数映射）必须被扫到——
 * 漏掉任何一个，「删字段前查引用」都会漏报，而漏报的直接后果是管理员误删流程正在用的字段；</li>
 * <li><b>条件项的 value 只有在 valueType=FIELD 时才是字段名</b>。把它一律当字段名收集，
 * 「金额 &gt; 1000」里的 1000、「状态 = PAID」里的 PAID 都会变成信号，引用查询会被常量淹掉；</li>
 * <li><b>信号必须带来源，节点名必须按来源分别记</b>。同一个字段名常同时出现在多个节点的不同位置，
 * 若把所有来源压成一个「值 → 首次出现节点」的映射，引用明细会指向一个根本没这么用它的节点，
 * 管理员照着改就会改错地方——这比不报还糟。</li>
 * </ol>
 */
class FlowRefScannerTest {

    /**
     * 引用提供者表：扫描器只做遍历，能力来自内置节点处理器（新增承载引用的节点无需改扫描器）
     */
    private static final Map<String, FlowNodeHandler> PROVIDERS = FlowNodeRegistry.builtinOnly().handlers();

    /**
     * 覆盖全部引用源的一份定义（含刻意不该被收集的干扰项）
     * <p>amount 被刻意安排成同时出现在三个节点、三种来源里，用于钉住「按来源分别记节点名」</p>
     */
    private static final String FULL_DEFINITION = """
            {"nodes":[
              {"id":"n1","type":"start","name":"发起","properties":{"formFields":["amount","qty"],"initiatorScope":["role1"]}},
              {"id":"n2","type":"manual","name":"部门审批","properties":{
                "assigneeType":"model","modelFieldId":"2001","approvalMode":"or","permissions":["reject","transfer"],
                "formFields":["remark"],
                "fieldPerm":{"mode":"READONLY","rules":[
                  {"fieldKey":"amount","perm":"EDITABLE"},
                  {"fieldKey":"sub_detail","perm":"EDITABLE","when":{
                    "logic":"AND",
                    "items":[
                      {"fieldKey":"total","operator":"gt","valueType":"FIELD","value":"amount"},
                      {"fieldKey":"state","operator":"eq","value":"PAID"},
                      {"fieldKey":"level","operator":"ge","valueType":"CONST","value":3}
                    ],
                    "groups":[{"logic":"OR","items":[{"fieldKey":"vipFlag","operator":"eq","valueType":"field","value":"mainVip"}]}]
                  }}
                ]}
              }},
              {"id":"n3","type":"condition","name":"金额路由","properties":{"conditions":[
                {"id":"c1","label":"大额","expression":"amount > 1000","edgeId":"e1"},
                {"id":"c2","label":"小额","expression":"amountTotal <= 1000","edgeId":"e2"}
              ],"defaultEdgeId":"e2"}},
              {"id":"n4","type":"subprocess","name":"子流程","properties":{
                "definitionId":"9001","inputMapping":{"subAmount":"amount"},"outputMapping":{"result":"subResult"}
              }},
              {"id":"n5","type":"cc","name":"抄送","properties":{"recipients":["1001"],"notifyMethod":["site"]}},
              {"id":"n6","type":"end","name":"结束","properties":{"callbackAction":"afterEnd"}}
            ],"edges":[{"id":"e1","sourceNodeId":"n3","targetNodeId":"n4"}]}""";

    /**
     * 全部来源的信号值并集（判断「某个干扰项有没有被任何来源收集」时用）
     */
    private static Set<String> allValues(FlowRefSignals signals) {
        var all = new HashSet<String>();
        for (var source : RefSource.values()) {
            all.addAll(signals.values(source));
        }
        return all;
    }

    @Test
    void collectsStartAndManualFormFields() {
        var signals = FlowRefScanner.scan(FULL_DEFINITION, PROVIDERS);
        assertEquals(Set.of("amount", "qty", "remark"), signals.values(RefSource.FORM_FIELD),
                "发起节点与人工节点的表单字段是引用源");
    }

    @Test
    void collectsManualModelFieldIdOnly() {
        var signals = FlowRefScanner.scan(FULL_DEFINITION, PROVIDERS);
        assertEquals(Set.of("2001"), signals.values(RefSource.FIELD_ID), "只有 modelFieldId 是模型字段主键");
        //子流程的 definitionId 是流程ID、抄送的 recipients 是用户ID，都不是字段ID，混进来会造成精确命中的假阳性
        assertFalse(allValues(signals).contains("9001"), "子流程定义ID不是字段引用");
        assertFalse(allValues(signals).contains("1001"), "抄送接收人ID不是字段引用");
    }

    @Test
    void collectsFieldPermRuleKeysIncludingSubModelCode() {
        var signals = FlowRefScanner.scan(FULL_DEFINITION, PROVIDERS);
        assertTrue(signals.values(RefSource.PERM_KEY).containsAll(Set.of("amount", "sub_detail")),
                "字段权限规则的 fieldKey 是引用源（子表整表控制时它是子模型 code）");
    }

    @Test
    void collectsConditionItemFieldsRecursivelyButNotConstValues() {
        var signals = FlowRefScanner.scan(FULL_DEFINITION, PROVIDERS);
        var permKeys = signals.values(RefSource.PERM_KEY);
        assertTrue(permKeys.containsAll(Set.of("total", "state", "level")), "条件项的 fieldKey 是引用源");
        assertTrue(permKeys.contains("vipFlag"), "嵌套子组里的条件项也要收到，否则深层条件引用的字段会被漏报");
        //valueType=FIELD 时 value 是被比较的另一个字段；大小写不敏感与 FieldPermEvaluator 同口径
        assertTrue(permKeys.containsAll(Set.of("amount", "mainVip")), "valueType=FIELD 时 value 是字段名，且大小写不敏感");
        assertFalse(permKeys.contains("PAID"), "valueType 缺省即 CONST，value 是用户填的字面量而非字段名");
        assertFalse(allValues(signals).contains("PAID"), "常量不得被任何来源当成字段引用");
    }

    @Test
    void collectsOnlyParentSideOfSubprocessMapping() {
        var signals = FlowRefScanner.scan(FULL_DEFINITION, PROVIDERS);
        //inputMapping 键=子流程侧、值=父流程侧；outputMapping 键=父流程侧、值=子流程侧。
        //子侧字段属于子流程业务，与本业务的字段增删无因果关系，只收父侧：否则跨业务的同名字段会被误报
        assertEquals(Set.of("amount", "result"), signals.values(RefSource.MAPPING),
                "子流程入参映射收值、出参映射收键，子侧字段不收");
    }

    @Test
    void collectsBranchExpressionsAsRawText() {
        var signals = FlowRefScanner.scan(FULL_DEFINITION, PROVIDERS);
        //扫描期不知道要查哪个字段，故保留表达式原文，词边界匹配交给查询侧
        assertEquals(Set.of("amount > 1000", "amountTotal <= 1000"), signals.values(RefSource.EXPRESSION));
    }

    @Test
    void sourcesStaySeparatedSoEachRefTypeKeepsItsOwnMeaning() {
        var signals = FlowRefScanner.scan(FULL_DEFINITION, PROVIDERS);
        //amount 在三种来源里各出现一次，合并成一个集合后查询侧就无法区分「表单里的一列」与「权限规则的目标」，
        //而这两种引用的后果完全不同：前者少一列是看得见的，后者规则静默失效
        assertTrue(signals.values(RefSource.FORM_FIELD).contains("amount"));
        assertTrue(signals.values(RefSource.PERM_KEY).contains("amount"));
        assertTrue(signals.values(RefSource.MAPPING).contains("amount"));
        assertFalse(signals.values(RefSource.FIELD_ID).contains("amount"), "字段名不得混进精确ID来源");
        //remark 只在人工节点表单里，不该被算成权限规则引用
        assertTrue(signals.values(RefSource.FORM_FIELD).contains("remark"));
        assertFalse(signals.values(RefSource.PERM_KEY).contains("remark"));
    }

    @Test
    void nodesAreRecordedPerSourceNotGloballyFirst() {
        var signals = FlowRefScanner.scan(FULL_DEFINITION, PROVIDERS);
        //同一个字段名在三个节点被三种方式引用，节点名必须按来源分别给出：
        //全局「首次出现」会把权限规则与参数映射的引用都指到发起节点，管理员照明细去改会改错地方
        assertEquals(List.of("发起"), signals.nodes(RefSource.FORM_FIELD, "amount"));
        assertEquals(List.of("部门审批"), signals.nodes(RefSource.PERM_KEY, "amount"));
        assertEquals(List.of("子流程"), signals.nodes(RefSource.MAPPING, "amount"));
        assertEquals(List.of("金额路由"), signals.nodes(RefSource.EXPRESSION, "amount > 1000"));
        assertEquals(List.of("部门审批"), signals.nodes(RefSource.FIELD_ID, "2001"));
        assertTrue(signals.nodes(RefSource.PERM_KEY, "不存在的字段").isEmpty(), "未命中的值返回空清单而非 null");
    }

    @Test
    void nodesDeduplicateButKeepEveryDistinctNode() {
        var signals = FlowRefScanner.scan("""
                {"nodes":[
                  {"id":"n1","type":"start","name":"发起","properties":{"formFields":["amount"]}},
                  {"id":"n2","type":"manual","name":"部门审批","properties":{"formFields":["amount","amount"]}},
                  {"id":"n3","type":"manual","name":"财务审批","properties":{"formFields":["amount"]}}
                ]}""", PROVIDERS);
        //只报第一个节点会让管理员漏改后两个，逐个节点重复报又会让明细冗长
        assertEquals(List.of("发起", "部门审批", "财务审批"), signals.nodes(RefSource.FORM_FIELD, "amount"));
        assertEquals(Set.of("amount"), signals.values(RefSource.FORM_FIELD), "值清单去重");
    }

    @Test
    void ignoresNonFieldBearingNodeTypes() {
        var signals = FlowRefScanner.scan(FULL_DEFINITION, PROVIDERS);
        var all = allValues(signals);
        assertFalse(all.contains("role1"), "发起人范围是角色ID");
        assertFalse(all.contains("site"), "通知方式是枚举值");
        assertFalse(all.contains("afterEnd"), "结束回调是代码任务标识");
        assertTrue(Collections.disjoint(all, Set.of("reject", "transfer", "or")), "操作权限/审批方式是枚举值");
        assertTrue(Collections.disjoint(all, Set.of("READONLY", "EDITABLE", "AND", "OR")),
                "字段权限模式与组内逻辑是枚举值");
    }

    @Test
    void locationFallsBackToNodeIdThenPlaceholder() {
        var byId = FlowRefScanner.scan("""
                {"nodes":[{"id":"n9","type":"start","properties":{"formFields":["amount"]}}]}""", PROVIDERS);
        assertEquals(List.of("n9"), byId.nodes(RefSource.FORM_FIELD, "amount"), "未命名节点回落节点ID");

        var anonymous = FlowRefScanner.scan("""
                {"nodes":[{"type":"start","properties":{"formFields":["amount"]}}]}""", PROVIDERS);
        assertEquals(List.of("未命名节点"), anonymous.nodes(RefSource.FORM_FIELD, "amount"),
                "ID 与名称都空时给占位文案，避免引用明细出现空白");
    }

    @Test
    void toleratesMissingDefinitionAndNodes() {
        assertTrue(FlowRefScanner.scan((String) null, PROVIDERS).isEmpty());
        assertTrue(FlowRefScanner.scan("", PROVIDERS).isEmpty());
        assertTrue(FlowRefScanner.scan("{}", PROVIDERS).isEmpty());
        assertTrue(FlowRefScanner.scan("{\"nodes\":[]}", PROVIDERS).isEmpty());
        assertTrue(FlowRefScanner.scan((FlowDefinition) null, PROVIDERS).isEmpty());
    }

    @Test
    void toleratesMalformedDefinitionWithoutThrowing() {
        //引用查询要一次扫完一个业务下的全部流程，单个流程的脏数据不该让整次查询失败；代价是漏报，故实现里留了 warn 日志
        assertTrue(FlowRefScanner.scan("{\"nodes\":[", PROVIDERS).isEmpty());
    }

    @Test
    void toleratesNullNodesPropertiesAndTypes() {
        var signals = FlowRefScanner.scan("""
                {"nodes":[null,{"id":"n1","type":null,"name":"空类型","properties":{"formFields":["x"]}},
                             {"id":"n2","type":"manual","name":"空属性","properties":null},
                             {"id":"n3","type":"manual","name":"空规则","properties":{"fieldPerm":{"rules":[null,{"fieldKey":""}]}}}]}""", PROVIDERS);
        //type 为 null 就无法判定该用哪个属性容器，按未知类型跳过：这里要钉的是不抛异常，而不是它被收集
        assertTrue(allValues(signals).isEmpty(), "type 为 null 的节点、空 properties、null 规则项、空 fieldKey 均不产生信号");
    }

    @Test
    void hitsListIsImmutable() {
        var signals = FlowRefScanner.scan(FULL_DEFINITION, PROVIDERS);
        assertThrows(UnsupportedOperationException.class,
                () -> signals.hits().clear(), "信号清单会被多个查询分支共享，必须不可变");
    }

    @Test
    void expressionMatchRespectsWordBoundary() {
        assertTrue(FlowRefScanner.expressionReferences("amount > 1000", "amount"));
        assertFalse(FlowRefScanner.expressionReferences("amountTotal <= 1000", "amount"),
                "amount 不得命中 amountTotal，否则删字段时会被无关表达式拦住");
        assertFalse(FlowRefScanner.expressionReferences("total_amount > 0", "amount"),
                "下划线是标识符字符，total_amount 是另一个字段");
        assertTrue(FlowRefScanner.expressionReferences("data.amount > 0 && amount < 9", "amount"),
                "点号与逻辑运算符都构成词边界");
        //文本匹配而非语法解析：字符串字面量里的同名词也算命中，这是该 refType 被归为最低可信度的原因
        assertTrue(FlowRefScanner.expressionReferences("name == 'amount'", "amount"));
        assertFalse(FlowRefScanner.expressionReferences(null, "amount"));
        assertFalse(FlowRefScanner.expressionReferences("amount > 1", null));
        assertFalse(FlowRefScanner.expressionReferences("amount > 1", ""));
    }
}

package com.openloom.core.domain.flow.definition;

import com.openloom.common.utils.JsonUtils;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 流程定义结构比较（sameStructure）测试。
 *
 * <p>该判定是「版本行写入闸门」的分类器：放行的键变更允许走修改发布并对在途实例实时生效，
 * 不放行的键变更必须被拒。分类方向错哪边都会出事，两个方向都要钉住：</p>
 * <ol>
 * <li><b>放行键变更必须判「同结构」</b>（节点缩放、抄送/子流程视图绑定、条件分支 id/label/expression、说明文案……）——
 * 错判为结构变化，用户改这些无害配置会被闸门拒绝，抱怨回流；</li>
 * <li><b>白名单外的键变更必须判「结构变化」</b>（含未知键默认保守）——放行了一个引擎要消费的键，
 * 在途实例的节点/令牌映射就会悬空，这正是取消实例快照要杜绝的事故；</li>
 * <li><b>条件分支的剔除只允许发生在重建的副本上</b>——运行期路由求值读的是原分支对象的 expression，
 * 就地剔除会让一次发布校验破坏内存中的运行定义（末尾用例是防污染回归）。</li>
 * </ol>
 */
class FlowDefinitionStructureTest {

    /**
     * 解析流程定义 JSON（与发布闸门同一解析路径）
     *
     * @param json 流程定义 JSON
     * @return 流程定义对象
     */
    private static FlowDefinition def(String json) {
        return JsonUtils.deserialize(json, FlowDefinition.class);
    }

    @Test
    void resizeDoesNotChangeStructure() {
        var before = """
                {"nodes":[{"id":"n1","type":"manual","name":"审批","properties":{"assigneeType":"user","width":240,"height":80}}]}""";
        var after = """
                {"nodes":[{"id":"n1","type":"manual","name":"审批","properties":{"assigneeType":"user","width":320,"height":120}}]}""";
        assertTrue(def(before).sameStructure(def(after)),
                "节点尺寸写在 properties.width/height（设计器 resize），引擎零依赖，不算结构变化");
    }

    @Test
    void manualAllowlistChangesAreConfiguration() {
        var before = """
                {"nodes":[{"id":"n2","type":"manual","name":"部门审批","properties":{
                  "assigneeType":"model","modelFieldId":"2001","formFields":["remark"],
                  "fieldPerm":{"mode":"READONLY","rules":[{"fieldKey":"amount","perm":"READONLY"}]}}}]}""";
        var reassigned = before.replace("\"modelFieldId\":\"2001\"", "\"modelFieldId\":\"2002\"");
        var fieldsChanged = before.replace("[\"remark\"]", "[\"remark\",\"qty\"]");
        var permChanged = before.replace("\"mode\":\"READONLY\"", "\"mode\":\"EDITABLE\"");
        var emptyActionChanged = before.replace("\"modelFieldId\":\"2001\"", "\"modelFieldId\":\"2001\",\"emptyAssigneeAction\":\"skip\"");
        assertTrue(def(before).sameStructure(def(reassigned)), "换审批人字段是配置级变更（修改发布的核心场景）");
        assertTrue(def(before).sameStructure(def(fieldsChanged)), "表单字段增删是配置级变更");
        assertTrue(def(before).sameStructure(def(permChanged)), "字段权限调整是配置级变更");
        assertTrue(def(before).sameStructure(def(emptyActionChanged)), "空匹配策略（跳过/报错）是审批人解析配置，属配置级");
    }

    @Test
    void levelAscendSettingsAreConfiguration() {
        var before = """
                {"nodes":[{"id":"n2","type":"manual","name":"上级审批","properties":{"assigneeType":"level"}}]}""";
        var switched = before.replace("\"assigneeType\":\"level\"",
                "\"assigneeType\":\"level\",\"levelAscend\":true,\"levelAscendThreshold\":3");
        var thresholdChanged = switched.replace("\"levelAscendThreshold\":3", "\"levelAscendThreshold\":5");
        assertTrue(def(before).sameStructure(def(switched)), "开启逐级审批属审批人解析配置，应允许修改发布");
        assertTrue(def(switched).sameStructure(def(thresholdChanged)), "调整目标等级属配置级，在途实例即时生效");
    }

    @Test
    void unknownNodePropertiesStayStructural() {
        var base = """
                {"nodes":[{"id":"n2","type":"manual","name":"部门审批","properties":{"assigneeType":"user"}}]}""";
        var withUnknown = """
                {"nodes":[{"id":"n2","type":"manual","name":"部门审批","properties":{"assigneeType":"user","customMeta":"x"}}]}""";
        var unknownChanged = withUnknown.replace("\"customMeta\":\"x\"", "\"customMeta\":\"y\"");
        assertFalse(def(base).sameStructure(def(withUnknown)),
                "白名单外的未知键默认保守：多放行一个键就等于允许它在在途实例上生效");
        assertFalse(def(withUnknown).sameStructure(def(unknownChanged)), "未知键改值同样判结构变化");
    }

    @Test
    void conditionBranchIdLabelAndExpressionAreConfiguration() {
        var before = """
                {"nodes":[{"id":"n3","type":"condition","name":"金额路由","properties":{"conditions":[
                  {"id":"c1","label":"大额","expression":"amount > 1000","edgeId":"e1"},
                  {"id":"c2","label":"小额","expression":"amountTotal <= 1000","edgeId":"e2"}
                ],"defaultEdgeId":"e2"}}]}""";
        var contentChanged = before
                .replace("\"id\":\"c1\"", "\"id\":\"cx1\"")
                .replace("\"label\":\"大额\"", "\"label\":\"巨额\"")
                .replace("amount > 1000", "amount > 500");
        var rekeyed = before.replace(
                "{\"id\":\"c1\",\"label\":\"大额\",\"expression\":\"amount > 1000\",\"edgeId\":\"e1\"}",
                "{\"edgeId\":\"e1\",\"expression\":\"amount > 1000\",\"label\":\"大额\",\"id\":\"c1\"}");
        assertTrue(def(before).sameStructure(def(contentChanged)),
                "分支表达式/标签/ID 变更只影响今后到达该节点的路由，属配置级");
        assertTrue(def(before).sameStructure(def(rekeyed)), "分支 JSON 键序不同不算结构变化（比较前按键重建归一）");
    }

    @Test
    void conditionEdgeBindingAndBranchOrderStayStructural() {
        var base = """
                {"nodes":[{"id":"n3","type":"condition","name":"金额路由","properties":{"conditions":[
                  {"id":"c1","expression":"a > 1","edgeId":"e1"},
                  {"id":"c2","expression":"a <= 1","edgeId":"e2"}
                ],"defaultEdgeId":"e2"}}]}""";
        var defaultChanged = base.replace("\"defaultEdgeId\":\"e2\"", "\"defaultEdgeId\":\"e1\"");
        var branchEdgeChanged = base.replace("\"edgeId\":\"e1\"", "\"edgeId\":\"e9\"");
        var reordered = """
                {"nodes":[{"id":"n3","type":"condition","name":"金额路由","properties":{"conditions":[
                  {"id":"c2","expression":"a <= 1","edgeId":"e2"},
                  {"id":"c1","expression":"a > 1","edgeId":"e1"}
                ],"defaultEdgeId":"e2"}}]}""";
        assertFalse(def(base).sameStructure(def(defaultChanged)), "默认分支绑定是路由接入方式，判定保留在结构级");
        assertFalse(def(base).sameStructure(def(branchEdgeChanged)), "分支 edgeId 同理，不在剔除清单内");
        assertFalse(def(base).sameStructure(def(reordered)),
                "分支重排属结构变化（保守）：顺序会改变首个命中分支的选择");
    }

    @Test
    void ccAndSubprocessViewsAreConfiguration() {
        var ccBefore = """
                {"nodes":[{"id":"n5","type":"cc","name":"抄送","properties":{"recipients":["1001"],"pcView":"viewA"}}]}""";
        var ccAfter = """
                {"nodes":[{"id":"n5","type":"cc","name":"抄送","properties":{"recipients":["1001"],"pcView":"viewB","mobileView":"viewM"}}]}""";
        var ccRecipientsChanged = """
                {"nodes":[{"id":"n5","type":"cc","name":"抄送","properties":{"customRecipients":{"roleCodes":["r1"],"postCodes":[],"deptCodes":[],"accounts":["1002"]},"pcView":"viewA"}}]}""";
        var subBefore = """
                {"nodes":[{"id":"n4","type":"subprocess","name":"子流程","properties":{"definitionId":"9001","pcView":"viewA"}}]}""";
        var subAfter = """
                {"nodes":[{"id":"n4","type":"subprocess","name":"子流程","properties":{"definitionId":"9001","pcView":"viewB"}}]}""";
        assertTrue(def(ccBefore).sameStructure(def(ccAfter)), "抄送视图绑定后端零消费，算配置");
        assertTrue(def(ccBefore).sameStructure(def(ccRecipientsChanged)),
                "抄送人来源（角色/岗位/部门/人员）变更属配置级；废弃的 recipients 键差异一并豁免");
        assertTrue(def(subBefore).sameStructure(def(subAfter)), "子流程视图绑定同理（definitionId 等仍保留在结构中）");
    }

    @Test
    void startInitiatorScopeIsConfiguration() {
        var before = """
                {"nodes":[{"id":"n1","type":"start","name":"发起","properties":{"formFields":["amount"],"initiatorScope":["role1"]}}]}""";
        var after = """
                {"nodes":[{"id":"n1","type":"start","name":"发起","properties":{"formFields":["amount"],"initiatorScope":["role1","dept2"]}}]}""";
        assertTrue(def(before).sameStructure(def(after)), "发起范围后端零读取点，算配置");
    }

    @Test
    void deletePolicyAndPrevScopeTipAreConfiguration() {
        var startBefore = """
                {"nodes":[{"id":"n1","type":"start","name":"发起","properties":{"deletePolicy":"draftOnly"}}]}""";
        var policyChanged = startBefore.replace("\"deletePolicy\":\"draftOnly\"", "\"deletePolicy\":\"always\"");
        assertTrue(def(startBefore).sameStructure(def(policyChanged)),
                "删除策略由运行期实时读取：修改发布（不升版本）必须放行，存量实例立即生效");
        var keepData = """
                {"nodes":[{"id":"n1","type":"start","name":"发起","properties":{"deletePolicy":"draftOnly","deleteDataOnCancel":false}}]}""";
        assertTrue(def(startBefore).sameStructure(def(keepData)),
                "「同步删除业务数据」由 cancelDraft 实时读取：未登记白名单会被误判结构变化，"
                        + "导致修改发布被拒、存量在途实例读不到开关");
        var keepDataFlipped = keepData.replace("\"deleteDataOnCancel\":false", "\"deleteDataOnCancel\":true");
        assertTrue(def(keepData).sameStructure(def(keepDataFlipped)), "开关翻转同属配置级变更");
        var manualBefore = """
                {"nodes":[{"id":"n2","type":"manual","name":"部门审批","properties":{"assigneeType":"prev","prevScopeTip":false}}]}""";
        var tipChanged = manualBefore.replace("\"prevScopeTip\":false", "\"prevScopeTip\":true");
        assertTrue(def(manualBefore).sameStructure(def(tipChanged)),
                "人员范围提示开关只影响选人界面文案，范围过滤与后端校验不变");
    }

    @Test
    void startViewIsConfiguration() {
        var before = """
                {"nodes":[{"id":"n1","type":"start","name":"发起","properties":{"pcView":"viewA"}}]}""";
        var after = """
                {"nodes":[{"id":"n1","type":"start","name":"发起","properties":{"pcView":"viewB","mobileView":"viewM"}}]}""";
        assertTrue(def(before).sameStructure(def(after)),
                "开始节点视图承载新增/流程编辑表单，视图引用换绑属配置级（修改发布可实时生效）");
    }

    @Test
    void parallelDescriptionAndVoidReasonAreConfiguration() {
        var parallelBefore = """
                {"nodes":[{"id":"n6","type":"parallel","name":"并行","properties":{"description":"发给两个部门"}}]}""";
        var parallelAfter = """
                {"nodes":[{"id":"n6","type":"parallel","name":"并行","properties":{"description":"同时并行处理"}}]}""";
        var voidBefore = """
                {"nodes":[{"id":"n7","type":"void","name":"作废","properties":{"reason":"资料不全"}}]}""";
        var voidAfter = """
                {"nodes":[{"id":"n7","type":"void","name":"作废","properties":{"reason":"预算未批"}}]}""";
        assertTrue(def(parallelBefore).sameStructure(def(parallelAfter)), "并行节点说明是纯文案");
        assertTrue(def(voidBefore).sameStructure(def(voidAfter)), "作废原因同属纯文案");
    }

    @Test
    void annotationPropertiesAreIgnoredEntirely() {
        var styled = """
                {"nodes":[{"id":"a1","type":"annotation","name":"备注","properties":{
                  "borderWidth":2,"borderStyle":"dashed","borderColor":"#f00","labelX":120,"labelY":40,"anythingElse":"x"}}]}""";
        var plain = """
                {"nodes":[{"id":"a1","type":"annotation","name":"备注"}]}""";
        assertTrue(def(styled).sameStructure(def(plain)),
                "备注节点无引擎语义，properties 整类忽略（逐键白名单必漏，按类型整体剔除）");
    }

    @Test
    void manualRejectRoutingStaysStructural() {
        var before = """
                {"nodes":[{"id":"n2","type":"manual","name":"部门审批","properties":{
                  "assigneeType":"user","rejectStrategy":"toStartNode","rejectNodeId":"n9"}}]}""";
        var strategyChanged = before.replace("\"rejectStrategy\":\"toStartNode\"", "\"rejectStrategy\":\"toPrevNode\"");
        var targetChanged = before.replace("\"rejectNodeId\":\"n9\"", "\"rejectNodeId\":\"n8\"");
        assertFalse(def(before).sameStructure(def(strategyChanged)), "驳回策略决定驳回路由，判定保留在结构级");
        assertFalse(def(before).sameStructure(def(targetChanged)), "驳回目标节点同理");
    }

    @Test
    void subprocessBindingAndMappingStayStructural() {
        var before = """
                {"nodes":[{"id":"n4","type":"subprocess","name":"子流程","properties":{
                  "definitionId":"9001","mode":"sync","inputMapping":{"subAmount":"amount"},"outputMapping":{"result":"subResult"}}}]}""";
        var definitionChanged = before.replace("\"definitionId\":\"9001\"", "\"definitionId\":\"9002\"");
        var modeChanged = before.replace("\"mode\":\"sync\"", "\"mode\":\"async\"");
        var mappingChanged = before.replace("\"subAmount\":\"amount\"", "\"subAmount\":\"total\"");
        assertFalse(def(before).sameStructure(def(definitionChanged)), "换子流程定义=换拓扑语义，判定保留在结构级");
        assertFalse(def(before).sameStructure(def(modeChanged)), "同步/异步执行方式影响父令牌停靠，判定保留在结构级");
        assertFalse(def(before).sameStructure(def(mappingChanged)),
                "参数映射变化会让进入/回写口径错位（输入在进入时定格），判定保留在结构级");
    }

    @Test
    void waitEventMergeAndTaskScriptsStayStructural() {
        var waitBefore = """
                {"nodes":[{"id":"w1","type":"waitEvent","name":"等待回调","properties":{"eventName":"paymentDone"}}]}""";
        var waitAfter = waitBefore.replace("paymentDone", "auditDone");
        var mergeBefore = """
                {"nodes":[{"id":"m1","type":"merge","name":"汇聚","properties":{"strategy":"all"}}]}""";
        var mergeAfter = mergeBefore.replace("\"strategy\":\"all\"", "\"strategy\":\"any\"");
        var taskBefore = """
                {"nodes":[{"id":"t1","type":"task","name":"脚本任务","properties":{"scriptIds":["101","102"]}}]}""";
        var taskAfter = taskBefore.replace("[\"101\",\"102\"]", "[\"101\"]");
        assertFalse(def(waitBefore).sameStructure(def(waitAfter)),
                "停靠令牌按事件名唤醒，改名会让在途令牌等不到唤醒");
        assertFalse(def(mergeBefore).sameStructure(def(mergeAfter)), "汇聚策略决定令牌停靠与放行语义");
        assertFalse(def(taskBefore).sameStructure(def(taskAfter)), "脚本任务是业务副作用，变更需走全新发布");
    }

    @Test
    void nodeRenameAndEdgeDecorationDoNotChangeStructure() {
        var before = """
                {"nodes":[{"id":"n1","type":"manual","name":"部门审批","properties":{"assigneeType":"user"}},
                          {"id":"n2","type":"end","name":"结束"}],
                 "edges":[{"id":"e1","sourceNodeId":"n1","targetNodeId":"n2","label":"通过",
                           "sourceAnchorId":"a1","pointsList":[{"x":1,"y":2}]}]}""";
        var after = before.replace("\"部门审批\"", "\"部门经理审批\"").replace("\"通过\"", "\"同意\"");
        assertTrue(def(before).sameStructure(def(after)),
                "节点名不进指纹；边的标签/锚点/路径是设计器展示信息，后端边模型不含这些字段");
    }

    @Test
    void edgeTopologyAndRejectAttributesStayStructural() {
        var base = """
                {"nodes":[{"id":"n1","type":"manual","properties":{"assigneeType":"user"}},{"id":"n2","type":"end"}],
                 "edges":[{"id":"e1","sourceNodeId":"n1","targetNodeId":"n2"}]}""";
        var addedEdge = """
                {"nodes":[{"id":"n1","type":"manual","properties":{"assigneeType":"user"}},{"id":"n2","type":"end"}],
                 "edges":[{"id":"e1","sourceNodeId":"n1","targetNodeId":"n2"},
                          {"id":"e2","sourceNodeId":"n1","targetNodeId":"n2"}]}""";
        var retargeted = base.replace("\"targetNodeId\":\"n2\"", "\"targetNodeId\":\"n3\"");
        var rejectLine = base.replace("\"targetNodeId\":\"n2\"", "\"targetNodeId\":\"n2\",\"isReject\":true");
        var rejectCondition = base.replace("\"targetNodeId\":\"n2\"",
                "\"targetNodeId\":\"n2\",\"rejectCondition\":\"status == 'DRAFT'\"");
        assertFalse(def(base).sameStructure(def(addedEdge)), "加边是拓扑变化");
        assertFalse(def(base).sameStructure(def(retargeted)), "改接线是拓扑变化");
        assertFalse(def(base).sameStructure(def(rejectLine)), "驳回线标记参与边指纹，翻转属结构变化");
        assertFalse(def(base).sameStructure(def(rejectCondition)), "驳回条件属边指纹既有组成，本期保守保留在结构级");
    }

    @Test
    void selfComparisonIsTrueAndNullIsFalse() {
        var definition = def("""
                {"nodes":[{"id":"n1","type":"manual","properties":{"assigneeType":"user"}}]}""");
        assertTrue(definition.sameStructure(definition));
        assertFalse(definition.sameStructure(null), "null 直接视为结构不同（调用方以它为防线）");
        var noProps = """
                {"nodes":[{"id":"n1","type":"manual"}]}""";
        var emptyProps = """
                {"nodes":[{"id":"n1","type":"manual","properties":{}}]}""";
        assertTrue(def(noProps).sameStructure(def(emptyProps)), "无 properties 与空 properties 等价（都归一为 {}）");
    }

    @Test
    void structureComparisonDoesNotMutateConditionBranches() {
        var original = def("""
                {"nodes":[{"id":"n3","type":"condition","properties":{"conditions":[
                  {"id":"c1","label":"大额","expression":"amount > 1000","edgeId":"e1"}
                ],"defaultEdgeId":"e1"}}]}""");
        var modified = def("""
                {"nodes":[{"id":"n3","type":"condition","properties":{"conditions":[
                  {"id":"c1","label":"大额","expression":"amount > 5000","edgeId":"e1"}
                ],"defaultEdgeId":"e1"}}]}""");
        assertTrue(original.sameStructure(modified), "表达式变更属配置级");
        var originalBranch = (Map<?, ?>) ((List<?>) original.getNode("n3").getProperties().get("conditions")).get(0);
        assertEquals("amount > 1000", originalBranch.get("expression"),
                "剔除只允许发生在重建的副本上：运行期路由求值读的是原分支的 expression，就地剔除会破坏运行定义");
        assertEquals("c1", originalBranch.get("id"), "原分支的 id 同样不被改动");
        var modifiedBranch = (Map<?, ?>) ((List<?>) modified.getNode("n3").getProperties().get("conditions")).get(0);
        assertEquals("amount > 5000", modifiedBranch.get("expression"), "比较双方的运行定义都只读");
    }
}

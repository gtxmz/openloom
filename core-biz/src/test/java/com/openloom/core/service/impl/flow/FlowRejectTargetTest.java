package com.openloom.core.service.impl.flow;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.JsonUtils;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.FlowRejectTargetDTO;
import com.openloom.core.domain.flow.SysFlowNodeInstanceEntity;
import com.openloom.core.domain.flow.definition.FlowDefinition;
import com.openloom.core.domain.flow.definition.FlowEdge;
import com.openloom.core.domain.flow.definition.FlowNode;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 退回候选目标计算与目标选取的判定钉子。
 *
 * <p>钉住三块边界：</p>
 * <ol>
 * <li><b>候选计算</b>——prev/initiator/specified 三类策略的组合顺序、按节点去重、
 * 非人工与开始节点（含条件路由）不得成为候选、specified 只认本节点连出的驳回线；</li>
 * <li><b>目标选取</b>——多候选必须由入参指定且须命中候选集合，单候选可不传，
 * 超时自动退回（不传目标）遇多候选一律报错而不猜目标；</li>
 * <li><b>旧定义解析</b>——存量 JSON 仅含旧 rejectStrategy/rejectNodeId 字段时反序列化不抛异常，
 * 新字段缺省为 null 并按 prev 处理（发布前须导出清单人工重配）。</li>
 * </ol>
 */
class FlowRejectTargetTest {

    @Test
    void missingOrBlankStrategiesFallBackToPrev() {
        for (var raw : Arrays.asList(null, List.<String>of(), List.of(""), List.of("", ""))) {
            var targets = FlowStaticSupport.computeRejectTargets(definition(), "m2", raw, "m1");
            assertEquals(1, targets.size(), "缺省策略只产生 prev 一个候选：" + raw);
            assertTarget(targets.getFirst(), "m1", "组长审批", "prev");
        }
    }

    @Test
    void prevFallsBackToStartWhenNoPredecessor() {
        var targets = FlowStaticSupport.computeRejectTargets(definition(), "m2", List.of("prev"), null);
        assertEquals(1, targets.size(), "并行分支等场景找不到前驱时回落开始节点");
        assertTarget(targets.getFirst(), "s1", "开始", "prev");
    }

    @Test
    void initiatorAlwaysResolvesStartNode() {
        var targets = FlowStaticSupport.computeRejectTargets(definition(), "m2", List.of("initiator"), null);
        assertEquals(1, targets.size());
        assertTarget(targets.getFirst(), "s1", "开始", "initiator");
    }

    @Test
    void specifiedOnlyReadsRejectEdgesLeavingCurrentNode() {
        var def = definition();
        //当前节点 m2 连出两条驳回线：一条指向人工节点 m1，一条指向条件路由 c1（非法目标须被过滤）
        def.getEdges().add(edge("e-reject-ok", "m2", "m1", true));
        def.getEdges().add(edge("e-reject-bad", "m2", "c1", true));
        //其他节点连出的驳回线不参与当前节点的候选
        def.getEdges().add(edge("e-reject-other", "m1", "s1", true));

        var targets = FlowStaticSupport.computeRejectTargets(def, "m2", List.of("specified"), null);
        assertEquals(1, targets.size(), "只保留本节点连出的驳回线且目标为人工/开始节点");
        assertTarget(targets.getFirst(), "m1", "组长审批", "specified");
    }

    @Test
    void multipleStrategiesKeepOrderAndDeduplicateByNode() {
        var def = definition();
        //驳回线与 prev 命中同一目标（组长审批），须去重后保序：先 prev 后 initiator
        def.getEdges().add(edge("e-reject", "m2", "m1", true));

        var targets = FlowStaticSupport.computeRejectTargets(def, "m2",
                List.of("prev", "initiator", "specified"), "m1");
        assertEquals(2, targets.size(), "同一目标只保留首次命中的来源");
        assertTarget(targets.get(0), "m1", "组长审批", "prev");
        assertTarget(targets.get(1), "s1", "开始", "initiator");
    }

    @Test
    void startNodeReachedTwiceIsDeduplicated() {
        var def = definition();
        //specified 指向开始节点，与 initiator 同目标：开始节点只出现一次，来源取策略顺序靠前者
        def.getEdges().add(edge("e-reject", "m2", "s1", true));

        var targets = FlowStaticSupport.computeRejectTargets(def, "m2", List.of("initiator", "specified"), null);
        assertEquals(1, targets.size());
        assertTarget(targets.getFirst(), "s1", "开始", "initiator");
    }

    @Test
    void pickReturnsSoleCandidateWithoutRequest() {
        var targets = List.of(new FlowRejectTargetDTO("m1", "组长审批", "prev"));
        assertEquals("m1", FlowStaticSupport.pickRejectTarget(targets, null), "候选唯一可不传目标");
        assertEquals("m1", FlowStaticSupport.pickRejectTarget(targets, "m1"), "传目标且命中候选时取该目标");
    }

    @Test
    void pickRejectsRequestOutsideCandidates() {
        var targets = List.of(
                new FlowRejectTargetDTO("m1", "组长审批", "prev"),
                new FlowRejectTargetDTO("s1", "开始", "initiator"));
        var ex = assertThrows(ArgumentException.class,
                () -> FlowStaticSupport.pickRejectTarget(targets, "c1"));
        assertEquals("退回目标不在可选范围内", ex.getMsg());
    }

    @Test
    void pickRequiresRequestWhenMultipleCandidates() {
        var targets = List.of(
                new FlowRejectTargetDTO("m1", "组长审批", "prev"),
                new FlowRejectTargetDTO("s1", "开始", "initiator"));
        var ex = assertThrows(ArgumentException.class,
                () -> FlowStaticSupport.pickRejectTarget(targets, null),
                "超时自动退回不传目标遇多候选须报错而不是猜目标");
        assertEquals("存在多个退回目标，请选择退回目标", ex.getMsg());
        assertEquals("s1", FlowStaticSupport.pickRejectTarget(targets, "s1"), "传目标时命中候选即可");
    }

    @Test
    void prevSkipsDownstreamNodePushedBackByReject() {
        //主管审批(m2)人工退回组长审批(m1)后，m1 再次超时自动退回：
        //执行记录倒序为 [m1(自身), m2(下游=刚把令牌退过来的节点), s1]，须跳过 m2 取开始节点
        var history = List.of(
                record("m1", FlowConst.TYPE_MANUAL),
                record("m2", FlowConst.TYPE_MANUAL),
                record("s1", FlowConst.TYPE_START));
        assertEquals("s1", FlowStaticSupport.firstReachablePrev(definition(), "m1", history),
                "下游节点不得成为上一节点，否则两节点互相退回形成死循环");
    }

    @Test
    void prevKeepsNearestUpstreamManualNodeInNormalOrder() {
        //正常推进到 m2：最近的上游人工节点是 m1，条件路由记录跳过
        var history = List.of(
                record("m1", FlowConst.TYPE_MANUAL),
                record("c1", FlowConst.TYPE_CONDITION),
                record("s1", FlowConst.TYPE_START));
        assertEquals("m1", FlowStaticSupport.firstReachablePrev(definition(), "m2", history));
    }

    @Test
    void prevReturnsNullWhenNoReachableCandidate() {
        //仅有下游记录与自身记录时无候选，调用方回落开始节点
        var history = List.of(
                record("m2", FlowConst.TYPE_MANUAL),
                record("m1", FlowConst.TYPE_MANUAL));
        assertNull(FlowStaticSupport.firstReachablePrev(definition(), "m1", history));
        assertNull(FlowStaticSupport.firstReachablePrev(definition(), "m1", List.of()));
    }

    @Test
    void canReachWalksForwardEdgesOnly() {
        var def = definition();
        assertTrue(FlowStaticSupport.canReach(def, "s1", "m2"));
        assertTrue(FlowStaticSupport.canReach(def, "m1", "m2"));
        assertTrue(FlowStaticSupport.canReach(def, "c1", "m2"));
        assertFalse(FlowStaticSupport.canReach(def, "m2", "m1"), "下游不可反向到达");
        assertFalse(FlowStaticSupport.canReach(def, "m1", "m1"), "同节点不算可达");
        //驳回展示线不参与正向可达
        def.getEdges().add(edge("e-reject", "m2", "m1", true));
        assertFalse(FlowStaticSupport.canReach(def, "m2", "m1"));
    }

    @Test
    void pickRejectsEmptyCandidates() {
        var ex = assertThrows(ArgumentException.class,
                () -> FlowStaticSupport.pickRejectTarget(List.of(), null));
        assertEquals("未配置退回目标", ex.getMsg());
    }

    @Test
    void legacyDefinitionWithOnlyOldStrategyFieldFallsBackToPrev() {
        //存量定义：properties 只有旧字段 rejectStrategy/rejectNodeId，无 rejectStrategies
        var json = """
                {"nodes":[
                   {"id":"s1","type":"start","name":"开始"},
                   {"id":"m1","type":"manual","name":"组长审批",
                    "properties":{"rejectStrategy":"initiator","rejectNodeId":"s1"}}],
                 "edges":[{"id":"e1","sourceNodeId":"s1","targetNodeId":"m1","isReject":false}]}
                """;
        FlowDefinition def = JsonUtils.deserialize(json, FlowDefinition.class);
        assertNotNull(def, "旧定义反序列化不抛异常");
        var manual = FlowNodeProps.convert(def.getNode("m1").getProperties(), FlowNodeProps.Manual.class);
        assertNotNull(manual);
        assertNull(manual.getRejectStrategies(), "旧字段被忽略，新字段缺省为 null");

        var targets = FlowStaticSupport.computeRejectTargets(def, "m1", manual.getRejectStrategies(), null);
        assertEquals(1, targets.size(), "旧定义按 prev 处理");
        assertTarget(targets.getFirst(), "s1", "开始", "prev");
    }

    @Test
    void legacyJsonWithoutPropertiesConvertsToNull() {
        FlowDefinition def = JsonUtils.deserialize(
                "{\"nodes\":[{\"id\":\"m1\",\"type\":\"manual\",\"name\":\"审批\"}],\"edges\":[]}",
                FlowDefinition.class);
        assertNotNull(def);
        assertNull(FlowNodeProps.convert(def.getNode("m1").getProperties(), FlowNodeProps.Manual.class),
                "无 properties 时转换结果为 null，策略归一化按 prev");
        var targets = FlowStaticSupport.computeRejectTargets(def, "m1", null, null);
        assertTrue(targets.isEmpty(), "定义无开始节点且无前驱时无候选");
    }

    /**
     * 构造节点执行记录（仅填充退回目标解析用到的字段）
     *
     * @param nodeId   节点ID
     * @param nodeType 节点类型
     * @return 节点执行记录
     */
    private static SysFlowNodeInstanceEntity record(String nodeId, String nodeType) {
        var entity = new SysFlowNodeInstanceEntity();
        entity.setNodeId(nodeId);
        entity.setNodeType(nodeType);
        return entity;
    }

    /**
     * 断言候选目标的节点与来源
     *
     * @param target      实际操作结果
     * @param nodeId      期望节点ID
     * @param nodeName    期望节点名称
     * @param kind        期望命中来源
     */
    private static void assertTarget(FlowRejectTargetDTO target, String nodeId, String nodeName, String kind) {
        assertEquals(nodeId, target.getNodeId());
        assertEquals(nodeName, target.getNodeName());
        assertEquals(kind, target.getKind());
    }

    /**
     * 构造基础定义：开始 → 组长审批 → 条件路由 → 主管审批 → 归档（当前节点取主管审批 m2）
     *
     * @return 流程定义
     */
    private static FlowDefinition definition() {
        var def = new FlowDefinition();
        def.setNodes(new ArrayList<>(List.of(
                node("s1", FlowConst.TYPE_START, "开始"),
                node("m1", FlowConst.TYPE_MANUAL, "组长审批"),
                node("c1", FlowConst.TYPE_CONDITION, "条件路由"),
                node("m2", FlowConst.TYPE_MANUAL, "主管审批"),
                node("e1", FlowConst.TYPE_END, "归档"))));
        def.setEdges(new ArrayList<>(List.of(
                edge("e1-s-m1", "s1", "m1", false),
                edge("e2-m1-c1", "m1", "c1", false),
                edge("e3-c1-m2", "c1", "m2", false),
                edge("e4-m2-e1", "m2", "e1", false))));
        return def;
    }

    /**
     * 构造节点
     *
     * @param id   节点ID
     * @param type 节点类型
     * @param name 节点名称
     * @return 节点定义
     */
    private static FlowNode node(String id, String type, String name) {
        var node = new FlowNode();
        node.setId(id);
        node.setType(type);
        node.setName(name);
        return node;
    }

    /**
     * 构造连线
     *
     * @param id     连线ID
     * @param source 源节点ID
     * @param target 目标节点ID
     * @param reject 是否驳回线
     * @return 连线定义
     */
    private static FlowEdge edge(String id, String source, String target, boolean reject) {
        var edge = new FlowEdge();
        edge.setId(id);
        edge.setSourceNodeId(source);
        edge.setTargetNodeId(target);
        edge.setIsReject(reject);
        return edge;
    }
}

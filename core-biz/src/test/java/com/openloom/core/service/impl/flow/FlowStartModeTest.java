package com.openloom.core.service.impl.flow;

import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.FlowStartMode;
import com.openloom.core.domain.flow.SysFlowNodeInstanceEntity;
import com.openloom.core.domain.flow.definition.FlowNode;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 发起模式（{@link FlowStartMode}）与 hold 取消窗口的判定钉子。
 *
 * <p>钉住两块边界：</p>
 * <ol>
 * <li><b>模式归一化</b>——空值与未知值一律回落 {@code DIRECT}，保证原有 7 参 {@code startFlow}
 * 调用方行为不变（存量业务零感知）；</li>
 * <li><b>取消窗口</b>——{@link FlowStaticSupport#isPendingStart} 是取消待提交流程的唯一判定：
 * 只有「开始节点 + 节点执行记录仍在运行」才算尚未推进，一旦提交推进（开始节点记录被办结）即拒绝取消。</li>
 * </ol>
 */
class FlowStartModeTest {

    @Test
    void missingOrIllegalModeFallsBackToDirect() {
        for (var raw : Arrays.asList(null, "", "   ", "PENDING", "unknown")) {
            assertEquals(FlowStartMode.DIRECT, FlowStartMode.from(raw), "空值与未知值回落默认模式：" + raw);
        }
        assertEquals(FlowStartMode.DIRECT, FlowStartMode.from("direct"), "大小写不敏感");
        assertEquals(FlowStartMode.PENDING_INITIATOR, FlowStartMode.from(" PENDING_INITIATOR "), "前后空白容忍");
    }

    @Test
    void pendingStartRequiresStartNodeStillRunning() {
        assertTrue(FlowStaticSupport.isPendingStart(startNode(), nodeInstance(FlowConst.NODE_RUNNING)),
                "开始节点 + 运行态 = 待提交窗口");
        assertFalse(FlowStaticSupport.isPendingStart(startNode(), nodeInstance(FlowConst.NODE_COMPLETED)),
                "开始节点已办结说明已推进，不可再取消");
        assertFalse(FlowStaticSupport.isPendingStart(manualNode(), nodeInstance(FlowConst.NODE_RUNNING)),
                "审批节点的运行态任务不是待提交流程");
        assertFalse(FlowStaticSupport.isPendingStart(null, nodeInstance(FlowConst.NODE_RUNNING)));
        assertFalse(FlowStaticSupport.isPendingStart(startNode(), null));
    }

    /**
     * 构造开始节点
     *
     * @return 节点定义
     */
    private static FlowNode startNode() {
        return node(FlowConst.TYPE_START);
    }

    /**
     * 构造人工节点
     *
     * @return 节点定义
     */
    private static FlowNode manualNode() {
        return node(FlowConst.TYPE_MANUAL);
    }

    /**
     * 构造指定类型的节点
     *
     * @param type 节点类型
     * @return 节点定义
     */
    private static FlowNode node(String type) {
        var node = new FlowNode();
        node.setId("n1");
        node.setType(type);
        node.setName("节点");
        return node;
    }

    /**
     * 构造指定状态的节点执行记录
     *
     * @param state 节点状态
     * @return 节点执行记录
     */
    private static SysFlowNodeInstanceEntity nodeInstance(String state) {
        var nodeInstance = new SysFlowNodeInstanceEntity();
        nodeInstance.setId(1001L);
        nodeInstance.setInstanceId(2001L);
        nodeInstance.setNodeId("n1");
        nodeInstance.setState(state);
        return nodeInstance;
    }
}

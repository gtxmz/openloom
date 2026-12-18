package com.openloom.dataflow.engine;

import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.NodeRegistry;
import com.openloom.dataflow.engine.node.builtin.LoopItemNode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 循环子流程图增强：为子图补「循环项」内部节点，并把当前迭代行自动接入无入边的消费型节点。
 * <p>运行期（{@link SubFlowExecutor}）与保存期校验（{@link DefinitionValidator}）共用本实现，
 * 保证「画布上不接线也能保存」与「运行期自动接循环项」口径一致；增强仅作用于副本，不修改原定义，
 * 虚拟节点与连线不会落库。</p>
 *
 * @since 0.0.1
 */
public final class LoopSubFlowAugmenter {
    /**
     * 合成节点/连线ID序号（避免共享上下文产物键冲突）
     */
    private static final AtomicLong SEQ = new AtomicLong();

    private LoopSubFlowAugmenter() {
    }

    /**
     * 给子图补「循环项」输入：新增内部节点，并把所有无入边且需要输入的节点接到它上面
     *
     * @param subFlow  子流程定义
     * @param registry 节点注册表（识别节点是否需要输入）
     * @return 补全后的定义副本（不修改入参）
     */
    public static DfDefinition augment(DfDefinition subFlow, NodeRegistry registry) {
        DfDefinition copy = new DfDefinition();
        copy.setFailurePolicy(subFlow.getFailurePolicy());
        copy.setNodes(new ArrayList<>(subFlow.getNodes()));
        copy.setEdges(new ArrayList<>(subFlow.getEdges()));
        Set<String> targets = new LinkedHashSet<>();
        for (DfEdgeSpec edge : copy.getEdges()) {
            if (edge.getTarget() != null) {
                targets.add(edge.getTarget());
            }
        }
        String itemId = "__loop_item_" + SEQ.incrementAndGet();
        DfNodeSpec item = new DfNodeSpec();
        item.setId(itemId);
        item.setType(LoopItemNode.TYPE);
        item.setName("循环项");
        item.setX(0D);
        item.setY(0D);
        copy.getNodes().add(item);
        for (DfNodeSpec node : subFlow.getNodes()) {
            NodeHandler handler = registry.contains(node.getType()) ? registry.get(node.getType()) : null;
            if (handler == null || handler.inputArity() <= 0 || targets.contains(node.getId())) {
                continue;
            }
            DfEdgeSpec edge = new DfEdgeSpec();
            edge.setId("__loop_edge_" + SEQ.incrementAndGet());
            edge.setSource(itemId);
            edge.setSourcePort(0);
            edge.setTarget(node.getId());
            edge.setTargetPort(0);
            copy.getEdges().add(edge);
        }
        return copy;
    }
}

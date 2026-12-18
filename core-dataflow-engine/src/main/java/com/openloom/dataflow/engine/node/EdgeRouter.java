package com.openloom.dataflow.engine.node;

import com.openloom.dataflow.engine.DfEdgeSpec;
import com.openloom.dataflow.engine.NodeContext;

import java.util.List;

/**
 * 选路节点：同一输出锚点挂多条带条件的出边时，节点在运行时整体选出唯一一条继续执行，
 * 其余出边下游本次跳过（区别于 {@link NodeHandler#handle} 的数据广播）。
 * <p>典型实现为「条件分支」：按出边顺序评估非默认边条件，首真命中；都不真选默认边。</p>
 *
 * @since 0.0.1
 */
public interface EdgeRouter extends NodeHandler {

    /**
     * 选择本次继续执行的出边
     *
     * @param ctx      节点上下文（条件按变量通道求值）
     * @param outEdges 当前节点的全部出边（按定义顺序；含 properties 中的 condition/default）
     * @return 命中的出边ID；必须属于 outEdges
     */
    String route(NodeContext ctx, List<DfEdgeSpec> outEdges);
}

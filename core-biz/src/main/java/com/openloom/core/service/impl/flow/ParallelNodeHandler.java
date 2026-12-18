package com.openloom.core.service.impl.flow;

import com.openloom.common.utils.AssertUtils;
import com.openloom.core.domain.flow.FlowConst;
import org.noear.solon.annotation.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 并行节点：消耗原令牌，按出边克隆多个令牌分别推进
 */
@Component
public class ParallelNodeHandler implements FlowNodeHandler {
    @Override
    public String type() {
        return FlowConst.TYPE_PARALLEL;
    }

    @Override
    public String displayName() {
        return "并行";
    }

    @Override
    public String group() {
        return "分支节点";
    }

    @Override
    public List<FlowNodeTypeMeta.PropMeta> propertySchema() {
        return List.of(new FlowNodeTypeMeta.PropMeta("description", "说明", "text"));
    }

    @Override
    public void advance(FlowNodeContext ctx) {
        var edges = ctx.def().outEdges(ctx.node().getId());
        AssertUtils.isTrue(edges.size() >= 2, "并行节点[" + ctx.node().getName() + "]至少需要2条出边");
        ctx.addNodeInstance(FlowConst.NODE_COMPLETED);
        //克隆令牌继承父令牌的分叉组标记，并追加本次分叉，聚合节点据此识别同一分叉组的兄弟令牌
        var inheritedMarks = FlowConst.forkMarks(
                ctx.parseActivatedEdges(ctx.token() == null ? null : ctx.token().getActivatedEdges()));
        var forkMark = FlowConst.FORK_MARK_PREFIX + ctx.tokenId();
        ctx.consumeToken(ctx.tokenId());
        for (var edge : edges) {
            var activated = new ArrayList<>(inheritedMarks);
            activated.add(forkMark);
            activated.add(edge.getId());
            var clone = ctx.createToken(edge.getTargetNodeId(), FlowConst.TOKEN_RUNNING, activated);
            ctx.proceed(clone, ctx.prevActor());
        }
    }

    @Override
    public void probe(FlowProbeContext ctx) {
        for (var edge : ctx.def().outEdges(ctx.node().getId())) {
            ctx.proceedTo(edge.getTargetNodeId());
        }
    }
}

package com.openloom.core.service.impl.flow;

import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.definition.FlowNode;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.domain.flow.definition.FlowRefCollector;
import com.openloom.core.domain.flow.definition.FlowRefScanner;
import org.noear.solon.annotation.Component;

import java.util.List;

/**
 * 条件分支节点：按分支顺序对业务数据求值命中即走对应边，全不中走默认边，无默认边实例异常终止
 */
@Component
public class ConditionNodeHandler implements FlowNodeHandler {
    @Override
    public String type() {
        return FlowConst.TYPE_CONDITION;
    }

    @Override
    public String displayName() {
        return "条件分支";
    }

    @Override
    public String group() {
        return "分支节点";
    }

    @Override
    public List<FlowNodeTypeMeta.PropMeta> propertySchema() {
        return List.of(new FlowNodeTypeMeta.PropMeta("conditions", "分支条件", "json"),
                new FlowNodeTypeMeta.PropMeta("defaultEdgeId", "默认分支", "text"));
    }

    @Override
    public void advance(FlowNodeContext ctx) {
        var node = ctx.node();
        var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Condition.class);
        AssertUtils.notNull(props, "条件节点[" + node.getName() + "]缺少配置");
        var row = ctx.bizDataService().readInstanceFormData(ctx.instance().getModelId(), ctx.instance().getDataId(),
                ctx.instance().getId()).data();
        AssertUtils.notNull(row, "业务数据不存在，无法评估条件");
        var hitEdgeId = FlowStaticSupport.resolveConditionEdge(props, row, ctx.buildConditionVars(ctx.prevActor()),
                node.getName(), false);
        if (StringUtils.isEmpty(hitEdgeId)) {
            ctx.addNodeInstance(FlowConst.NODE_REJECTED);
            ctx.failInstance("条件分支全部不中且未配置默认分支");
            return;
        }
        var edge = ListUtils.isEmpty(ctx.def().getEdges()) ? null : ctx.def().getEdges().stream()
                .filter(e -> hitEdgeId.equals(e.getId()) && node.getId().equals(e.getSourceNodeId()))
                .findFirst().orElse(null);
        AssertUtils.notNull(edge, "条件分支指向的出边不存在");
        ctx.addNodeInstance(FlowConst.NODE_COMPLETED);
        ctx.moveTo(edge, ctx.prevActor());
    }

    @Override
    public void probe(FlowProbeContext ctx) {
        var props = FlowNodeProps.convert(ctx.node().getProperties(), FlowNodeProps.Condition.class);
        if (props == null) {
            return;
        }
        var edgeId = FlowStaticSupport.resolveConditionEdge(props, ctx.row(), ctx.flowVars(),
                ctx.node().getName(), ctx.lenient());
        if (StringUtils.isEmpty(edgeId)) {
            return;
        }
        var sourceId = ctx.node().getId();
        var edge = ListUtils.isEmpty(ctx.def().getEdges()) ? null : ctx.def().getEdges().stream()
                .filter(e -> edgeId.equals(e.getId()) && sourceId.equals(e.getSourceNodeId()))
                .findFirst().orElse(null);
        ctx.proceedTo(edge == null ? null : edge.getTargetNodeId());
    }

    @Override
    public List<FlowRefScanner.RefHit> refs(FlowNode node) {
        var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Condition.class);
        if (props == null || props.getConditions() == null) {
            return List.of();
        }
        var collector = new FlowRefCollector(node);
        for (var branch : props.getConditions()) {
            if (branch != null) {
                collector.add(FlowRefScanner.RefSource.EXPRESSION, branch.getExpression());
            }
        }
        return collector.build();
    }
}

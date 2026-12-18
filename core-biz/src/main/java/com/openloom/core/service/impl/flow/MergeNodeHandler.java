package com.openloom.core.service.impl.flow;

import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.SysFlowNodeInstanceEntity;
import com.openloom.core.domain.flow.SysFlowTokenEntity;
import com.openloom.core.domain.flow.definition.FlowEdge;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import org.noear.solon.annotation.Component;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;

/**
 * 聚合节点：令牌停靠，按策略（all/any/count）与入边过滤（all/activated）判定是否放行；
 * 放行时首个到达令牌继续推进，其余停靠令牌消耗
 */
@Component
public class MergeNodeHandler implements FlowNodeHandler {
    @Override
    public String type() {
        return FlowConst.TYPE_MERGE;
    }

    @Override
    public String displayName() {
        return "聚合";
    }

    @Override
    public String group() {
        return "分支节点";
    }

    @Override
    public List<FlowNodeTypeMeta.PropMeta> propertySchema() {
        return List.of(new FlowNodeTypeMeta.PropMeta("strategy", "聚合策略", "select"),
                new FlowNodeTypeMeta.PropMeta("edgeFilter", "入边过滤", "select"),
                new FlowNodeTypeMeta.PropMeta("count", "汇聚条数", "number"));
    }

    @Override
    public void advance(FlowNodeContext ctx) {
        var node = ctx.node();
        if (supersededBySibling(ctx)) {
            //同一分叉组的兄弟分支已放行过本节点：迟到令牌直接消耗，避免下游被二次推进
            ctx.consumeToken(ctx.tokenId());
            ctx.refreshCurrentNodes();
            return;
        }
        //停靠当前令牌后统一统计到达数（含当前令牌）
        ctx.db().updatable(SysFlowTokenEntity.class)
                .setColumns(t -> t.state().set(FlowConst.TOKEN_MERGE_WAIT))
                .whereById(ctx.tokenId()).executeRows();
        ctx.token().setState(FlowConst.TOKEN_MERGE_WAIT);
        var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Merge.class);
        var strategy = props == null || StringUtils.isEmpty(props.getStrategy()) ? "all" : props.getStrategy();
        var edgeFilter = props == null || StringUtils.isEmpty(props.getEdgeFilter()) ? "all" : props.getEdgeFilter();
        var arrived = ctx.db().queryable(SysFlowTokenEntity.class)
                .where(t -> t.instanceId().eq(ctx.instance().getId()))
                .where(t -> t.nodeId().eq(node.getId()))
                .where(t -> t.state().eq(FlowConst.TOKEN_MERGE_WAIT))
                .toList();
        int need;
        if ("any".equals(strategy)) {
            need = 1;
        } else if ("count".equals(strategy)) {
            AssertUtils.isTrue(props.getCount() != null && props.getCount() > 0,
                    "聚合节点[" + node.getName() + "]未配置有效的汇聚条数");
            need = props.getCount();
        } else {
            var inEdges = ctx.def().inEdges(node.getId());
            if ("activated".equals(edgeFilter)) {
                //已激活入边 = 所有到达令牌激活边并集 ∩ 本节点入边（未到达的分支不计入等待）
                var inEdgeIds = inEdges.stream().map(FlowEdge::getId).toList();
                var activatedUnion = new HashSet<String>();
                arrived.forEach(t -> activatedUnion.addAll(ctx.parseActivatedEdges(t.getActivatedEdges())));
                need = (int) inEdgeIds.stream().filter(activatedUnion::contains).count();
            } else {
                need = inEdges.size();
            }
            need = Math.max(need, 1);
        }
        if (arrived.size() < need) {
            ctx.addNodeInstance(FlowConst.NODE_RUNNING);
            ctx.refreshCurrentNodes();
            return;
        }
        //放行：当前令牌继续推进，其余停靠令牌消耗；本节点之前到达轮次的运行中记录一并关闭
        for (var other : arrived) {
            if (!other.getId().equals(ctx.tokenId())) {
                ctx.consumeToken(other.getId());
            }
        }
        ctx.db().updatable(SysFlowNodeInstanceEntity.class)
                .setColumns(ni -> {
                    ni.state().set(FlowConst.NODE_COMPLETED);
                    ni.endTime().set(LocalDateTime.now());
                })
                .where(ni -> ni.instanceId().eq(ctx.instance().getId()))
                .where(ni -> ni.nodeId().eq(node.getId()))
                .where(ni -> ni.state().eq(FlowConst.NODE_RUNNING))
                .executeRows();
        ctx.db().updatable(SysFlowTokenEntity.class)
                .setColumns(t -> t.state().set(FlowConst.TOKEN_RUNNING))
                .whereById(ctx.tokenId()).executeRows();
        ctx.token().setState(FlowConst.TOKEN_RUNNING);
        ctx.addNodeInstance(FlowConst.NODE_COMPLETED);
        ctx.moveAlongFirstEdge(null);
    }

    /**
     * 判断同一分叉组的兄弟分支是否已在本次运行中放行过本节点。
     * <p>聚合策略为 any/count 或 all+activated 时，首个分支到达即可放行；随后到达的兄弟令牌
     * 若不拦截会再次放行，导致下游节点与流程实例被重复推进。令牌的分叉标记记录了它所属的
     * 并行分叉组，兄弟令牌共享同一标记；环回产生的新令牌带新分叉标记，不会误判。</p>
     *
     * @param ctx 节点上下文
     * @return true=本节点已由兄弟分支放行，当前令牌应直接消耗
     */
    private boolean supersededBySibling(FlowNodeContext ctx) {
        var mine = FlowConst.forkMarks(
                ctx.parseActivatedEdges(ctx.token() == null ? null : ctx.token().getActivatedEdges()));
        if (mine.isEmpty()) {
            return false;
        }
        var completed = ctx.db().queryable(SysFlowNodeInstanceEntity.class)
                .where(ni -> ni.instanceId().eq(ctx.instance().getId()))
                .where(ni -> ni.nodeId().eq(ctx.node().getId()))
                .where(ni -> ni.state().eq(FlowConst.NODE_COMPLETED))
                .where(ni -> ni.tokenId().isNotNull())
                .orderBy(ni -> ni.id().desc())
                .toList();
        if (completed.isEmpty()) {
            return false;
        }
        var latest = completed.getFirst();
        if (latest.getTokenId() == null || latest.getTokenId().equals(ctx.tokenId())) {
            return false;
        }
        var triggers = ctx.db().queryable(SysFlowTokenEntity.class)
                .whereById(latest.getTokenId())
                .toList();
        for (var trigger : triggers) {
            if (latest.getTokenId().equals(trigger.getId())) {
                var siblingMarks = FlowConst.forkMarks(ctx.parseActivatedEdges(trigger.getActivatedEdges()));
                return !java.util.Collections.disjoint(mine, siblingMarks);
            }
        }
        return false;
    }
}

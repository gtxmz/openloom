package com.openloom.core.service.impl.flow;

import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.SysFlowNodeInstanceEntity;
import com.openloom.core.domain.flow.SysFlowTokenEntity;
import com.openloom.core.domain.flow.definition.FlowNode;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.domain.flow.definition.FlowRefCollector;
import com.openloom.core.domain.flow.definition.FlowRefScanner;
import org.noear.solon.annotation.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 子流程节点：按配置触发子流程（可跨业务），子数据独立创建/复用并落地映射；
 * sync 父令牌停靠等待子完成，async 触发即走；触发失败回退至上游人工节点
 */
@Component
public class SubprocessNodeHandler implements FlowNodeHandler {
    @Override
    public String type() {
        return FlowConst.TYPE_SUBPROCESS;
    }

    @Override
    public String displayName() {
        return "子流程";
    }

    @Override
    public String group() {
        return "自动化节点";
    }

    @Override
    public List<FlowNodeTypeMeta.PropMeta> propertySchema() {
        return List.of(new FlowNodeTypeMeta.PropMeta("definitionId", "子工作流", "text"),
                new FlowNodeTypeMeta.PropMeta("mode", "执行方式", "select"),
                new FlowNodeTypeMeta.PropMeta("initiatorType", "发起人", "select"),
                new FlowNodeTypeMeta.PropMeta("initiatorAccount", "固定发起人账号", "text"),
                new FlowNodeTypeMeta.PropMeta("inputMapping", "输入映射", "json"),
                new FlowNodeTypeMeta.PropMeta("outputMapping", "输出映射", "json"));
    }

    @Override
    public void advance(FlowNodeContext ctx) {
        var node = ctx.node();
        var nodeInstance = ctx.addNodeInstance(FlowConst.NODE_RUNNING);
        try {
            var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Subprocess.class);
            AssertUtils.isTrue(props != null && StringUtils.isNotEmpty(props.getDefinitionId()),
                    "子流程节点[" + node.getName() + "]未配置工作流");
            Long subWorkflowId;
            try {
                subWorkflowId = Long.valueOf(props.getDefinitionId().trim());
            } catch (NumberFormatException e) {
                throw new ArgumentException("子流程工作流ID格式不合法[" + props.getDefinitionId() + "]");
            }
            var subWorkflow = ctx.bizDesignService().getWorkflowById(subWorkflowId);
            AssertUtils.notNull(subWorkflow, "子流程工作流不存在");
            AssertUtils.isTrue(Boolean.TRUE.equals(subWorkflow.getPublished()), "子流程工作流未发布");
            var sync = !FlowConst.SUBPROCESS_MODE_ASYNC.equals(props.getMode());
            var initiatorId = ctx.subprocessInitiatorId(props);
            var child = ctx.findReusableChild();
            var subTitle = ctx.instance().getTitle() + "-" + node.getName();
            var subInstanceId = child == null
                    ? ctx.createChildForNode(props, subWorkflow, subTitle, initiatorId, sync)
                    : ctx.reuseChildForNode(props, child, sync);
            //子流程可能已同步结束（令牌已恢复并推进），仅在仍处子流程中时补写子实例ID
            ctx.db().updatable(SysFlowTokenEntity.class)
                    .setColumns(t -> t.subInstanceId().set(subInstanceId))
                    .where(t -> t.id().eq(ctx.tokenId()))
                    .where(t -> t.state().eq(FlowConst.TOKEN_SUBPROCESS))
                    .executeRows();
            ctx.addRecord(FlowConst.ACTION_SUBPROCESS_TRIGGER, initiatorId, "触发子流程[" + subTitle + "]", null);
            if (sync) {
                ctx.refreshCurrentNodes();
                return;
            }
            //async：触发即走，关闭子流程节点记录并沿出边推进（子实例独立运行，完成时回写输出）
            ctx.db().updatable(SysFlowNodeInstanceEntity.class)
                    .setColumns(ni -> {
                        ni.state().set(FlowConst.NODE_COMPLETED);
                        ni.endTime().set(LocalDateTime.now());
                    })
                    .whereById(nodeInstance.getId()).executeRows();
            ctx.moveAlongFirstEdge(initiatorId);
        } catch (Exception e) {
            ctx.rollbackFromSubprocess(nodeInstance, e);
        }
    }

    @Override
    public List<FlowRefScanner.RefHit> refs(FlowNode node) {
        var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Subprocess.class);
        if (props == null) {
            return List.of();
        }
        //inputMapping 键=子侧、值=父侧；outputMapping 键=父侧、值=子侧。只收父侧字段：
        //子侧字段属于子流程业务，与本业务字段增删改名无因果关系
        var collector = new FlowRefCollector(node);
        if (props.getInputMapping() != null) {
            collector.addAll(FlowRefScanner.RefSource.MAPPING, List.copyOf(props.getInputMapping().values()));
        }
        if (props.getOutputMapping() != null) {
            collector.addAll(FlowRefScanner.RefSource.MAPPING, List.copyOf(props.getOutputMapping().keySet()));
        }
        return collector.build();
    }
}

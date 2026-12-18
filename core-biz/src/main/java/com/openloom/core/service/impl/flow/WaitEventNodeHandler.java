package com.openloom.core.service.impl.flow;

import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import org.noear.solon.annotation.Component;

import java.util.List;

/**
 * 等待事件节点：令牌停靠直至外部触发同名事件
 */
@Component
public class WaitEventNodeHandler implements FlowNodeHandler {
    @Override
    public String type() {
        return FlowConst.TYPE_WAIT_EVENT;
    }

    @Override
    public String displayName() {
        return "等待事件";
    }

    @Override
    public String group() {
        return "自动化节点";
    }

    @Override
    public List<FlowNodeTypeMeta.PropMeta> propertySchema() {
        return List.of(new FlowNodeTypeMeta.PropMeta("eventName", "事件名称", "text"));
    }

    @Override
    public void advance(FlowNodeContext ctx) {
        var props = FlowNodeProps.convert(ctx.node().getProperties(), FlowNodeProps.WaitEvent.class);
        AssertUtils.isTrue(props != null && StringUtils.isNotEmpty(props.getEventName()),
                "等待事件节点[" + ctx.node().getName() + "]未配置事件名称");
        ctx.db().updatable(com.openloom.core.domain.flow.SysFlowTokenEntity.class)
                .setColumns(t -> {
                    t.state().set(FlowConst.TOKEN_WAITING_EVENT);
                    t.waitingEvent().set(props.getEventName());
                })
                .whereById(ctx.tokenId()).executeRows();
        ctx.token().setState(FlowConst.TOKEN_WAITING_EVENT);
        ctx.token().setWaitingEvent(props.getEventName());
        ctx.addNodeInstance(FlowConst.NODE_RUNNING);
        ctx.refreshCurrentNodes();
    }
}

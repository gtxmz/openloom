package com.openloom.core.service.impl.flow;

import com.openloom.core.domain.flow.FlowConst;
import org.noear.solon.annotation.Component;

/**
 * 作废节点：留痕后实例作废。令牌自然推进与人工手动作废直达共用（后者无令牌，tokenId 显式传入）
 */
@Component
public class VoidNodeHandler implements FlowNodeHandler {
    @Override
    public String type() {
        return FlowConst.TYPE_VOID;
    }

    @Override
    public String displayName() {
        return "作废";
    }

    @Override
    public String group() {
        return "基础节点";
    }

    @Override
    public void advance(FlowNodeContext ctx) {
        ctx.addNodeInstance(FlowConst.NODE_COMPLETED, ctx.tokenId());
        ctx.addRecord(FlowConst.ACTION_VOID, null, "流程在作废节点终止", null);
        ctx.finishInstance(FlowConst.STATE_VOIDED);
    }
}

package com.openloom.core.service.impl.flow;

import com.openloom.core.domain.flow.FlowConst;
import org.noear.solon.annotation.Component;

/**
 * 结束节点：消耗令牌，无存活令牌时实例通过
 */
@Component
public class EndNodeHandler implements FlowNodeHandler {
    @Override
    public String type() {
        return FlowConst.TYPE_END;
    }

    @Override
    public String displayName() {
        return "结束";
    }

    @Override
    public String group() {
        return "基础节点";
    }

    @Override
    public void advance(FlowNodeContext ctx) {
        ctx.consumeToken(ctx.tokenId());
        ctx.addNodeInstance(FlowConst.NODE_COMPLETED);
        if (ctx.countAliveTokens() > 0) {
            //并行分支之一到达结束，其余分支继续；在途当前节点名清单不变（结束节点仅终态时写入）
            return;
        }
        ctx.finishInstance(FlowConst.STATE_APPROVED);
    }
}

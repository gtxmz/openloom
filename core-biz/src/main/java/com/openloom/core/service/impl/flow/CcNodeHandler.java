package com.openloom.core.service.impl.flow;

import com.openloom.common.domain.common.BusinessType;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;

import java.util.List;
import java.util.Map;

/**
 * 抄送节点：解析抄送人、物化抄送记录并通知后自动前进；无接收人时自动跳过
 */
@Component
@Slf4j
public class CcNodeHandler implements FlowNodeHandler {
    @Override
    public String type() {
        return FlowConst.TYPE_CC;
    }

    @Override
    public String displayName() {
        return "抄送";
    }

    @Override
    public String group() {
        return "自动化节点";
    }

    @Override
    public List<FlowNodeTypeMeta.PropMeta> propertySchema() {
        return List.of(new FlowNodeTypeMeta.PropMeta("customRecipients", "抄送人", "json"),
                new FlowNodeTypeMeta.PropMeta("notifyMethod", "通知方式", "json"));
    }

    @Override
    public void advance(FlowNodeContext ctx) {
        var node = ctx.node();
        var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Cc.class);
        var userIds = props == null
                ? List.<Long>of()
                : ctx.assigneeResolver().resolveCustomMembers(props.getCustomRecipients());
        ctx.addNodeInstance(FlowConst.NODE_COMPLETED);
        String extra = null;
        if (ListUtils.isNotEmpty(userIds)) {
            ctx.materializeCc(node.getId(), userIds);
            if (props != null && ListUtils.isNotEmpty(props.getNotifyMethod())
                    && (props.getNotifyMethod().contains("email") || props.getNotifyMethod().contains("sms"))) {
                log.warn("流程[{}]抄送节点[{}]配置了邮件/短信通知，无对应通道，已降级为站内信",
                        ctx.instance().getId(), node.getName());
                extra = JsonUtils.serialize(Map.of("degraded", "email/sms通道不可用，已降级站内信"));
            }
            ctx.addRecord(FlowConst.ACTION_CC, null, "节点抄送", extra);
            ctx.publishTaskEvent(BusinessType.UPDATE, FlowConst.ACTION_CC, null, null, null);
            ctx.scriptAssistant().sendSiteMessage(userIds,
                    "抄送: " + ctx.instance().getTitle(),
                    "流程[" + ctx.instance().getTitle() + "]在节点[" + node.getName() + "]抄送给您，请知悉",
                    ctx.detailRoutePath());
        } else {
            ctx.addRecord(FlowConst.ACTION_CC, null, "抄送节点未配置接收人，自动跳过", null);
        }
        ctx.moveAlongFirstEdge(null);
    }

    @Override
    public void probe(FlowProbeContext ctx) {
        ctx.proceedTo(ctx.firstEdgeTarget());
    }
}

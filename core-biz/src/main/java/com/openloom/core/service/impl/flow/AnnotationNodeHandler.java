package com.openloom.core.service.impl.flow;

import com.openloom.core.domain.flow.FlowConst;
import org.noear.solon.annotation.Component;

/**
 * 备注节点：纯展示，引擎沿首条出边直接通过
 */
@Component
public class AnnotationNodeHandler implements FlowNodeHandler {
    @Override
    public String type() {
        return FlowConst.TYPE_ANNOTATION;
    }

    @Override
    public String displayName() {
        return "备注";
    }

    @Override
    public String group() {
        return "基础节点";
    }

    @Override
    public void advance(FlowNodeContext ctx) {
        ctx.moveAlongFirstEdge();
    }

    @Override
    public void probe(FlowProbeContext ctx) {
        ctx.proceedTo(ctx.firstEdgeTarget());
    }
}

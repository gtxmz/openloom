package com.openloom.core.service.impl.flow;

import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.definition.FlowNode;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.domain.flow.definition.FlowRefCollector;
import com.openloom.core.domain.flow.definition.FlowRefScanner;
import org.noear.solon.annotation.Component;

import java.util.List;

/**
 * 开始节点：发起入口，沿首条出边推进；表单可编辑并承载字段权限与删除策略
 */
@Component
public class StartNodeHandler implements FlowNodeHandler {
    @Override
    public String type() {
        return FlowConst.TYPE_START;
    }

    @Override
    public String displayName() {
        return "开始";
    }

    @Override
    public String group() {
        return "基础节点";
    }

    @Override
    public List<FlowNodeTypeMeta.PropMeta> propertySchema() {
        return List.of(new FlowNodeTypeMeta.PropMeta("formFields", "可编辑字段", "json"),
                new FlowNodeTypeMeta.PropMeta("fieldPerm", "字段权限", "json"),
                new FlowNodeTypeMeta.PropMeta("initiatorScope", "发起人范围", "json"),
                new FlowNodeTypeMeta.PropMeta("deletePolicy", "删除策略", "select"),
                new FlowNodeTypeMeta.PropMeta("deleteDataOnCancel", "同步删除业务数据", "boolean"));
    }

    @Override
    public void advance(FlowNodeContext ctx) {
        ctx.moveAlongFirstEdge();
    }

    @Override
    public void probe(FlowProbeContext ctx) {
        ctx.proceedTo(ctx.firstEdgeTarget());
    }

    @Override
    public boolean startNode() {
        return true;
    }

    @Override
    public boolean formEditable() {
        return true;
    }

    @Override
    public List<String> editableFields(FlowNode node) {
        var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Start.class);
        return props == null ? null : props.getFormFields();
    }

    @Override
    public FlowNodeProps.FieldPerm fieldPerm(FlowNode node) {
        var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Start.class);
        return props == null ? null : props.getFieldPerm();
    }

    @Override
    public List<FlowRefScanner.RefHit> refs(FlowNode node) {
        var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Start.class);
        return props == null ? List.of()
                : new FlowRefCollector(node).addAll(FlowRefScanner.RefSource.FORM_FIELD, props.getFormFields()).build();
    }
}

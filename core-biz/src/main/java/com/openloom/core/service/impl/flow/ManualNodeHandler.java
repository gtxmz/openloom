package com.openloom.core.service.impl.flow;

import com.openloom.common.domain.common.BusinessType;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.core.domain.flow.FieldPermEvaluator;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.FlowPrevAssigneeDTO;
import com.openloom.core.domain.flow.definition.FlowNode;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.domain.flow.definition.FlowRefCollector;
import com.openloom.core.domain.flow.definition.FlowRefScanner;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;

import java.util.List;

/**
 * 人工审批节点：解析审批人并建待办+通知，令牌停靠直至完成条件满足；
 * 审批人解析为空时按节点配置跳过放行或报错回滚
 */
@Component
@Slf4j
public class ManualNodeHandler implements FlowNodeHandler {
    @Override
    public String type() {
        return FlowConst.TYPE_MANUAL;
    }

    @Override
    public String displayName() {
        return "人工审批";
    }

    @Override
    public String group() {
        return "人工节点";
    }

    @Override
    public List<FlowNodeTypeMeta.PropMeta> propertySchema() {
        return List.of(new FlowNodeTypeMeta.PropMeta("assigneeType", "审批人来源", "select"),
                new FlowNodeTypeMeta.PropMeta("customAssignees", "自定义审批人", "json"),
                new FlowNodeTypeMeta.PropMeta("modelFieldId", "人员字段", "text"),
                new FlowNodeTypeMeta.PropMeta("approvalMode", "审批方式", "select"),
                new FlowNodeTypeMeta.PropMeta("completionCondition", "完成条件", "json"),
                new FlowNodeTypeMeta.PropMeta("permissions", "操作权限", "json"),
                new FlowNodeTypeMeta.PropMeta("formFields", "可编辑字段", "json"),
                new FlowNodeTypeMeta.PropMeta("fieldPerm", "字段权限", "json"),
                new FlowNodeTypeMeta.PropMeta("timeout", "超时配置", "json"),
                new FlowNodeTypeMeta.PropMeta("emptyAssigneeAction", "无审批人处理", "select"),
                new FlowNodeTypeMeta.PropMeta("allowReject", "允许退回", "boolean"),
                new FlowNodeTypeMeta.PropMeta("allowMultiple", "允许多人", "boolean"),
                new FlowNodeTypeMeta.PropMeta("prevAssigneeScope", "上一节点指定范围", "json"));
    }

    @Override
    public void advance(FlowNodeContext ctx) {
        var node = ctx.node();
        var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Manual.class);
        AssertUtils.notNull(props, "人工节点[" + node.getName() + "]缺少配置");
        //「由上一节点指定人员」：消费本次提交携带的该节点预置处理人（一次性，不落库）
        var presetIds = ctx.presetAssignees() == null ? null : ctx.presetAssignees().get(node.getId());
        var assignees = ctx.assigneeResolver().resolve(props, ctx.instance(), ctx.prevActor(), presetIds, node.getName());
        if (ListUtils.isEmpty(assignees)) {
            if (!FlowConst.EMPTY_ASSIGNEE_SKIP.equals(props.getEmptyAssigneeAction())) {
                //报错（缺省）：抛出让调用方事务整体回滚，流程停在操作前状态、无留痕无通知
                log.warn("[flow]实例[{}]节点[{}]未匹配到审批人，按配置报错回滚", ctx.instance().getId(), node.getName());
                throw new BusinessException("人工节点[" + node.getName() + "]未匹配到审批人");
            }
            //跳过：节点自动放行，并站内信告知发起人（避免流程静默卡死）
            ctx.addNodeInstance(FlowConst.NODE_SKIPPED);
            ctx.addRecord(FlowConst.ACTION_SKIP, null, "未解析到审批人，节点自动跳过", null);
            ctx.scriptAssistant().sendSiteMessage(List.of(ctx.instance().getInitiatorId()),
                    "流程提醒: " + ctx.instance().getTitle(),
                    "流程[" + ctx.instance().getTitle() + "]的节点[" + node.getName() + "]未解析到审批人，已自动跳过",
                    ctx.detailRoutePath());
            ctx.publishInstanceEvent(BusinessType.UPDATE, FlowConst.ACTION_SKIP, null);
            ctx.moveAlongFirstEdge(ctx.prevActor());
            return;
        }
        ctx.createManualRound(assignees, props);
        ctx.refreshCurrentNodes();
    }

    @Override
    public void probe(FlowProbeContext ctx) {
        var props = FlowNodeProps.convert(ctx.node().getProperties(), FlowNodeProps.Manual.class);
        if (props == null || !FlowConst.ASSIGNEE_TYPE_PREV.equals(props.getAssigneeType())) {
            return;
        }
        var item = new FlowPrevAssigneeDTO();
        item.setNodeId(ctx.node().getId());
        item.setNodeName(ctx.node().getName());
        item.setAllowMultiple(Boolean.TRUE.equals(props.getAllowMultiple()));
        var scope = props.getPrevAssigneeScope();
        //范围全空不下发（前端据此不展示范围提示、不过滤）；非空范围按当前环境把编码解析为ID
        item.setScope(scope == null || !scope.hasAny() ? null : ctx.resolveScopeIds(scope));
        item.setPrevScopeTip(Boolean.TRUE.equals(props.getPrevScopeTip()));
        ctx.collect(item);
    }

    @Override
    public boolean manualNode() {
        return true;
    }

    @Override
    public boolean formEditable() {
        return true;
    }

    @Override
    public List<String> editableFields(FlowNode node) {
        var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Manual.class);
        return props == null ? null : props.getFormFields();
    }

    @Override
    public FlowNodeProps.FieldPerm fieldPerm(FlowNode node) {
        var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Manual.class);
        return props == null ? null : props.getFieldPerm();
    }

    @Override
    public FlowNodeProps.Manual manualProps(FlowNode node) {
        return FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Manual.class);
    }

    @Override
    public List<FlowRefScanner.RefHit> refs(FlowNode node) {
        var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Manual.class);
        if (props == null) {
            return List.of();
        }
        var collector = new FlowRefCollector(node);
        //不校验 assigneeType：modelFieldId 一旦写入就留在节点属性里，即便审批人来源已改走自定义，配置仍指向该字段
        collector.add(FlowRefScanner.RefSource.FIELD_ID, props.getModelFieldId());
        collector.addAll(FlowRefScanner.RefSource.FORM_FIELD, props.getFormFields());
        var perm = props.getFieldPerm();
        if (perm != null && perm.getRules() != null) {
            for (var rule : perm.getRules()) {
                if (rule == null) {
                    continue;
                }
                //fieldKey 也可能是子模型的 code（子表整表级控制），查询侧会同时比对子模型 code 集合
                collector.add(FlowRefScanner.RefSource.PERM_KEY, rule.getFieldKey());
                collectConditionRefs(rule.getWhen(), collector);
            }
        }
        return collector.build();
    }

    /**
     * 递归收集条件组里的字段引用（叶子条件的 fieldKey，以及 valueType=FIELD 时被比较的另一个字段）
     */
    private static void collectConditionRefs(FlowNodeProps.ConditionGroup group, FlowRefCollector collector) {
        if (group == null) {
            return;
        }
        if (group.getItems() != null) {
            for (var item : group.getItems()) {
                if (item == null) {
                    continue;
                }
                collector.add(FlowRefScanner.RefSource.PERM_KEY, item.getFieldKey());
                //只有 valueType=FIELD 时 value 才是字段名；CONST 或缺省下它是用户填的字面量，记进来会把「1000」当字段
                if (FieldPermEvaluator.VALUE_TYPE_FIELD.equalsIgnoreCase(item.getValueType())
                        && item.getValue() instanceof String text) {
                    collector.add(FlowRefScanner.RefSource.PERM_KEY, text);
                }
            }
        }
        if (group.getGroups() != null) {
            for (var child : group.getGroups()) {
                collectConditionRefs(child, collector);
            }
        }
    }
}

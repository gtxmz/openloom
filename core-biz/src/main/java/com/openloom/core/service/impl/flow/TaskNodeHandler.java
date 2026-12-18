package com.openloom.core.service.impl.flow;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.common.exception.ConcurrentModifyException;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;

import java.util.LinkedHashMap;
import java.util.List;

/**
 * 代码任务节点：顺序执行节点勾选的业务脚本（可写回表单数据）；脚本异常令事务整体回滚，
 * 未勾选脚本时跳过节点直接前进
 */
@Component
@Slf4j
public class TaskNodeHandler implements FlowNodeHandler {
    @Override
    public String type() {
        return FlowConst.TYPE_TASK;
    }

    @Override
    public String displayName() {
        return "代码任务";
    }

    @Override
    public String group() {
        return "自动化节点";
    }

    @Override
    public List<FlowNodeTypeMeta.PropMeta> propertySchema() {
        return List.of(new FlowNodeTypeMeta.PropMeta("scriptIds", "业务脚本", "json"));
    }

    @Override
    public void advance(FlowNodeContext ctx) {
        var node = ctx.node();
        var props = FlowNodeProps.convert(node.getProperties(), FlowNodeProps.Task.class);
        var scriptIds = props == null ? null : props.getScriptIds();
        if (ListUtils.isEmpty(scriptIds)) {
            ctx.addNodeInstance(FlowConst.NODE_SKIPPED);
            ctx.moveAlongFirstEdge(null);
            return;
        }
        var nodeInstance = ctx.addNodeInstance(FlowConst.NODE_RUNNING);
        //编辑流程渠道读暂存值：办理期间暂存即工作副本
        var formData = ctx.bizDataService().readInstanceFormData(ctx.instance().getModelId(),
                ctx.instance().getDataId(), ctx.instance().getId());
        var row = formData.data();
        AssertUtils.notNull(row, "业务数据不存在");
        //基线版本必须在脚本执行前取：脚本持有 data 的可变引用，可能改动其中任意键
        var version = formData.version();
        var data = new LinkedHashMap<>(row);
        try {
            //节点属性存的是字符串ID（定义JSON），执行器按Long精确加载
            var ids = scriptIds.stream().map(ref -> Long.valueOf(ref.trim())).toList();
            ctx.scriptExecutor().runTaskScripts(ids, ctx.instance().getBusinessId(),
                    ctx.instance().getModelId(), ctx.instance().getDataId(), ctx.instance().getId(),
                    node.getId(), data);
            //脚本可能修改了 data，回存（编辑流程渠道只合并进暂存；白名单过滤由 bizDataService 处理）
            ctx.bizDataService().writeInstanceFormData(ctx.instance().getModelId(),
                    ctx.instance().getDataId(), ctx.instance().getId(), data, version, null);
        } catch (ConcurrentModifyException e) {
            //并发冲突不是脚本错误：回滚后抛给调用方，不能把实例判死
            throw e;
        } catch (BusinessException e) {
            //脚本校验/执行失败信息已带脚本名与处置提示，直接透传
            throw e;
        } catch (Exception e) {
            //其他异常：抛出令调用方事务整体回滚——流程停在当前人工节点、报错返回提交人，
            //脚本内 db 直写一并回滚；不把实例判死、不写办理记录（任务节点不出现在处理意见）
            log.error("流程任务节点脚本执行异常: 实例[{}]节点[{}]", ctx.instance().getId(), node.getName(), e);
            throw new BusinessException("任务节点[" + node.getName() + "]执行异常: " + e.getMessage());
        }
        ctx.completeNodeInstance(nodeInstance.getId());
        ctx.moveAlongFirstEdge(null);
    }

    @Override
    public void probe(FlowProbeContext ctx) {
        ctx.proceedTo(ctx.firstEdgeTarget());
    }
}

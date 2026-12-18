package com.openloom.core.service.impl.flow;

import com.openloom.core.domain.flow.definition.FlowNode;
import com.openloom.core.domain.flow.definition.FlowDefinition;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.domain.flow.FlowPrevAssigneeDTO;

import java.util.List;
import java.util.Map;

/**
 * 提交前处理人探测上下文：只读模拟令牌推进，不落库
 */
public class FlowProbeContext {
    private final FlowAssigneeProbeService probeService;
    private final FlowDefinition def;
    private final FlowNode node;
    private final Map<String, Object> row;
    private final Map<String, Object> flowVars;
    private final boolean lenient;
    private final List<FlowPrevAssigneeDTO> result;
    private final int hops;

    FlowProbeContext(FlowAssigneeProbeService probeService, FlowDefinition def, FlowNode node, Map<String, Object> row,
                     Map<String, Object> flowVars, boolean lenient, List<FlowPrevAssigneeDTO> result, int hops) {
        this.probeService = probeService;
        this.def = def;
        this.node = node;
        this.row = row;
        this.flowVars = flowVars;
        this.lenient = lenient;
        this.result = result;
        this.hops = hops;
    }

    public FlowDefinition def() {
        return def;
    }

    public FlowNode node() {
        return node;
    }

    public Map<String, Object> row() {
        return row;
    }

    public Map<String, Object> flowVars() {
        return flowVars;
    }

    public boolean lenient() {
        return lenient;
    }

    /**
     * 模拟推进到指定节点（null 表示终止该路径）
     *
     * @param nodeId 目标节点ID
     */
    public void proceedTo(String nodeId) {
        probeService.probeAdvance(def, nodeId, row, flowVars, lenient, result, hops + 1);
    }

    /**
     * 当前节点首条出边的目标节点ID（无出边返回 null）
     *
     * @return 目标节点ID或 null
     */
    public String firstEdgeTarget() {
        return probeService.firstEdgeTarget(def, node);
    }

    /**
     * 把人员范围配置的业务编码解析为当前环境的组织ID
     *
     * @param scope 人员范围配置
     * @return 解析后的范围
     */
    public FlowPrevAssigneeDTO.Scope resolveScopeIds(FlowNodeProps.PrevAssigneeScope scope) {
        return probeService.resolveScopeIds(scope);
    }

    /**
     * 收集一条探测结果
     *
     * @param item 处理人探测项
     */
    public void collect(FlowPrevAssigneeDTO item) {
        result.add(item);
    }
}

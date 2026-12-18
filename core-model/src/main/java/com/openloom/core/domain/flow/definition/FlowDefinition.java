package com.openloom.core.domain.flow.definition;

import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.core.domain.flow.FlowConst;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 工作流定义（对齐前端 WorkflowEditor/types.ts 的 WorkflowDefinition，引擎只关心节点与连线）
 */
@Data
public class FlowDefinition {
    /**
     * 全类型通用的展示属性白名单：节点尺寸由设计器 resize 写入 properties，引擎零依赖，变更不算结构变化
     */
    private static final Set<String> COMMON_DISPLAY_KEYS = Set.of("width", "height");
    /**
     * 各节点类型可实时生效的配置项白名单：版本行写入校验与结构比较时，
     * properties 中这些 key 的变更视为配置而非结构（其余 key 变更均视为结构变化）
     */
    private static final Map<String, Set<String>> CONFIG_KEYS = Map.of(
            FlowConst.TYPE_MANUAL, Set.of("assigneeType", "assignees", "customAssignees", "modelFieldId", "emptyAssigneeAction",
                    "approvalMode", "completionCondition", "permissions", "formFields", "fieldPerm", "pcView", "mobileView", "timeout",
                    "allowReject", "allowMultiple", "prevAssigneeScope", "prevScopeTip", "levelAscend", "levelAscendThreshold"),
            FlowConst.TYPE_CC, Set.of("recipients", "customRecipients", "notifyMethod", "pcView", "mobileView"),
            FlowConst.TYPE_START, Set.of("formFields", "fieldPerm", "initiatorScope", "pcView", "mobileView", "deletePolicy",
                    "deleteDataOnCancel"),
            FlowConst.TYPE_SUBPROCESS, Set.of("pcView", "mobileView"),
            FlowConst.TYPE_PARALLEL, Set.of("description"),
            FlowConst.TYPE_VOID, Set.of("reason"));
    /**
     * 条件分支项中的配置键：分支表达式/标签/ID 变更只影响"今后到达该节点"的路由，不算结构变化；
     * 分支的 edgeId（分支→边绑定）保留在结构中参与比较
     */
    private static final Set<String> CONDITION_BRANCH_CONFIG_KEYS = Set.of("id", "label", "expression");
    /**
     * 节点列表
     */
    private List<FlowNode> nodes;
    /**
     * 连线列表
     */
    private List<FlowEdge> edges;

    /**
     * 按ID索引节点（重复ID取第一个，正常由设计器保证唯一）
     *
     * @return 节点ID→节点的映射
     */
    public Map<String, FlowNode> nodeMap() {
        return ListUtils.isEmpty(nodes) ? Map.of() : nodes.stream().collect(Collectors.toMap(FlowNode::getId, Function.identity(), (a, b) -> a));
    }

    /**
     * 获取指定节点（不存在返回null）
     *
     * @param nodeId 节点ID
     * @return 节点对象或null
     */
    public FlowNode getNode(String nodeId) {
        return nodeMap().get(nodeId);
    }

    /**
     * 获取指定节点的出边（排除驳回展示线，保持定义中的先后顺序）
     *
     * @param nodeId 节点ID
     * @return 正向推进可用的出边列表，无则空列表
     */
    public List<FlowEdge> outEdges(String nodeId) {
        if (ListUtils.isEmpty(edges)) {
            return List.of();
        }
        return edges.stream()
                .filter(e -> nodeId.equals(e.getSourceNodeId()) && !Boolean.TRUE.equals(e.getIsReject()))
                .toList();
    }

    /**
     * 查找指定节点直连的作废节点（正向出边中目标为作废类型的首条，与设计器「作废权限由直连作废节点的边驱动」同口径）
     *
     * <p>人工节点存在多条出边（正常审批路径与作废路径并存）时取定义顺序首条，与令牌推进取首边同语义；
     * 无直连作废节点（历史异常数据）返回 null，由调用方决定兜底。</p>
     *
     * @param nodeId 源节点ID
     * @return 直连的作废节点，无则null
     */
    public FlowNode directVoidTarget(String nodeId) {
        for (var edge : outEdges(nodeId)) {
            var target = getNode(edge.getTargetNodeId());
            if (target != null && FlowConst.TYPE_VOID.equals(target.getType())) {
                return target;
            }
        }
        return null;
    }

    /**
     * 获取指定节点的入边（排除驳回展示线）
     *
     * @param nodeId 节点ID
     * @return 入边列表，无则空列表
     */
    public List<FlowEdge> inEdges(String nodeId) {
        if (ListUtils.isEmpty(edges)) {
            return List.of();
        }
        return edges.stream()
                .filter(e -> nodeId.equals(e.getTargetNodeId()) && !Boolean.TRUE.equals(e.getIsReject()))
                .toList();
    }

    /**
     * 查找开始节点（无则返回null）
     *
     * @return 开始节点或null
     */
    public FlowNode getStartNode() {
        if (ListUtils.isEmpty(nodes)) {
            return null;
        }
        return nodes.stream().filter(n -> "start".equals(n.getType())).findFirst().orElse(null);
    }

    /**
     * 查找所有指定类型的节点（深拷贝防御，无匹配返回空列表）
     *
     * @param type 节点类型（见 FlowConst.TYPE_*）
     * @return 匹配节点列表，无则空列表（不含 null）
     */
    public List<FlowNode> getNodesByType(String type) {
        return ListUtils.isEmpty(nodes) ? new ArrayList<>() : nodes.stream().filter(n -> type.equals(n.getType())).toList();
    }

    /**
     * 判断与另一份定义的结构是否等价：节点（id/type/结构化配置）与连线拓扑一致。
     * properties 中属于配置白名单（CONFIG_KEYS/COMMON_DISPLAY_KEYS）的 key 剔除后参与比较，
     * 白名单配置变更不算结构变化；用于版本行写入闸门与在途实例配置实时覆盖的结构校验
     *
     * @param other 另一份定义
     * @return true=结构等价（可安全应用其配置）；false=结构有差异或参数为空
     */
    public boolean sameStructure(FlowDefinition other) {
        return other != null && structureFingerprint().equals(other.structureFingerprint());
    }

    /**
     * 结构指纹：节点签名（id+type+剔除白名单配置后的 properties）与边签名（起止+驳回线属性）排序后拼接，
     * key 排序序列化以消除 JSON 键序影响
     *
     * @return 结构指纹串
     */
    private String structureFingerprint() {
        var nodeSigs = ListUtils.isEmpty(nodes) ? List.<String>of()
                : nodes.stream().map(n -> n.getId() + "|" + n.getType() + "|" + structureProps(n)).sorted().toList();
        var edgeSigs = ListUtils.isEmpty(edges) ? List.<String>of()
                : edges.stream().map(e -> e.getSourceNodeId() + ">" + e.getTargetNodeId()
                + "|" + (Boolean.TRUE.equals(e.getIsReject()) ? "reject" : "normal")
                + "|" + (e.getRejectCondition() == null ? "" : e.getRejectCondition())).sorted().toList();
        return nodeSigs + "#" + edgeSigs;
    }

    /**
     * 条件分支列表规范化：逐项剔除分支配置键（CONDITION_BRANCH_CONFIG_KEYS）后重建，
     * 其余键（含 edgeId 与未知键）参与结构比较；逐项浅拷贝重建而非就地修改，
     * 运行期路由求值读的是原分支对象的 expression，就地剔除会破坏运行定义
     *
     * @param conditions 原分支值（非列表/含非映射项时按原样保留参与比较）
     * @return 规范化后的分支列表
     */
    private Object normalizedConditions(Object conditions) {
        if (!(conditions instanceof List<?> list)) {
            return conditions;
        }
        var normalized = new ArrayList<Object>(list.size());
        for (var item : list) {
            if (item instanceof Map<?, ?> map) {
                Map<String, Object> branch = new TreeMap<>();
                map.forEach((k, v) -> branch.put(String.valueOf(k), v));
                CONDITION_BRANCH_CONFIG_KEYS.forEach(branch::remove);
                normalized.add(branch);
            } else {
                normalized.add(item);
            }
        }
        return normalized;
    }

    /**
     * 提取节点参与结构比较的 properties：通用展示键与当前类型白名单配置剔除后排序序列化；
     * 备注节点纯展示整体忽略；条件分支逐项剔除分支配置键（见 normalizedConditions）
     *
     * @param node 节点
     * @return 规范化 properties JSON（无 properties 时为 "{}"）
     */
    private String structureProps(FlowNode node) {
        var props = node.getProperties();
        if (props == null || props.isEmpty()) {
            return "{}";
        }
        if (FlowConst.TYPE_ANNOTATION.equals(node.getType())) {
            return "{}";
        }
        var keys = CONFIG_KEYS.get(node.getType());
        Map<String, Object> copy = new TreeMap<>(props);
        COMMON_DISPLAY_KEYS.forEach(copy::remove);
        if (keys != null) {
            keys.forEach(copy::remove);
        }
        if (FlowConst.TYPE_CONDITION.equals(node.getType()) && copy.containsKey("conditions")) {
            copy.put("conditions", normalizedConditions(copy.get("conditions")));
        }
        return JsonUtils.serialize(copy);
    }
}

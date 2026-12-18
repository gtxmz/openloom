package com.openloom.dataflow.engine.node;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 节点类型元数据：前端节点库与属性面板的数据源（内置节点与业务扩展节点同构）。
 *
 * @param type         节点类型（builtin:* / biz:*）
 * @param displayName  显示名称
 * @param group        分组：read/process/write/var/output（节点库分组展示）
 * @param origin       来源：builtin=框架内置；biz=业务模块扩展
 * @param description  节点说明
 * @param inputArity   输入边数（0=源节点；2=双入边如关联）
 * @param outputArity  输出边数（0=汇聚节点如设置变量）
 * @param sink         是否汇聚节点（无输出）
 * @param dryRunnable  试运行时是否可产出样例（读取类为 true；写节点由引擎转 dry-run）
 * @param scenes       适用场景（API=动态接口；TASK=定时任务）
 * @param previewable  是否支持按配置预览数据
 * @param memResident  是否内存型节点（整份数据读入内存，受物化预算约束）
 * @param reusableInputs  输入锚点是否可复用（同锚点多入边）
 * @param reusableOutputs 输出锚点是否可复用（同锚点多出边）
 * @param properties   属性表单项
 * @param decorative   是否纯装饰节点（备注说明等：不参与执行，前端不注入运行状态）
 * @param write        是否写节点（与运行期互斥执行同源，供前端提示「匿名 + 写节点」风险）
 * @since 0.0.1
 */
public record NodeTypeMeta(String type, String displayName, String group, String origin, String description,
                           int inputArity, int outputArity, boolean sink, boolean dryRunnable,
                           Set<NodeScene> scenes, boolean previewable, boolean memResident,
                           boolean reusableInputs, boolean reusableOutputs,
                           List<PropertyField> properties, boolean decorative, boolean write) {

    /**
     * 转换为前端展示载荷（补全默认值，避免前端判空）
     *
     * @return 序列化友好的映射
     */
    public Map<String, Object> toView() {
        return Map.ofEntries(
                Map.entry("type", type),
                Map.entry("displayName", displayName),
                Map.entry("group", group),
                Map.entry("origin", origin),
                Map.entry("description", description == null ? "" : description),
                Map.entry("inputArity", inputArity),
                Map.entry("outputArity", outputArity),
                Map.entry("sink", sink),
                Map.entry("dryRunnable", dryRunnable),
                Map.entry("scenes", scenes.stream().map(Enum::name).toList()),
                Map.entry("previewable", previewable),
                Map.entry("memResident", memResident),
                Map.entry("reusableInputs", reusableInputs),
                Map.entry("reusableOutputs", reusableOutputs),
                Map.entry("decorative", decorative),
                Map.entry("write", write),
                Map.entry("properties", properties)
        );
    }
}

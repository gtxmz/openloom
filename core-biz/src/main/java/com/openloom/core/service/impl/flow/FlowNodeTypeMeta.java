package com.openloom.core.service.impl.flow;

import java.util.List;

/**
 * 工作流节点类型元数据（供 {@code /flow/nodeTypes} 与节点库渲染）
 *
 * @param type           节点类型（内置裸值或 biz:{模块}:{节点}）
 * @param displayName    展示名称
 * @param group          分组
 * @param origin         来源（builtin / biz）
 * @param propertySchema 属性 schema（可为空清单，不允许 null）
 */
public record FlowNodeTypeMeta(String type, String displayName, String group, String origin,
                               List<PropMeta> propertySchema) {
    /**
     * 属性元数据
     *
     * @param key   属性键（对齐节点定义 properties 中的键）
     * @param label 展示名称
     * @param type  前端控件类型（text/number/boolean/select/json 等）
     */
    public record PropMeta(String key, String label, String type) {
    }
}

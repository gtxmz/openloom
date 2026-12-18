package com.openloom.core.domain.flow.definition;

import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * 节点引用信号提供者：把「该节点引用了哪些模型字段」的收集逻辑交给节点实现，扫描器只做遍历。
 * <p>放在 domain 层是为了让 {@link FlowRefScanner} 不反向依赖 service 层的节点处理器；
 * 服务层的 {@code FlowNodeHandler} 继承本接口，注册表即引用提供者表。</p>
 */
public interface NodeRefsProvider {
    /**
     * 收集节点产生的引用信号（不支持该节点时返回 null）
     *
     * @param node 节点定义
     * @return 引用信号清单或 null
     */
    default @Nullable List<FlowRefScanner.RefHit> refs(FlowNode node) {
        return null;
    }
}

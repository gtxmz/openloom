package com.openloom.core.service.plugin;

/**
 * 本节点插件对账执行器：把期望态对齐到本节点运行时，并维护本节点实况行。
 * <p>协调层（单机/集群）只负责触发时机与广播；对账动作统一由本接口承担，天然幂等。</p>
 */
public interface IPluginNodeReconciler {
    /**
     * 对齐单个插件到期望态
     *
     * @param pluginId 插件ID
     */
    void reconcile(String pluginId);

    /**
     * 对齐全部插件（启动与定时对账）
     */
    void reconcileAll();
}

package com.openloom.standalone.plugin;

import com.openloom.core.domain.plugin.PluginNodeDTO;
import com.openloom.core.service.cluster.INodeRegistryService;
import com.openloom.core.service.impl.plugin.PluginNodeService;
import com.openloom.core.service.plugin.IPluginCoordinator;
import com.openloom.core.service.plugin.IPluginNodeReconciler;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.time.Duration;
import java.util.List;

/**
 * 单机插件协调：只有本进程一个节点，变更直接对账，无事件分发与等待。
 */
@XSlf4j
@Component
public class StandalonePluginCoordinator implements IPluginCoordinator {
    @Inject
    private IPluginNodeReconciler reconciler;
    @Inject
    private PluginNodeService nodeService;
    @Inject
    private INodeRegistryService nodeRegistry;

    @Override
    public void publishChange(String pluginId, String action, String targetVersion) {
        //单机无跨节点广播；调用方随后显式 reconcile 完成本节点对齐
        log.debug("插件[{}]变更[{}]（单机，无广播），目标版本[{}]", pluginId, action, targetVersion);
    }

    @Override
    public void reconcile(String pluginId) {
        reconciler.reconcile(pluginId);
    }

    @Override
    public void reconcileAll() {
        reconciler.reconcileAll();
    }

    @Override
    public List<PluginNodeDTO> listNodes(String pluginId) {
        List<PluginNodeDTO> rows = nodeService.list(pluginId);
        rows.forEach(row -> row.setOnline(true));
        return rows;
    }

    @Override
    public boolean awaitPrepared(String pluginId, String targetVersion, Duration timeout) {
        return nodeService.isReady(pluginId, nodeRegistry.getNodeId(), targetVersion);
    }

    @Override
    public boolean isPrepared(String pluginId, String targetVersion) {
        return nodeService.isReady(pluginId, nodeRegistry.getNodeId(), targetVersion);
    }
}

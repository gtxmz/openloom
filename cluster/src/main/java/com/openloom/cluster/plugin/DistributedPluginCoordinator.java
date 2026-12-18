package com.openloom.cluster.plugin;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.constant.JobName;
import com.openloom.core.domain.cluster.NodeInfo;
import com.openloom.core.domain.event.PluginChangeEvent;
import com.openloom.core.domain.plugin.PluginNodeDTO;
import com.openloom.core.service.cluster.ILeaderService;
import com.openloom.core.service.cluster.INodeRegistryService;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.service.impl.plugin.PluginNodeService;
import com.openloom.core.service.plugin.IPluginCoordinator;
import com.openloom.core.service.plugin.IPluginNodeReconciler;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.scheduling.ScheduledAnno;
import org.noear.solon.scheduling.scheduled.manager.IJobManager;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 集群插件协调：变更经事件总线广播唤醒各节点对账；订阅方恒以 reconcile(pluginId) 处理（幂等），
 * 另有启动全量与周期对账兜底，事件全丢也能在 {@code reconcile-seconds} 内收敛。
 */
@Component
@Slf4j
public class DistributedPluginCoordinator implements IPluginCoordinator {
    /**
     * 预铺等待轮询间隔（毫秒）
     */
    private static final long PREPARE_POLL_MILLIS = 300;

    @Inject
    private IPluginNodeReconciler reconciler;
    @Inject
    private PluginNodeService nodeService;
    @Inject
    private INodeRegistryService nodeRegistry;
    @Inject
    private ILeaderService leaderService;
    @Inject
    private IEventBusService eventBusService;
    @Inject
    private IJobManager jobManager;

    @Init
    public void init() {
        eventBusService.subscribe(PluginChangeEvent.class, message -> {
            var event = message.data();
            try {
                reconciler.reconcile(event.pluginId());
            } catch (Throwable e) {
                log.error("插件[{}]事件对账异常（动作[{}]）", event.pluginId(), event.action(), e);
            }
        });
        registerReconcileJob();
    }

    @Override
    public void publishChange(String pluginId, String action, String targetVersion) {
        eventBusService.publishAsync(new PluginChangeEvent(IdUtils.getSimpleUUID(), pluginId, action,
                targetVersion, leaderService.epoch()));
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
        Set<String> online = onlineNodeIds();
        List<PluginNodeDTO> rows = nodeService.list(pluginId);
        rows.forEach(row -> row.setOnline(online.contains(row.getNodeId())));
        return rows;
    }

    @Override
    public boolean awaitPrepared(String pluginId, String targetVersion, Duration timeout) {
        long deadline = System.nanoTime() + Math.max(timeout.toNanos(), 0);
        while (true) {
            if (allPrepared(pluginId, targetVersion)) {
                return true;
            }
            if (System.nanoTime() >= deadline) {
                return false;
            }
            try {
                Thread.sleep(PREPARE_POLL_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    @Override
    public boolean isPrepared(String pluginId, String targetVersion) {
        return allPrepared(pluginId, targetVersion);
    }

    /**
     * 启动全量与周期对账：ALL_NODES 语义，每个节点在本进程内对齐自己的实况
     */
    private void registerReconcileJob() {
        long seconds = Solon.cfg().getLong(ConfigKey.CLUSTER_PLUGIN_RECONCILE_SECONDS, 60L);
        if (jobManager.jobExists(JobName.PLUGIN_RECONCILE)) {
            return;
        }
        // Quartz 实现不支持 initialDelay（会抛异常），fixedRate 由 startNow 触发首次执行
        var scheduled = new ScheduledAnno()
                .name(JobName.PLUGIN_RECONCILE)
                .fixedRate(seconds * 1000L)
                .enable(true);
        jobManager.jobAdd(JobName.PLUGIN_RECONCILE, scheduled, _ -> reconcileAll());
        log.info("插件对账任务已注册：周期[{}s]", seconds);
    }

    private boolean allPrepared(String pluginId, String targetVersion) {
        Set<String> online = onlineNodeIds();
        if (online.isEmpty()) {
            online = Set.of(nodeRegistry.getNodeId());
        }
        for (String nodeId : online) {
            if (!nodeService.isReady(pluginId, nodeId, targetVersion)) {
                return false;
            }
        }
        return true;
    }

    private Set<String> onlineNodeIds() {
        Set<String> online = new HashSet<>();
        for (NodeInfo info : nodeRegistry.listNodes()) {
            online.add(info.nodeId());
        }
        return online;
    }
}

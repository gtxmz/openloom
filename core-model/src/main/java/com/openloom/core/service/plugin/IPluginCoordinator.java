package com.openloom.core.service.plugin;

import com.openloom.core.domain.plugin.PluginNodeDTO;

import java.time.Duration;
import java.util.List;

/**
 * 插件集群协调层：期望态由 leader 写入，各节点按事件唤醒对齐本节点实况。
 * <p>单机实现同步在本进程内对账；集群实现经事件总线广播并在每个节点对账，
 * 另有启动全量与定时对账兜底（事件丢失也能收敛）。</p>
 */
public interface IPluginCoordinator {
    /**
     * 广播变更唤醒（不等待各节点完成；DB 期望态是唯一真相）
     *
     * @param pluginId      插件ID
     * @param action        变更动作（{@code PluginChangeEvent.ACTION_*}）
     * @param targetVersion 目标版本（无版本相关动作时为空）
     */
    void publishChange(String pluginId, String action, String targetVersion);

    /**
     * 本节点对账：按期望态加载/预铺/卸载，并写本节点实况行
     *
     * @param pluginId 插件ID
     */
    void reconcile(String pluginId);

    /**
     * 本节点全量对账（启动与定时任务使用）
     */
    void reconcileAll();

    /**
     * 节点矩阵：各节点实况 + 在线状态
     *
     * @param pluginId 插件ID
     * @return 节点行清单
     */
    List<PluginNodeDTO> listNodes(String pluginId);

    /**
     * 等待各节点就绪到目标版本（升级"先铺后切"用）：集群实现轮询节点实况，
     * 单机实现直接返回本节点预铺结果
     *
     * @param pluginId      插件ID
     * @param targetVersion 目标版本
     * @param timeout       等待上限
     * @return 全部节点就绪返回 true；超时返回 false
     */
    boolean awaitPrepared(String pluginId, String targetVersion, Duration timeout);

    /**
     * 一次性判定各节点是否已就绪到目标版本（非阻塞，供升级进度查询）
     *
     * @param pluginId      插件ID
     * @param targetVersion 目标版本
     * @return 全部在线节点就绪返回 true
     */
    boolean isPrepared(String pluginId, String targetVersion);
}

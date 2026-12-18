package com.openloom.core.service.impl.plugin;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.utils.IdUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.plugin.PluginNodeDTO;
import com.openloom.core.domain.plugin.PluginNodeState;
import com.openloom.core.domain.plugin.SysPluginNodeEntity;
import com.openloom.core.service.cluster.ILeaderService;
import com.openloom.core.service.cluster.INodeRegistryService;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 插件节点实况行维护：各节点只写自己的行（pluginId + nodeId 唯一），失败只记在本行，
 * 绝不回写全局期望态表 {@code sys_plugin}。
 */
@Component
@Slf4j
public class PluginNodeService {
    /**
     * 错误信息入库长度上限
     */
    private static final int MAX_ERROR_LENGTH = 2000;

    @Inject
    private EasyEntityQuery db;
    @Inject
    private INodeRegistryService nodeRegistry;
    @Inject
    private ILeaderService leaderService;

    /**
     * 本节点ID
     *
     * @return 节点ID
     */
    public String currentNodeId() {
        return nodeRegistry.getNodeId();
    }

    /**
     * 上报本节点实况
     *
     * @param pluginId 插件ID
     * @param version  本节点铺放/加载的版本
     * @param state    实况状态
     * @param error    失败原因（成功传空）
     */
    public void reportSelf(String pluginId, String version, PluginNodeState state, String error) {
        report(pluginId, currentNodeId(), version, state, error);
    }

    /**
     * 上报指定节点实况（upsert；唯一键冲突视为并发插入，转更新）
     *
     * @param pluginId 插件ID
     * @param nodeId   节点ID
     * @param version  本节点铺放/加载的版本
     * @param state    实况状态
     * @param error    失败原因（成功传空）
     */
    public void report(String pluginId, String nodeId, String version, PluginNodeState state, String error) {
        SysPluginNodeEntity row = find(pluginId, nodeId);
        if (row == null) {
            row = new SysPluginNodeEntity();
            row.setId(IdUtils.getId());
            row.setPluginId(pluginId);
            row.setNodeId(nodeId);
            applyReport(row, version, state, error);
            try {
                db.insertable(row).executeRows();
                return;
            } catch (RuntimeException e) {
                //并发首次上报撞唯一键：转为更新
                row = find(pluginId, nodeId);
                if (row == null) {
                    throw e;
                }
            }
        }
        applyReport(row, version, state, error);
        db.updatable(row).executeRows();
    }

    /**
     * 节点矩阵
     *
     * @param pluginId 插件ID
     * @return 节点行清单（按节点ID排序）
     */
    public List<PluginNodeDTO> list(String pluginId) {
        return db.queryable(SysPluginNodeEntity.class)
                .where(n -> n.pluginId().eq(pluginId))
                .orderBy(n -> n.nodeId().asc())
                .select(PluginNodeDTO.class)
                .toList();
    }

    /**
     * 节点行清单（实体）
     *
     * @param pluginId 插件ID
     * @return 节点行
     */
    public List<SysPluginNodeEntity> rows(String pluginId) {
        return db.queryable(SysPluginNodeEntity.class)
                .where(n -> n.pluginId().eq(pluginId))
                .orderBy(n -> n.nodeId().asc())
                .toList();
    }

    /**
     * 查询单个节点行
     *
     * @param pluginId 插件ID
     * @param nodeId   节点ID
     * @return 节点行或 null
     */
    public SysPluginNodeEntity find(String pluginId, String nodeId) {
        if (StringUtils.isEmpty(pluginId) || StringUtils.isEmpty(nodeId)) {
            return null;
        }
        return db.queryable(SysPluginNodeEntity.class)
                .where(n -> {
                    n.pluginId().eq(pluginId);
                    n.nodeId().eq(nodeId);
                })
                .firstOrNull();
    }

    /**
     * 节点是否已就绪到指定版本（预铺完成或已激活）
     *
     * @param pluginId 插件ID
     * @param nodeId   节点ID
     * @param version  目标版本
     * @return 就绪返回 true
     */
    public boolean isReady(String pluginId, String nodeId, String version) {
        SysPluginNodeEntity row = find(pluginId, nodeId);
        if (row == null || StringUtils.isEmpty(version) || !version.equals(row.getVersion())) {
            return false;
        }
        return row.getState() == PluginNodeState.DOWNLOADED
                || row.getState() == PluginNodeState.LOADED
                || row.getState() == PluginNodeState.ACTIVE;
    }

    private void applyReport(SysPluginNodeEntity row, String version, PluginNodeState state, String error) {
        row.setVersion(version);
        row.setState(state);
        row.setLastError(truncate(error));
        row.setHeartbeatTime(LocalDateTime.now());
        row.setFencingEpoch(leaderService.epoch());
    }

    private static String truncate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() > MAX_ERROR_LENGTH ? text.substring(0, MAX_ERROR_LENGTH) : text;
    }
}

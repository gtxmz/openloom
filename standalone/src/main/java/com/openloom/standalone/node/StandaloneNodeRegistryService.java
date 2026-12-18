package com.openloom.standalone.node;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.exception.BusinessException;
import com.openloom.core.domain.cluster.AdvertiseUrl;
import com.openloom.core.domain.cluster.NodeInfo;
import com.openloom.core.domain.cluster.NodeRole;
import com.openloom.core.domain.cluster.NodeStatus;
import com.openloom.core.service.cluster.INodeRegistryService;
import com.openloom.core.utils.ClusterUtils;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 单机节点视图：不落库、不心跳，仅供节点接口与状态展示返回本机信息
 */
@Component
public class StandaloneNodeRegistryService implements INodeRegistryService {
    private final LocalDateTime startTime = LocalDateTime.now();

    @Override
    public String getNodeId() {
        return ClusterUtils.getNodeId();
    }

    @Override
    public void register(long epoch) {
        // 单机无注册表
    }

    @Override
    public void heartbeat(long epoch, boolean leader) {
        // 单机无心跳
    }

    @Override
    public void deregister() {
        // 单机无注册表
    }

    @Override
    public List<NodeInfo> listNodes() {
        var advertise = AdvertiseUrl.parse(Solon.cfg().get(ConfigKey.CLUSTER_ADVERTISE_URL));
        return List.of(new NodeInfo(
                getNodeId(),
                advertise == null ? "" : advertise.host(),
                advertise == null ? 0 : advertise.port(),
                advertise == null ? null : advertise.url(),
                NodeRole.LEADER,
                0L,
                NodeStatus.ONLINE,
                LocalDateTime.now(),
                startTime,
                Solon.cfg().get(ConfigKey.VERSION)));
    }

    @Override
    public NodeInfo detail(String nodeId) {
        return getNodeId().equals(nodeId) ? listNodes().get(0) : null;
    }

    @Override
    public long aliveTtlMs() {
        //单机无心跳，不存在失联判定
        return Long.MAX_VALUE;
    }

    @Override
    public boolean canAcceptJobs() {
        return true;
    }

    @Override
    public void markOffline(String nodeId) {
        throw new BusinessException("单机模式无需节点治理");
    }

    @Override
    public void markDraining(String nodeId, boolean draining) {
        throw new BusinessException("单机模式无需节点治理");
    }
}

package com.openloom.cluster.node;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.constant.ConfigKey;
import com.openloom.core.domain.cluster.AdvertiseUrl;
import com.openloom.core.domain.cluster.NodeInfo;
import com.openloom.core.domain.cluster.NodeRole;
import com.openloom.core.domain.cluster.NodeStatus;
import com.openloom.core.domain.cluster.SysNodeEntity;
import com.openloom.core.service.cluster.INodeRegistryService;
import com.openloom.core.utils.ClusterUtils;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 集群节点注册表：以 sys_node 为唯一真相，心跳过期即视为离线。
 * <p>注册与心跳都按 nodeId 幂等；节点停机只置 OFFLINE 不删除，保留排障信息。</p>
 */
@Slf4j
@Component
public class DistributedNodeRegistryService implements INodeRegistryService {
    @Inject
    private EasyEntityQuery db;

    private String nodeId;
    private String advertiseUrl;
    private String host;
    private int port;
    private String version;
    private long aliveTtlMs;
    private final LocalDateTime startTime = LocalDateTime.now();

    private volatile boolean initialized;

    @Init
    public void init() {
        ensureInitialized();
    }

    /**
     * 幂等懒初始化：选主服务的 @Init 可能先于本组件执行并直接调用 register，
     * 因此所有入口方法都要自行保证配置字段已解析，不能依赖 @Init 的执行顺序
     */
    private void ensureInitialized() {
        if (initialized) {
            return;
        }
        synchronized (this) {
            if (initialized) {
                return;
            }
            nodeId = ClusterUtils.getNodeId();
            advertiseUrl = Solon.cfg().get(ConfigKey.CLUSTER_ADVERTISE_URL);
            var advertise = AdvertiseUrl.parse(advertiseUrl);
            host = advertise == null ? "" : advertise.host();
            port = advertise == null ? 0 : advertise.port();
            version = Solon.cfg().get(ConfigKey.VERSION);
            var leaseMs = Solon.cfg().getLong(ConfigKey.CLUSTER_LEADER_LEASE_MS, 15000L);
            var intervalMs = Solon.cfg().getLong(ConfigKey.CLUSTER_HEARTBEAT_INTERVAL_MS, Math.max(500L, leaseMs / 3));
            var factor = Solon.cfg().getInt(ConfigKey.CLUSTER_NODE_EXPIRE_FACTOR, 3);
            aliveTtlMs = intervalMs * Math.max(1, factor);
            initialized = true;
        }
    }

    @Override
    public String getNodeId() {
        ensureInitialized();
        return nodeId;
    }

    @Override
    public void register(long epoch) {
        ensureInitialized();
        var now = ClusterUtils.now();
        var existing = findByNodeId();
        if (existing != null) {
            //节点重启注册：视为新进程接管该 nodeId，刷新地址/版本等展示字段并主动清除排空/离线标记
            updateOnRegister(epoch);
            return;
        }
        var entity = new SysNodeEntity();
        entity.setNodeId(nodeId);
        entity.setAdvertiseUrl(advertiseUrl);
        entity.setHost(host);
        entity.setPort(port);
        entity.setRole(NodeRole.FOLLOWER);
        entity.setEpoch(epoch);
        entity.setStatus(NodeStatus.ONLINE);
        entity.setHeartbeatTime(now);
        entity.setStartTime(startTime);
        entity.setVersion(version);
        try {
            db.insertable(entity).executeRows();
        } catch (RuntimeException e) {
            // 并发首发注册撞唯一键：当前行已存在，退化为注册更新
            log.debug("节点注册并发冲突，退化为注册更新：{}", e.getMessage());
            updateOnRegister(epoch);
        }
    }

    @Override
    public void heartbeat(long epoch, boolean leader) {
        ensureInitialized();
        //排空/离线是运维意图，心跳只刷新存活信息，不得把它们改回在线
        updateRow(epoch, leader, NodeStatus.ONLINE, true);
    }

    @Override
    public void deregister() {
        ensureInitialized();
        try {
            db.updatable(SysNodeEntity.class)
                    .setColumns(n -> {
                        n.status().set(NodeStatus.OFFLINE);
                        n.heartbeatTime().set(ClusterUtils.now());
                    })
                    .where(n -> n.nodeId().eq(nodeId))
                    .executeRows();
        } catch (RuntimeException e) {
            log.warn("注销节点失败：{}", e.getMessage());
        }
    }

    @Override
    public List<NodeInfo> listNodes() {
        ensureInitialized();
        var cutoff = ClusterUtils.now().minusNanos(aliveTtlMs * 1_000_000L);
        return db.queryable(SysNodeEntity.class)
                .where(n -> n.heartbeatTime().ge(cutoff))
                .where(n -> n.status().ne(NodeStatus.OFFLINE))
                .toList()
                .stream()
                .map(this::toInfo)
                .toList();
    }

    @Override
    public NodeInfo detail(String nodeId) {
        ensureInitialized();
        var entity = db.queryable(SysNodeEntity.class)
                .where(n -> n.nodeId().eq(nodeId))
                .firstOrNull();
        return entity == null ? null : toInfo(entity);
    }

    @Override
    public long aliveTtlMs() {
        ensureInitialized();
        return aliveTtlMs;
    }

    @Override
    public boolean canAcceptJobs() {
        ensureInitialized();
        var entity = findByNodeId();
        //注册行缺失时保持可接任务（fail-open），避免注册表异常把整个集群的调度停掉
        return entity == null || NodeStatus.ONLINE.equals(entity.getStatus());
    }

    @Override
    public void markOffline(String nodeId) {
        ensureInitialized();
        db.updatable(SysNodeEntity.class)
                .setColumns(n -> n.status().set(NodeStatus.OFFLINE))
                .where(n -> n.nodeId().eq(nodeId))
                .executeRows();
    }

    @Override
    public void markDraining(String nodeId, boolean draining) {
        ensureInitialized();
        if (draining) {
            //仅在线节点可进入排空，离线/已排空节点保持原状态
            db.updatable(SysNodeEntity.class)
                    .setColumns(n -> n.status().set(NodeStatus.DRAINING))
                    .where(n -> n.nodeId().eq(nodeId))
                    .where(n -> n.status().eq(NodeStatus.ONLINE))
                    .executeRows();
        } else {
            //恢复接收：排空与误操作离线都可直接恢复（心跳过期节点仍会被存活判定过滤）
            db.updatable(SysNodeEntity.class)
                    .setColumns(n -> n.status().set(NodeStatus.ONLINE))
                    .where(n -> n.nodeId().eq(nodeId))
                    .where(n -> n.status().in(List.of(NodeStatus.DRAINING, NodeStatus.OFFLINE)))
                    .executeRows();
        }
    }

    private SysNodeEntity findByNodeId() {
        return db.queryable(SysNodeEntity.class)
                .where(n -> n.nodeId().eq(nodeId))
                .firstOrNull();
    }

    /**
     * 节点重注册更新：刷新当前进程的地址/端口/版本/启动时间并清除排空/离线标记
     */
    private void updateOnRegister(long epoch) {
        var now = ClusterUtils.now();
        db.updatable(SysNodeEntity.class)
                .setColumns(n -> {
                    n.advertiseUrl().set(advertiseUrl);
                    n.host().set(host);
                    n.port().set(port);
                    n.version().set(version);
                    n.startTime().set(startTime);
                    n.heartbeatTime().set(now);
                    n.role().set(NodeRole.FOLLOWER);
                    n.epoch().set(epoch);
                    n.status().set(NodeStatus.ONLINE);
                })
                .where(n -> n.nodeId().eq(nodeId))
                .executeRows();
    }

    private void updateRow(long epoch, boolean leader, NodeStatus status, boolean keepBusyStatus) {
        var target = status;
        if (keepBusyStatus) {
            var existing = findByNodeId();
            if (existing != null && (NodeStatus.DRAINING.equals(existing.getStatus())
                    || NodeStatus.OFFLINE.equals(existing.getStatus()))) {
                target = existing.getStatus();
            }
        }
        final var targetStatus = target;
        var role = leader ? NodeRole.LEADER : NodeRole.FOLLOWER;
        var now = ClusterUtils.now();
        db.updatable(SysNodeEntity.class)
                .setColumns(n -> {
                    n.heartbeatTime().set(now);
                    n.role().set(role);
                    n.epoch().set(epoch);
                    n.status().set(targetStatus);
                })
                .where(n -> n.nodeId().eq(nodeId))
                .executeRows();
    }

    private NodeInfo toInfo(SysNodeEntity entity) {
        return new NodeInfo(
                entity.getNodeId(),
                entity.getHost(),
                entity.getPort() == null ? 0 : entity.getPort(),
                entity.getAdvertiseUrl(),
                entity.getRole(),
                entity.getEpoch() == null ? 0L : entity.getEpoch(),
                entity.getStatus(),
                entity.getHeartbeatTime(),
                entity.getStartTime(),
                entity.getVersion());
    }
}

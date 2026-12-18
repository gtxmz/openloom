package com.openloom.cluster.node;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.constant.JobName;
import com.openloom.core.domain.cluster.NodeStatus;
import com.openloom.core.domain.cluster.SysNodeEntity;
import com.openloom.core.domain.event.NodeDownEvent;
import com.openloom.core.service.cluster.ILeaderService;
import com.openloom.core.service.cluster.INodeRegistryService;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.utils.ClusterUtils;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.scheduling.ScheduledAnno;
import org.noear.solon.scheduling.scheduled.manager.IJobManager;

import java.time.Duration;
import java.util.List;

/**
 * 节点存活扫描（LEADER_ONLY、30s）：把心跳超过存活阈值的节点持久化置为 OFFLINE 并广播 {@link NodeDownEvent}。
 * <p>读路径 {@link INodeRegistryService#listNodes()} 已按心跳时间过滤，但故障节点的状态与事件需要主动收敛，
 * 否则节点治理页与插件节点矩阵只能看到陈旧状态。仅主节点执行；重复执行与重复广播均幂等。</p>
 */
@Slf4j
@Component
public class NodeLivenessScanner {
    /**
     * 扫描周期：每 30 秒的第 0 秒触发
     */
    private static final String SCAN_CRON = "0/30 * * * * ?";

    @Inject
    private EasyEntityQuery db;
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
        if (jobManager.jobExists(JobName.NODE_LIVENESS_SCAN)) {
            return;
        }
        var scheduled = new ScheduledAnno()
                .name(JobName.NODE_LIVENESS_SCAN)
                .cron(SCAN_CRON)
                .enable(true)
                .zone("Asia/Shanghai");
        jobManager.jobAdd(JobName.NODE_LIVENESS_SCAN, scheduled, _ -> scan());
        log.info("节点存活扫描任务已注册：cron[{}]", SCAN_CRON);
    }

    private void scan() {
        try {
            var now = ClusterUtils.now();
            var cutoff = now.minus(Duration.ofMillis(nodeRegistry.aliveTtlMs()));
            var epoch = leaderService.epoch();
            List<SysNodeEntity> stale = db.queryable(SysNodeEntity.class)
                    .where(n -> n.heartbeatTime().lt(cutoff))
                    .where(n -> n.status().ne(NodeStatus.OFFLINE))
                    .toList();
            for (var node : stale) {
                // 条件更新兜底并发重复扫描：只有真正把状态从非离线改为离线的一方才广播
                long changed = db.updatable(SysNodeEntity.class)
                        .setColumns(n -> n.status().set(NodeStatus.OFFLINE))
                        .where(n -> n.nodeId().eq(node.getNodeId()))
                        .where(n -> n.status().ne(NodeStatus.OFFLINE))
                        .executeRows();
                if (changed == 0) {
                    continue;
                }
                eventBusService.publishAsync(new NodeDownEvent(IdUtils.getSimpleUUID(), node.getNodeId(),
                        node.getAdvertiseUrl(), epoch, node.getHeartbeatTime(), now));
                log.warn("节点[{}]心跳超时（最后心跳{}），已置为离线并广播 {}", node.getNodeId(),
                        node.getHeartbeatTime(), NodeDownEvent.class.getSimpleName());
            }
        } catch (Throwable e) {
            log.error("节点存活扫描异常", e);
        }
    }
}

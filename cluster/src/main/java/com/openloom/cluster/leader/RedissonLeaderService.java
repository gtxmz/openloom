package com.openloom.cluster.leader;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.utils.AssertUtils;
import com.openloom.core.domain.cluster.AdvertiseUrl;
import com.openloom.core.domain.cluster.NodeInfo;
import com.openloom.core.domain.cluster.NodeRole;
import com.openloom.core.domain.cluster.NodeStatus;
import com.openloom.core.service.cluster.ILeaderService;
import com.openloom.core.service.cluster.INodeRegistryService;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Destroy;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;

import java.util.List;
import java.util.concurrent.locks.LockSupport;

/**
 * 基于 Redisson 租约的主节点选举。
 * <p>Redis 中只存一个 leader key（值为节点ID，带 PX 过期）；节点通过 Lua 脚本原子地
 * 「续租 / 抢占 / 失败」，首次抢到 leader key 时递增 epoch。本地再按租约截止时间做 fencing，
 * 与 Redis 失联后自动降级为从节点。</p>
 */
@Slf4j
@Component
public class RedissonLeaderService implements ILeaderService {
    private static final String K_LEADER = "open-loom:cluster:leader";
    private static final String K_EPOCH = "open-loom:cluster:epoch";
    /**
     * 返回 0=续租成功；大于 0=首次抢到并返回新任期；-1=他人持有
     */
    private static final String ACQUIRE_RENEW_SCRIPT = """
            local cur = redis.call('GET', KEYS[1])
            if cur == ARGV[1] then
              redis.call('PEXPIRE', KEYS[1], ARGV[2])
              return 0
            end
            if cur == false then
              redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
              return redis.call('INCR', KEYS[2])
            end
            return -1
            """;
    private static final String RELEASE_SCRIPT = """
            if redis.call('GET', KEYS[1]) == ARGV[1] then
              return redis.call('DEL', KEYS[1])
            end
            return 0
            """;

    @Inject
    private RedissonClient redissonClient;
    @Inject
    private MasterState masterState;
    @Inject
    private INodeRegistryService nodeRegistryService;

    private long leaseMs;
    private long intervalMs;
    private String advertiseUrl;
    private volatile boolean running;
    private Thread worker;

    /**
     * 启动选主循环并注册本节点
     */
    @Init
    public void start() {
        leaseMs = Solon.cfg().getLong(ConfigKey.CLUSTER_LEADER_LEASE_MS, 15000L);
        intervalMs = Solon.cfg().getLong(ConfigKey.CLUSTER_HEARTBEAT_INTERVAL_MS, Math.max(500L, leaseMs / 3));
        advertiseUrl = Solon.cfg().get(ConfigKey.CLUSTER_ADVERTISE_URL);
        AssertUtils.notEmpty(advertiseUrl, "集群模式必须配置 " + ConfigKey.CLUSTER_ADVERTISE_URL);
        AssertUtils.notNull(AdvertiseUrl.parse(advertiseUrl), ConfigKey.CLUSTER_ADVERTISE_URL + " 必须是 protocol://host:port 形式");
        nodeRegistryService.register(masterState.epoch());
        running = true;
        worker = Thread.ofVirtual().name("openloom-leader").start(this::loop);
        log.info("选主已启动：节点={}，租约={}ms，周期={}ms", nodeRegistryService.getNodeId(), leaseMs, intervalMs);
    }

    /**
     * 停止选主循环并注销本节点
     */
    @Destroy
    public void stop() {
        running = false;
        var current = worker;
        if (current != null) {
            LockSupport.unpark(current);
            current.interrupt();
        }
        try {
            releaseLease(nodeRegistryService.getNodeId());
        } catch (RuntimeException e) {
            log.warn("释放主节点租约失败：{}", e.getMessage());
        }
        nodeRegistryService.deregister();
    }

    /**
     * 释放本节点持有的主节点租约（仅当租约值仍是本节点ID时删除）
     *
     * @param nodeId 本节点ID
     */
    private void releaseLease(String nodeId) {
        redissonClient.getScript(StringCodec.INSTANCE).eval(RScript.Mode.READ_WRITE, RELEASE_SCRIPT, RScript.ReturnType.LONG,
                List.<Object>of(K_LEADER), nodeId);
    }

    private void loop() {
        while (running) {
            try {
                tick();
            } catch (Throwable e) {
                log.warn("选主心跳失败：{}", e.getMessage());
                masterState.loseLeadership();
            }
            LockSupport.parkNanos(intervalMs * 1_000_000L);
        }
    }

    private void tick() {
        var nodeId = nodeRegistryService.getNodeId();
        if (!nodeRegistryService.canAcceptJobs()) {
            //排空/离线节点不参与选主：若仍持有租约主动释放，避免 LEADER_ONLY 全局任务停摆
            if (masterState.isLeader()) {
                releaseLease(nodeId);
                masterState.loseLeadership();
                log.info("当前节点处于排空/离线状态，主动退位并释放主节点租约：节点={}", nodeId);
            }
            refreshLeaderFromNodes();
            nodeRegistryService.heartbeat(masterState.epoch(), false);
            return;
        }
        Long result = redissonClient.getScript(StringCodec.INSTANCE).eval(RScript.Mode.READ_WRITE, ACQUIRE_RENEW_SCRIPT,
                RScript.ReturnType.LONG, List.<Object>of(K_LEADER, K_EPOCH), nodeId, String.valueOf(leaseMs));
        var value = result == null ? -1L : result;
        if (value >= 0) {
            if (value > 0) {
                masterState.becomeLeader(nodeId, advertiseUrl, value, leaseMs);
                log.info("当前节点已成为主节点，任期：{}", value);
            } else {
                masterState.renew(nodeId, advertiseUrl, leaseMs);
            }
            nodeRegistryService.heartbeat(masterState.epoch(), true);
            return;
        }
        if (masterState.isLeader()) {
            log.warn("主节点租约已被其它节点持有，当前节点降为从节点");
        }
        masterState.loseLeadership();
        refreshLeaderFromNodes();
        nodeRegistryService.heartbeat(masterState.epoch(), false);
    }

    /**
     * 从节点视角刷新当前 leader：以 Redis 租约键为准，避免节点表中旧主节点心跳行未过期时被误选；
     * 租约键不可用时回退节点表取任期最大的在线主节点行
     */
    private void refreshLeaderFromNodes() {
        try {
            var leaderValue = redissonClient.getBucket(K_LEADER, StringCodec.INSTANCE).get();
            String leaderId = leaderValue == null ? null : leaderValue.toString();
            if (leaderId != null && !leaderId.isBlank()) {
                var leader = nodeRegistryService.detail(leaderId);
                if (leader != null && leader.status() == NodeStatus.ONLINE) {
                    masterState.updateLeaderView(leader.nodeId(), leader.advertiseUrl(), leader.epoch());
                    return;
                }
            }
        } catch (RuntimeException e) {
            log.warn("读取主节点租约键失败：{}", e.getMessage());
        }
        NodeInfo best = bestLeaderCandidate(nodeRegistryService.listNodes());
        if (best != null) {
            masterState.updateLeaderView(best.nodeId(), best.advertiseUrl(), best.epoch());
        }
    }

    /**
     * 回退候选：在线且角色为 LEADER 的节点中任期最大者（租约键不可用时的兜底）
     */
    static NodeInfo bestLeaderCandidate(List<NodeInfo> nodes) {
        NodeInfo best = null;
        if (nodes == null) {
            return null;
        }
        for (var node : nodes) {
            if (node.role() == NodeRole.LEADER && node.status() == NodeStatus.ONLINE
                    && (best == null || node.epoch() > best.epoch())) {
                best = node;
            }
        }
        return best;
    }

    @Override
    public boolean isLeader() {
        return masterState.isLeader();
    }

    @Override
    public long epoch() {
        return masterState.epoch();
    }

    @Override
    public String leaderNodeId() {
        return masterState.leaderNodeId();
    }

    @Override
    public String leaderAdvertiseUrl() {
        return masterState.leaderAdvertiseUrl();
    }
}

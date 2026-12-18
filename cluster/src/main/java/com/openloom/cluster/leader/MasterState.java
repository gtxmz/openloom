package com.openloom.cluster.leader;

import org.noear.solon.annotation.Component;

/**
 * 本地主节点视图：保存选主结果与本地租约截止时间。
 * <p>本地 fencing：距上次成功续租超过安全余量（租约的三分之一，最多 2 秒）即立即返回非主节点，
 * 即使 Redis 已失联也不允许继续以主节点身份写入。</p>
 */
@Component
public class MasterState {
    private static final long MAX_FENCE_MARGIN_MS = 2000L;

    private volatile boolean leader;
    private volatile long epoch;
    private volatile String leaderNodeId;
    private volatile String leaderAdvertiseUrl;
    private volatile long leaseDeadline;
    private volatile long fenceMargin = MAX_FENCE_MARGIN_MS;

    /**
     * 成为主节点
     *
     * @param nodeId       本节点ID
     * @param advertiseUrl 本节点对外地址
     * @param epoch        新任期号
     * @param leaseMs      租约时长
     */
    void becomeLeader(String nodeId, String advertiseUrl, long epoch, long leaseMs) {
        this.fenceMargin = Math.min(MAX_FENCE_MARGIN_MS, Math.max(1L, leaseMs / 3));
        this.leader = true;
        this.epoch = epoch;
        this.leaderNodeId = nodeId;
        this.leaderAdvertiseUrl = advertiseUrl;
        this.leaseDeadline = System.currentTimeMillis() + leaseMs;
    }

    /**
     * 续租成功
     *
     * @param nodeId       本节点ID
     * @param advertiseUrl 本节点对外地址
     * @param leaseMs      租约时长
     */
    void renew(String nodeId, String advertiseUrl, long leaseMs) {
        this.leader = true;
        this.leaderNodeId = nodeId;
        this.leaderAdvertiseUrl = advertiseUrl;
        this.leaseDeadline = System.currentTimeMillis() + leaseMs;
    }

    /**
     * 失去主节点身份（本地判定或租约被他人持有）
     */
    void loseLeadership() {
        this.leader = false;
        this.leaseDeadline = 0L;
    }

    /**
     * 从节点视角更新当前 leader 信息
     *
     * @param nodeId        leader 节点ID
     * @param advertiseUrl  leader 对外地址
     * @param epoch         leader 任期号
     */
    void updateLeaderView(String nodeId, String advertiseUrl, long epoch) {
        if (leader) {
            // 本节点是 leader 时以自身为准，避免节点表心跳延迟把视图改错
            return;
        }
        this.leaderNodeId = nodeId;
        this.leaderAdvertiseUrl = advertiseUrl;
        if (epoch > 0) {
            this.epoch = epoch;
        }
    }

    /**
     * 当前节点是否持有有效主节点租约（含本地 fencing）
     *
     * @return true 表示可执行 leader 专属操作
     */
    public boolean isLeader() {
        return leader && System.currentTimeMillis() < leaseDeadline - fenceMargin;
    }

    /**
     * 当前任期号
     *
     * @return 任期号
     */
    public long epoch() {
        return epoch;
    }

    /**
     * 当前 leader 节点ID
     *
     * @return 节点ID
     */
    public String leaderNodeId() {
        return leaderNodeId;
    }

    /**
     * 当前 leader 对外地址
     *
     * @return 地址
     */
    public String leaderAdvertiseUrl() {
        return leaderAdvertiseUrl;
    }
}

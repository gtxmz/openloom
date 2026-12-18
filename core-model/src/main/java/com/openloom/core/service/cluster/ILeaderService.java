package com.openloom.core.service.cluster;

/**
 * 主节点（leader）状态服务：集群模式下由租约选主实现，单机模式恒为主节点。
 * <p>所有判定都带本地租约校验：距上次成功续租超过安全余量即立即视为非主节点，
 * 避免因与 Redis 失联而继续以主节点身份写入（本地 fencing）。</p>
 */
public interface ILeaderService {
    /**
     * 当前节点是否持有有效主节点租约
     *
     * @return true 表示当前节点是主节点且租约在本地判定仍有效
     */
    boolean isLeader();

    /**
     * 当前 leader 任期号（fencing epoch），每次重新选主递增
     *
     * @return 任期号，未知时为 0
     */
    long epoch();

    /**
     * 当前 leader 的节点ID
     *
     * @return 节点ID，未知时返回 null
     */
    String leaderNodeId();

    /**
     * 当前 leader 对外服务地址（protocol://host:port），供非 leader 节点透明转发
     *
     * @return 地址，未知时返回 null
     */
    String leaderAdvertiseUrl();
}

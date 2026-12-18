package com.openloom.core.service.cluster;

import com.openloom.core.domain.cluster.NodeInfo;

import java.util.List;

/**
 * 集群节点注册表：集群模式落库到 sys_node 并周期心跳，单机模式仅提供本机节点视图。
 */
public interface INodeRegistryService {
    /**
     * 当前节点ID
     *
     * @return 节点ID
     */
    String getNodeId();

    /**
     * 注册当前节点（启动时调用，幂等）
     *
     * @param epoch 当前任期号
     */
    void register(long epoch);

    /**
     * 刷新当前节点心跳与主从角色（周期调用）
     *
     * @param epoch  当前任期号
     * @param leader 当前节点是否为主节点
     */
    void heartbeat(long epoch, boolean leader);

    /**
     * 注销当前节点（停机时调用）：状态置为离线而不是删除，便于排障
     */
    void deregister();

    /**
     * 列出存活节点
     *
     * @return 存活节点列表（含主从角色与心跳时间）
     */
    List<NodeInfo> listNodes();

    /**
     * 节点心跳存活阈值（毫秒）：心跳超过该时长未刷新视为失联，供存活扫描判定离线
     *
     * @return 存活阈值（毫秒）；单机模式恒不过期
     */
    long aliveTtlMs();

    /**
     * 查询节点详情（含已离线节点，供排障与治理页使用）
     *
     * @param nodeId 节点ID
     * @return 节点详情，不存在时返回null
     */
    NodeInfo detail(String nodeId);

    /**
     * 当前节点是否允许接收新任务（本节点被排空/离线后返回false，在途任务不受影响）
     *
     * @return true表示可接收新任务
     */
    boolean canAcceptJobs();

    /**
     * 将指定节点标记为离线（停止接收新任务；节点重启注册后自动恢复在线）
     *
     * @param nodeId 节点ID
     */
    void markOffline(String nodeId);

    /**
     * 设置节点排空状态：true=停止接收新任务并等待在途任务完成；false=恢复接收新任务
     *
     * @param nodeId   节点ID
     * @param draining 是否排空
     */
    void markDraining(String nodeId, boolean draining);
}

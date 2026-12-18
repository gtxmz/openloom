package com.openloom.core.domain.cluster;

/**
 * 当前节点的集群运行态视图
 *
 * @param nodeId            当前节点ID
 * @param leader            当前节点是否为主节点
 * @param epoch             当前任期号
 * @param leaderNodeId      当前 leader 节点ID
 * @param leaderAdvertiseUrl 当前 leader 对外地址
 */
public record ClusterState(String nodeId, boolean leader, long epoch, String leaderNodeId, String leaderAdvertiseUrl) {
}

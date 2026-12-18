package com.openloom.core.domain.cluster;

import java.time.LocalDateTime;

/**
 * 集群节点视图
 *
 * @param nodeId        节点ID
 * @param host          主机地址
 * @param port          服务端口
 * @param advertiseUrl  对外服务地址（protocol://host:port）
 * @param role          主从角色
 * @param epoch         最近任期号
 * @param status        节点状态
 * @param heartbeatTime 最近心跳时间
 * @param startTime     启动时间
 * @param version       应用版本
 */
public record NodeInfo(String nodeId, String host, int port, String advertiseUrl, NodeRole role, long epoch,
                       NodeStatus status, LocalDateTime heartbeatTime, LocalDateTime startTime, String version) {
}

package com.openloom.core.controller.cluster;

import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.common.utils.AssertUtils;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.domain.cluster.ClusterState;
import com.openloom.core.domain.cluster.NodeInfo;
import com.openloom.core.service.cluster.ILeaderService;
import com.openloom.core.service.cluster.INodeRegistryService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;

/**
 * 集群节点接口：节点清单、运行态与排空/离线治理。
 * <p>路径位于 {@code /master/} 前缀下，非主节点请求由服务端透明转发到 leader 执行，
 * 因此写操作天然只在 leader 落地；单机模式下治理操作直接拒绝。</p>
 */
@Controller
@Mapping("/master/node")
@Post
@XSlf4j
@SuperAdmin
public class NodeController {
    @Inject
    private INodeRegistryService nodeRegistryService;
    @Inject
    private ILeaderService leaderService;

    /**
     * 存活节点列表
     *
     * @return 节点列表
     */
    @Mapping("/list")
    public List<NodeInfo> list() {
        return nodeRegistryService.listNodes();
    }

    /**
     * 当前节点运行态
     *
     * @return 节点ID、是否主节点、任期与当前 leader 地址
     */
    @Mapping("/current")
    public ClusterState current() {
        return new ClusterState(nodeRegistryService.getNodeId(), leaderService.isLeader(), leaderService.epoch(),
                leaderService.leaderNodeId(), leaderService.leaderAdvertiseUrl());
    }

    /**
     * 节点详情（含已离线节点，供排障使用）
     *
     * @param nodeId 节点ID
     * @return 节点详情
     */
    @Mapping("/detail")
    public NodeInfo detail(@NotBlank(message = "节点ID不能为空") String nodeId) {
        var info = nodeRegistryService.detail(nodeId);
        AssertUtils.notNull(info, "节点[" + nodeId + "]不存在");
        return info;
    }

    /**
     * 将节点标记为离线（停止接收新任务；节点重启注册后自动恢复在线）
     *
     * @param nodeId 节点ID
     */
    @Mapping("/offline")
    @Log(module = "集群节点", businessType = BusinessType.UPDATE)
    public void offline(@NotBlank(message = "节点ID不能为空") String nodeId) {
        AssertUtils.notNull(nodeRegistryService.detail(nodeId), "节点[" + nodeId + "]不存在");
        nodeRegistryService.markOffline(nodeId);
    }

    /**
     * 排空/恢复节点：排空后停止接收新任务，在途任务继续完成，供滚动发布使用
     *
     * @param nodeId   节点ID
     * @param draining true=开始排空；false=恢复接收
     */
    @Mapping("/drain")
    @Log(module = "集群节点", businessType = BusinessType.UPDATE)
    public void drain(@NotBlank(message = "节点ID不能为空") String nodeId,
                      @NotNull(message = "draining不能为空") Boolean draining) {
        AssertUtils.notNull(nodeRegistryService.detail(nodeId), "节点[" + nodeId + "]不存在");
        nodeRegistryService.markDraining(nodeId, draining);
    }
}

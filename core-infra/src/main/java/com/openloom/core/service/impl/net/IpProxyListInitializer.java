package com.openloom.core.service.impl.net;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.cluster.NodeInfo;
import com.openloom.core.service.cluster.INodeRegistryService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.utils.ClusterUtils;
import com.openloom.core.utils.IpUtils;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 向 {@link IpUtils} 注入可信代理来源：
 * <ul>
 *     <li>配置项 {@code open-loom.proxy.ip.list}：Nginx 等外部代理地址；</li>
 *     <li>集群存活节点地址：节点间透明转发后，leader 看到的直连对端是入口节点，
 *     必须把节点地址视为可信代理，才能继续解析 X-Forwarded-For 取到真实客户端IP；</li>
 *     <li>配置项 {@code open-loom.proxy.cluster-ip-list}：运营显式追加的内部转发地址/网段，
 *     覆盖节点 host 无法解析或经 NAT 转发的场景。</li>
 * </ul>
 * <p>工具类只保留纯计算，配置与注册表来源留在服务层；节点地址按 10 秒快照，避免逐请求查库。</p>
 */
@Component
public class IpProxyListInitializer {
    private static final long NODE_CACHE_TTL_MS = 10_000L;

    @Inject
    private IConfigService configService;
    @Inject
    private INodeRegistryService nodeRegistryService;

    private volatile List<String> nodeHostCache = List.of();
    private volatile long nodeCacheExpireAt;

    @Init
    public void init() {
        IpUtils.setProxyIpListSupplier(() -> configService.getStringList(ConfigKey.PROXY_IP_LIST));
        IpUtils.addTrustedProxySource(this::clusterNodeHosts);
    }

    /**
     * 集群存活节点可达地址（带 10 秒快照）：节点 host 做 DNS 解析收集 IPv4/IPv6 地址，
     * 解析失败回退原 host；同时并入显式配置的内部转发地址/网段
     *
     * @return 节点地址与显式配置合并后的列表
     */
    private List<String> clusterNodeHosts() {
        var now = System.currentTimeMillis();
        if (now < nodeCacheExpireAt) {
            return nodeHostCache;
        }
        try {
            var hosts = new LinkedHashSet<String>();
            if (ClusterUtils.isClusterMode()) {
                for (var host : nodeRegistryService.listNodes().stream()
                        .map(NodeInfo::host)
                        .filter(StringUtils::isNotEmpty)
                        .distinct()
                        .toList()) {
                    resolveHost(host, hosts);
                }
            }
            var configured = configService.getStringList(ConfigKey.PROXY_CLUSTER_IP_LIST);
            if (ListUtils.isNotEmpty(configured)) {
                for (var item : configured) {
                    var value = item == null ? "" : item.trim();
                    if (!value.isEmpty()) {
                        hosts.add(value);
                    }
                }
            }
            nodeHostCache = List.copyOf(hosts);
        } catch (RuntimeException e) {
            // 节点表短暂不可用时保留上一次快照，避免可信列表瞬间清空导致客户端IP判定回退为节点IP
        }
        nodeCacheExpireAt = now + NODE_CACHE_TTL_MS;
        return nodeHostCache;
    }

    /**
     * 把节点 host 展开为可达 IP 集合：IP 字面量保留原文，域名解析全部地址，失败回退原 host
     *
     * @param host   节点配置的主机地址
     * @param target 结果集
     */
    private void resolveHost(String host, Set<String> target) {
        var value = host.trim();
        target.add(value);
        try {
            for (var address : InetAddress.getAllByName(value)) {
                target.add(address.getHostAddress());
            }
        } catch (UnknownHostException e) {
            // 解析失败保留原 host，后续请求由采样告警暴露配置偏差
        }
    }
}

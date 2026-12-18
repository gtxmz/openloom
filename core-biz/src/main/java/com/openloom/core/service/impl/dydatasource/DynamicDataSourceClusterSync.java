package com.openloom.core.service.impl.dydatasource;

import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.HttpStatus;
import com.openloom.common.exception.NotAllowedException;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.cluster.NodeInfo;
import com.openloom.core.domain.dydatasource.DynamicDataSourceSyncTokenPayload;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.cluster.INodeRegistryService;
import com.openloom.core.utils.ClusterUtils;
import lombok.extern.slf4j.XSlf4j;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 动态数据源集群同步：新建数据源时主节点同步调用其他在线节点准备连接池，任一失败返回失败清单供整体回滚；
 * 回滚时向其他在线节点下发关闭指令（失败只记日志，由删除事件与周期对账兜底）。
 * <p>节点间调用使用一次性令牌鉴权（绑定数据源、目标节点与动作），并校验响应节点身份，
 * 避免 advertise-url 配置重复时误判多个节点都准备成功。</p>
 */
@Component
@XSlf4j
public class DynamicDataSourceClusterSync {
    /**
     * 同步令牌请求头
     */
    public static final String TOKEN_HEADER = "X-Openloom-DyDataSource-Token";
    /**
     * 响应节点ID头
     */
    public static final String NODE_ID_HEADER = "X-Openloom-DyDataSource-Node-Id";
    /**
     * 动作：准备本地连接池
     */
    public static final String ACTION_PREPARE = "prepare";
    /**
     * 动作：关闭本地运行态
     */
    public static final String ACTION_ROLLBACK = "rollback";
    /**
     * 一次性令牌有效期（秒）
     */
    public static final int TOKEN_TTL_SECONDS = 120;

    @Inject
    private INodeRegistryService nodeRegistry;
    @Inject
    private ICacheService cacheService;

    private volatile OkHttpClient client;

    /**
     * 同步请求其他在线节点准备数据源连接池
     *
     * @param dataSourceId 数据源ID
     * @return 失败节点及原因清单；全部成功或非集群/无其他节点时为空
     */
    public List<String> prepareOthers(Long dataSourceId) {
        if (!isClusterMode() || dataSourceId == null) {
            return List.of();
        }
        List<NodeInfo> targets;
        try {
            targets = otherNodes();
        } catch (RuntimeException e) {
            return List.of("获取在线集群节点失败：" + rootMessage(e));
        }
        if (targets.isEmpty()) {
            return List.of();
        }
        return invokeNodes(dataSourceId, ACTION_PREPARE, targets);
    }

    /**
     * 通知其他在线节点关闭本地运行态（尽力而为，失败只记日志，由删除事件与周期对账兜底）
     *
     * @param dataSourceId 数据源ID
     */
    public void rollbackOthers(Long dataSourceId) {
        if (!isClusterMode() || dataSourceId == null) {
            return;
        }
        List<NodeInfo> targets;
        try {
            targets = otherNodes();
        } catch (RuntimeException e) {
            log.error("==> 数据源[{}]回滚时获取在线节点失败（将由删除事件与周期对账兜底）：{}", dataSourceId, rootMessage(e), e);
            return;
        }
        if (targets.isEmpty()) {
            return;
        }
        for (var failure : invokeNodes(dataSourceId, ACTION_ROLLBACK, targets)) {
            log.error("==> 数据源[{}]回滚通知失败（将由删除事件与周期对账兜底）：{}", dataSourceId, failure);
        }
    }

    /**
     * 签发一次性同步令牌
     *
     * @param dataSourceId 数据源ID
     * @param targetNodeId 目标节点ID
     * @param action       动作
     * @return 随机令牌
     */
    public String issueToken(Long dataSourceId, String targetNodeId, String action) {
        var token = StringUtils.randomString(32);
        var payload = new DynamicDataSourceSyncTokenPayload();
        payload.setDataSourceId(dataSourceId);
        payload.setTargetNodeId(targetNodeId);
        payload.setAction(action);
        payload.setExpireAt(ClusterUtils.nowMillis() + TOKEN_TTL_SECONDS * 1000L);
        cacheService.store(CacheKey.DY_DATASOURCE_SYNC_TOKEN + token, payload, TOKEN_TTL_SECONDS);
        return token;
    }

    /**
     * 校验并原子消费一次性同步令牌
     *
     * @param token        随机令牌
     * @param dataSourceId 请求数据源ID
     * @param action       请求动作
     */
    public void validateAndConsumeToken(String token, Long dataSourceId, String action) {
        if (StringUtils.isEmpty(token)) {
            throw new NotAllowedException("缺少节点同步令牌");
        }
        var raw = cacheService.getAndRemove(CacheKey.DY_DATASOURCE_SYNC_TOKEN + token);
        DynamicDataSourceSyncTokenPayload payload = JsonUtils.deserialize(raw, DynamicDataSourceSyncTokenPayload.class);
        if (payload == null) {
            throw new NotAllowedException("节点同步令牌无效或已过期");
        }
        if (payload.getExpireAt() != null && ClusterUtils.nowMillis() > payload.getExpireAt()) {
            throw new NotAllowedException("节点同步令牌已过期");
        }
        if (!action.equals(payload.getAction())) {
            throw new NotAllowedException("节点同步令牌动作不匹配");
        }
        if (dataSourceId == null || !dataSourceId.equals(payload.getDataSourceId())) {
            throw new NotAllowedException("节点同步令牌数据源不匹配");
        }
        if (!currentNodeId().equals(payload.getTargetNodeId())) {
            throw new NotAllowedException("节点同步令牌与当前节点不匹配");
        }
    }

    /**
     * 当前节点ID（子类或单测可覆写）
     *
     * @return 当前节点ID
     */
    public String currentNodeId() {
        return nodeRegistry.getNodeId();
    }

    /**
     * 是否集群模式（子类或单测可覆写）
     *
     * @return 是否集群模式
     */
    protected boolean isClusterMode() {
        return ClusterUtils.isClusterMode();
    }

    private static long cfgLong(String key, long defaultValue) {
        try {
            var cfg = Solon.cfg();
            return cfg == null ? defaultValue : cfg.getLong(key, defaultValue);
        } catch (Throwable e) {
            return defaultValue;
        }
    }

    /**
     * 除本节点外的在线节点清单
     *
     * @return 在线节点列表
     */
    private List<NodeInfo> otherNodes() {
        var self = currentNodeId();
        var nodes = nodeRegistry.listNodes();
        if (nodes == null || nodes.isEmpty()) {
            return List.of();
        }
        return nodes.stream()
                .filter(node -> node != null && !self.equals(node.nodeId()))
                .toList();
    }

    /**
     * 并发调用目标节点，收集失败清单
     *
     * @param dataSourceId 数据源ID
     * @param action       动作
     * @param targets      目标节点
     * @return 失败清单
     */
    private List<String> invokeNodes(Long dataSourceId, String action, List<NodeInfo> targets) {
        var failures = new CopyOnWriteArrayList<String>();
        long timeoutMs = cfgLong(ConfigKey.CLUSTER_DYNAMIC_DATASOURCE_SYNC_TIMEOUT_MS, 30000L);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var tasks = new ArrayList<NodeTask>();
            for (var node : targets) {
                var future = executor.submit(() -> {
                    var failure = invokeNode(dataSourceId, action, node);
                    if (failure != null) {
                        failures.add(failure);
                    }
                });
                tasks.add(new NodeTask(node, future));
            }
            for (var task : tasks) {
                try {
                    task.future().get(timeoutMs + 1000, TimeUnit.MILLISECONDS);
                } catch (TimeoutException e) {
                    task.future().cancel(true);
                    failures.add("节点[" + task.node().nodeId() + "]：调用超时");
                } catch (ExecutionException e) {
                    failures.add("节点[" + task.node().nodeId() + "]：" + rootMessage(e.getCause()));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    failures.add("节点[" + task.node().nodeId() + "]：等待被中断");
                }
            }
        }
        return List.copyOf(failures);
    }

    /**
     * 调用单个节点的内部接口
     *
     * @param dataSourceId 数据源ID
     * @param action       动作
     * @param node         目标节点
     * @return 失败原因；成功返回 null
     */
    private String invokeNode(Long dataSourceId, String action, NodeInfo node) {
        var base = node.advertiseUrl();
        if (StringUtils.isEmpty(base)) {
            return "节点[" + node.nodeId() + "]：缺少对外服务地址(advertise-url)";
        }
        String token;
        try {
            token = issueToken(dataSourceId, node.nodeId(), action);
        } catch (RuntimeException e) {
            return "节点[" + node.nodeId() + "]：签发同步令牌失败：" + rootMessage(e);
        }
        var url = stripTrailingSlash(base) + "/internal/dyDataSource/" + action + "?id=" + dataSourceId;
        var request = new Request.Builder()
                .url(url)
                .header(TOKEN_HEADER, token)
                .post(RequestBody.create(new byte[0], null))
                .build();
        try (var response = client().newCall(request).execute()) {
            if (!response.isSuccessful()) {
                return "节点[" + node.nodeId() + "]：HTTP " + response.code();
            }
            var actualNode = response.header(NODE_ID_HEADER);
            if (!node.nodeId().equals(actualNode)) {
                return "节点[" + node.nodeId() + "]：响应节点标识不一致（实际=" + actualNode + "）";
            }
            var body = response.body() == null ? null : response.body().string();
            ApiResult result = JsonUtils.deserialize(body, ApiResult.class);
            if (result == null) {
                return "节点[" + node.nodeId() + "]：响应内容为空或无法解析";
            }
            if (result.getCode() != HttpStatus.SUCCESS) {
                return "节点[" + node.nodeId() + "]：" + failureMessage(result);
            }
            return null;
        } catch (IOException e) {
            return "节点[" + node.nodeId() + "]：调用失败：" + e.getMessage();
        } catch (RuntimeException e) {
            return "节点[" + node.nodeId() + "]：调用异常：" + rootMessage(e);
        }
    }

    private OkHttpClient client() {
        if (client == null) {
            synchronized (this) {
                if (client == null) {
                    long connectMs = cfgLong(ConfigKey.CLUSTER_FORWARD_CONNECT_TIMEOUT_MS, 3000L);
                    long timeoutMs = cfgLong(ConfigKey.CLUSTER_DYNAMIC_DATASOURCE_SYNC_TIMEOUT_MS, 30000L);
                    client = new OkHttpClient.Builder()
                            .connectTimeout(connectMs, TimeUnit.MILLISECONDS)
                            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                            .retryOnConnectionFailure(false)
                            .build();
                }
            }
        }
        return client;
    }

    private static String stripTrailingSlash(String base) {
        var value = base.trim();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    private static String failureMessage(ApiResult result) {
        if (StringUtils.isNotEmpty(result.getMsg())) {
            return result.getMsg();
        }
        if (StringUtils.isNotEmpty(result.getTitle())) {
            return result.getTitle();
        }
        return "code=" + result.getCode();
    }

    private static String rootMessage(Throwable e) {
        if (e == null) {
            return "";
        }
        Throwable current = e;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        var message = current.getMessage();
        return StringUtils.isEmpty(message) ? current.getClass().getSimpleName() : message;
    }

    private record NodeTask(NodeInfo node, Future<?> future) {
    }
}

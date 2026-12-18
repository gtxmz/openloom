package com.openloom.core.service.impl.dydatasource;

import com.openloom.common.exception.NotAllowedException;
import com.openloom.common.utils.JsonUtils;
import com.openloom.core.domain.cluster.NodeInfo;
import com.openloom.core.domain.cluster.NodeRole;
import com.openloom.core.domain.cluster.NodeStatus;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.cluster.INodeRegistryService;
import com.openloom.core.support.UnsafeAllocator;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 动态数据源集群同步测试：节点身份校验、失败清单收集、回滚通知与一次性令牌语义。
 */
class DynamicDataSourceClusterSyncTest {
    private final List<HttpServer> servers = new ArrayList<>();

    @AfterEach
    void tearDown() {
        for (var server : servers) {
            server.stop(0);
        }
        servers.clear();
    }

    @Test
    void prepareOthersReturnsEmptyWhenAllNodesSucceed() throws Exception {
        var nodeB = startNode("node-b", 200, "{\"code\":200}", "node-b", new CopyOnWriteArrayList<>());
        var nodeC = startNode("node-c", 200, "{\"code\":200}", "node-c", new CopyOnWriteArrayList<>());
        var sync = newSync(List.of(nodeB, nodeC), true);

        var failures = sync.prepareOthers(42L);

        assertTrue(failures.isEmpty(), failures.toString());
        assertEquals(1, nodeB.requests().size());
        assertEquals(1, nodeC.requests().size());
        var request = nodeB.requests().getFirst();
        assertEquals("prepare", request.action());
        assertEquals("42", request.id());
        assertTrue(request.token() != null && !request.token().isBlank());
    }

    @Test
    void prepareOthersCollectsNodeFailureWithReason() throws Exception {
        var nodeB = startNode("node-b", 200, "{\"code\":200}", "node-b", new CopyOnWriteArrayList<>());
        var nodeC = startNode("node-c", 200, "{\"code\":500,\"msg\":\"boom\"}", "node-c", new CopyOnWriteArrayList<>());
        var sync = newSync(List.of(nodeB, nodeC), true);

        var failures = sync.prepareOthers(42L);

        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.getFirst().contains("node-c"), failures.toString());
        assertTrue(failures.getFirst().contains("boom"), failures.toString());
    }

    @Test
    void prepareOthersRejectsMismatchedNodeIdentity() throws Exception {
        var nodeB = startNode("node-b", 200, "{\"code\":200}", "node-x", new CopyOnWriteArrayList<>());
        var sync = newSync(List.of(nodeB), true);

        var failures = sync.prepareOthers(42L);

        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.getFirst().contains("响应节点标识不一致"), failures.toString());
    }

    @Test
    void rollbackOthersNotifiesAllNodesAndDoesNotThrowOnFailure() throws Exception {
        var nodeB = startNode("node-b", 200, "{\"code\":200}", "node-b", new CopyOnWriteArrayList<>());
        var nodeC = startNode("node-c", 200, "{\"code\":500,\"msg\":\"close fail\"}", "node-c", new CopyOnWriteArrayList<>());
        var sync = newSync(List.of(nodeB, nodeC), true);

        assertDoesNotThrow(() -> sync.rollbackOthers(42L));

        assertEquals(1, nodeB.requests().size());
        assertEquals("rollback", nodeB.requests().getFirst().action());
        assertEquals(1, nodeC.requests().size());
        assertEquals("rollback", nodeC.requests().getFirst().action());
    }

    @Test
    void prepareOthersSkipsWhenNotClusterMode() throws Exception {
        var nodeB = startNode("node-b", 200, "{\"code\":200}", "node-b", new CopyOnWriteArrayList<>());
        var sync = newSync(List.of(nodeB), false);

        assertTrue(sync.prepareOthers(42L).isEmpty());
        assertTrue(nodeB.requests().isEmpty());
    }

    @Test
    void tokenIsOneTimeAndBoundToNodeAndAction() throws Exception {
        var sync = newSync(List.of(), true);

        var token = sync.issueToken(7L, "node-a", DynamicDataSourceClusterSync.ACTION_PREPARE);
        assertDoesNotThrow(() -> sync.validateAndConsumeToken(token, 7L, DynamicDataSourceClusterSync.ACTION_PREPARE));
        assertThrows(NotAllowedException.class,
                () -> sync.validateAndConsumeToken(token, 7L, DynamicDataSourceClusterSync.ACTION_PREPARE));

        var wrongNode = sync.issueToken(7L, "node-b", DynamicDataSourceClusterSync.ACTION_PREPARE);
        assertThrows(NotAllowedException.class,
                () -> sync.validateAndConsumeToken(wrongNode, 7L, DynamicDataSourceClusterSync.ACTION_PREPARE));

        var wrongAction = sync.issueToken(7L, "node-a", DynamicDataSourceClusterSync.ACTION_ROLLBACK);
        assertThrows(NotAllowedException.class,
                () -> sync.validateAndConsumeToken(wrongAction, 7L, DynamicDataSourceClusterSync.ACTION_PREPARE));

        assertThrows(NotAllowedException.class, () -> sync.validateAndConsumeToken(null, 7L, DynamicDataSourceClusterSync.ACTION_PREPARE));
    }

    private NodeHandle startNode(String nodeId, int status, String body, String headerNodeId, List<CapturedRequest> requests)
            throws IOException {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/dyDataSource/", exchange -> {
            var path = exchange.getRequestURI().getPath();
            var action = path.substring(path.lastIndexOf('/') + 1);
            var query = exchange.getRequestURI().getQuery();
            var id = query == null ? null : query.replace("id=", "");
            requests.add(new CapturedRequest(action, id,
                    exchange.getRequestHeaders().getFirst(DynamicDataSourceClusterSync.TOKEN_HEADER)));
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add(DynamicDataSourceClusterSync.NODE_ID_HEADER, headerNodeId);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (var out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        servers.add(server);
        var url = "http://127.0.0.1:" + server.getAddress().getPort();
        return new NodeHandle(new NodeInfo(nodeId, "127.0.0.1", server.getAddress().getPort(), url,
                NodeRole.FOLLOWER, 0L, NodeStatus.ONLINE, LocalDateTime.now(), LocalDateTime.now(), "1.0"), requests);
    }

    private TestSync newSync(List<NodeHandle> otherNodes, boolean clusterMode) throws Exception {
        var nodes = new ArrayList<NodeInfo>();
        nodes.add(new NodeInfo("node-a", "127.0.0.1", 8080, "http://127.0.0.1:8080",
                NodeRole.LEADER, 1L, NodeStatus.ONLINE, LocalDateTime.now(), LocalDateTime.now(), "1.0"));
        otherNodes.forEach(handle -> nodes.add(handle.info()));
        INodeRegistryService registry = (INodeRegistryService) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{INodeRegistryService.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getNodeId" -> "node-a";
                    case "listNodes" -> nodes;
                    default -> defaultValue(method.getReturnType());
                });
        Map<String, String> store = new ConcurrentHashMap<>();
        ICacheService cache = (ICacheService) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{ICacheService.class}, (proxy, method, args) -> {
                    if ("store".equals(method.getName()) && args != null && args.length == 3) {
                        store.put((String) args[0], JsonUtils.serialize(args[1]));
                        return null;
                    }
                    if ("getAndRemove".equals(method.getName()) && args != null && args.length == 1) {
                        return store.remove((String) args[0]);
                    }
                    if ("getString".equals(method.getName()) && args != null && args.length == 1) {
                        return store.get((String) args[0]);
                    }
                    return defaultValue(method.getReturnType());
                });
        var sync = UnsafeAllocator.allocate(TestSync.class);
        setField(sync, "nodeRegistry", registry);
        setField(sync, "cacheService", cache);
        sync.clusterMode = clusterMode;
        return sync;
    }

    private static Object defaultValue(Class<?> type) {
        if (type == boolean.class) {
            return false;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == double.class) {
            return 0D;
        }
        return null;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = DynamicDataSourceClusterSync.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private record CapturedRequest(String action, String id, String token) {
    }

    private record NodeHandle(NodeInfo info, List<CapturedRequest> requests) {
    }

    /**
     * 可注入集群开关的测试子类
     */
    private static class TestSync extends DynamicDataSourceClusterSync {
        private boolean clusterMode = true;

        @Override
        protected boolean isClusterMode() {
            return clusterMode;
        }
    }
}

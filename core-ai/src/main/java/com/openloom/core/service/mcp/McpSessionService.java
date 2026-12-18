package com.openloom.core.service.mcp;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.core.domain.cache.CacheValue;
import com.openloom.core.domain.mcp.McpCaller;
import com.openloom.core.domain.mcp.McpSessionInfo;
import com.openloom.core.domain.mcp.SysMcpKeyEntity;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.listener.LockedVoidListener;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.cache.ILockService;
import com.openloom.core.service.config.IConfigService;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * MCP 在线会话：客户端 initialize 后登记到缓存，每次请求续期，超时自动消失。
 * <p>与在线用户同机制走 {@link ICacheService}（单机 Caffeine / 集群 Redisson），
 * 任何异常只记日志，不影响协议主流程</p>
 */
@Component
@XSlf4j
public class McpSessionService implements IMcpSessionService {
    /**
     * Streamable HTTP 传输
     */
    public static final String TRANSPORT_HTTP = "streamable-http";
    /**
     * 旧版 HTTP+SSE 传输
     */
    public static final String TRANSPORT_SSE = "sse";
    /**
     * 未配置存活时间时的默认值（30 分钟）
     */
    private static final int DEFAULT_TTL_SECONDS = 1800;
    /**
     * 会话标识最大长度
     */
    private static final int MAX_SESSION_ID_LEN = 64;
    /**
     * 会话写操作的分布式锁等待秒数
     */
    private static final long SESSION_LOCK_WAIT_SECONDS = 5L;
    @Inject
    protected ICacheService cacheService;
    @Inject
    protected IConfigService configService;
    @Inject
    protected ILockService lockService;
    @Inject
    protected EasyEntityQuery masterDb;

    /**
     * 登记或续期会话：不存在时新建（记录密钥、用户、IP 与首次活跃时间），已存在时保留首次活跃时间并刷新最近活跃时间
     *
     * @param serverKey       服务键
     * @param sessionId       会话标识
     * @param caller          调用方信息
     * @param transport       传输方式
     * @param clientName      客户端名称
     * @param clientVersion   客户端版本
     * @param protocolVersion 客户端协议版本
     */
    public void registerOrTouch(String serverKey, @Nullable String sessionId, @Nullable McpCaller caller,
                                String transport, @Nullable String clientName, @Nullable String clientVersion,
                                @Nullable String protocolVersion) {
        if (!usable(serverKey, sessionId)) {
            return;
        }
        try {
            var key = key(serverKey, sessionId);
            withSessionLock(key, "MCP会话登记", () -> {
                var now = LocalDateTime.now();
                var info = cacheService.get(key, McpSessionInfo.class);
                if (info == null) {
                    info = new McpSessionInfo();
                    info.setSessionId(sessionId);
                    info.setServerKey(serverKey);
                    info.setFirstActive(now);
                    if (caller != null) {
                        info.setKeyId(caller.keyId());
                        info.setUserId(caller.userId());
                        info.setIp(caller.ip());
                    }
                }
                if (StringUtils.isNotEmpty(transport)) {
                    info.setTransport(transport);
                }
                if (StringUtils.isNotEmpty(protocolVersion)) {
                    info.setProtocolVersion(protocolVersion);
                }
                if (StringUtils.isNotEmpty(clientName)) {
                    info.setClientName(truncate(clientName, 100));
                }
                if (StringUtils.isNotEmpty(clientVersion)) {
                    info.setClientVersion(truncate(clientVersion, 50));
                }
                info.setLastActive(now);
                cacheService.store(key, info, ttlSeconds());
            });
        } catch (Throwable e) {
            log.warn("[MCP] 会话登记失败，serverKey={},sessionId={}", serverKey, sessionId, e);
        }
    }

    /**
     * 续期已存在的会话（不新建，避免伪造标识刷键）
     *
     * @param serverKey 服务键
     * @param sessionId 会话标识
     */
    public void touch(String serverKey, @Nullable String sessionId) {
        if (!usable(serverKey, sessionId)) {
            return;
        }
        try {
            var key = key(serverKey, sessionId);
            withSessionLock(key, "MCP会话续期", () -> {
                var info = cacheService.get(key, McpSessionInfo.class);
                if (info == null) {
                    return;
                }
                info.setLastActive(LocalDateTime.now());
                cacheService.store(key, info, ttlSeconds());
            });
        } catch (Throwable e) {
            log.warn("[MCP] 会话续期失败，serverKey={},sessionId={}", serverKey, sessionId, e);
        }
    }

    /**
     * 标记会话是否持有活跃的 SSE 推送长连接（仅在已登记会话上生效，不新建）
     *
     * @param serverKey 服务键
     * @param sessionId 会话标识
     * @param connected 是否持有长连接
     */
    public void markConnected(String serverKey, @Nullable String sessionId, boolean connected) {
        if (!usable(serverKey, sessionId)) {
            return;
        }
        try {
            var key = key(serverKey, sessionId);
            withSessionLock(key, "MCP会话连接状态", () -> {
                var info = cacheService.get(key, McpSessionInfo.class);
                if (info == null) {
                    return;
                }
                info.setConnected(connected);
                cacheService.store(key, info, ttlSeconds());
            });
        } catch (Throwable e) {
            log.warn("[MCP] 会话连接状态更新失败，serverKey={},sessionId={}", serverKey, sessionId, e);
        }
    }

    /**
     * 登记会话归属节点（旧版 SSE 长连接所在节点）：message/DELETE 在其他节点未命中时据此转发
     *
     * @param serverKey 服务键
     * @param sessionId 会话标识
     * @param nodeId    归属节点ID
     */
    public void claimNode(String serverKey, @Nullable String sessionId, @Nullable String nodeId) {
        if (!usable(serverKey, sessionId) || StringUtils.isEmpty(nodeId)) {
            return;
        }
        try {
            var key = key(serverKey, sessionId);
            withSessionLock(key, "MCP会话归属节点", () -> {
                var info = cacheService.get(key, McpSessionInfo.class);
                if (info == null) {
                    return;
                }
                info.setNodeId(nodeId);
                cacheService.store(key, info, ttlSeconds());
            });
        } catch (Throwable e) {
            log.warn("[MCP] 会话归属节点登记失败，serverKey={},sessionId={}", serverKey, sessionId, e);
        }
    }

    /**
     * 在会话粒度分布式锁内执行读改写：多节点并发续期/改连接状态/改归属节点时不会互相覆盖丢更新
     *
     * @param cacheKey 会话缓存键（已含租户前缀语义，用于派生锁键）
     * @param name     锁业务名（用于锁等待日志展示）
     * @param action   锁内执行的操作
     */
    private void withSessionLock(String cacheKey, String name, LockedVoidListener action) {
        if (lockService == null) {
            try {
                action.onLocked();
            } catch (RuntimeException e) {
                throw e;
            } catch (Throwable e) {
                throw new IllegalStateException(e);
            }
            return;
        }
        lockService.tryLock(LockKey.MCP_SESSION_EDIT + cacheKey, name, SESSION_LOCK_WAIT_SECONDS, TimeUnit.SECONDS, action);
    }

    /**
     * 读取会话
     *
     * @param serverKey 服务键
     * @param sessionId 会话标识
     * @return 会话信息，不存在时返回 null
     */
    @Nullable
    @Override
    public McpSessionInfo get(String serverKey, @Nullable String sessionId) {
        if (!usable(serverKey, sessionId)) {
            return null;
        }
        try {
            return cacheService.get(key(serverKey, sessionId), McpSessionInfo.class);
        } catch (Throwable e) {
            log.warn("[MCP] 读取会话失败，serverKey={},sessionId={}", serverKey, sessionId, e);
            return null;
        }
    }

    /**
     * 结束会话
     *
     * @param serverKey 服务键
     * @param sessionId 会话标识
     */
    public void remove(String serverKey, @Nullable String sessionId) {
        if (!usable(serverKey, sessionId)) {
            return;
        }
        try {
            cacheService.remove(key(serverKey, sessionId));
        } catch (Throwable e) {
            log.warn("[MCP] 会话移除失败，serverKey={},sessionId={}", serverKey, sessionId, e);
        }
    }

    /**
     * 管理端会话列表（当前租户，按最近活跃倒序，补充密钥与用户展示信息）
     * <p>会话缓存键走租户前缀隔离，getList 自动只扫描当前租户的会话</p>
     *
     * @param serverKey 服务键，为空时返回当前租户全部服务的会话
     * @return 会话列表
     */
    public List<McpSessionInfo> listForAdmin(@Nullable String serverKey) {
        var pattern = StringUtils.isEmpty(serverKey)
                ? CacheKey.MCP_SESSION + "*" : CacheKey.MCP_SESSION + serverKey + ":*";
        List<CacheValue<McpSessionInfo>> rows;
        try {
            rows = cacheService.getList(pattern, McpSessionInfo.class);
        } catch (Throwable e) {
            log.warn("[MCP] 读取会话列表失败，pattern={}", pattern, e);
            return List.of();
        }
        var list = rows.stream()
                .map(item -> item.value)
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(McpSessionInfo::getLastActive,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
        fillDisplay(list);
        return list;
    }

    /**
     * 补充密钥名称、密钥掩码与用户展示名
     */
    private void fillDisplay(List<McpSessionInfo> list) {
        if (list.isEmpty()) {
            return;
        }
        var keyIds = list.stream().map(McpSessionInfo::getKeyId).filter(Objects::nonNull).distinct().toList();
        var keyById = loadKeys(keyIds);
        var userIds = list.stream().map(info -> {
            var key = keyById.get(info.getKeyId());
            return key != null && key.getUserId() != null ? key.getUserId() : info.getUserId();
        }).filter(Objects::nonNull).distinct().toList();
        var userById = loadUsers(userIds);
        for (var info : list) {
            var key = keyById.get(info.getKeyId());
            if (key != null) {
                info.setKeyName(key.getName());
                info.setMaskedKey(MASKED_ACCESS_KEY);
            }
            var userId = key != null && key.getUserId() != null ? key.getUserId() : info.getUserId();
            var user = userById.get(userId);
            if (user != null) {
                info.setUser(displayName(user));
            }
        }
    }

    /**
     * 批量加载密钥（忽略租户过滤）
     */
    private Map<Long, SysMcpKeyEntity> loadKeys(List<Long> keyIds) {
        if (keyIds.isEmpty()) {
            return Map.of();
        }
        try {
            return masterDb.queryable(SysMcpKeyEntity.class)
                    .configure(config -> config.setConfigureArgument(
                            Map.of(EasyQueryConfigType.IGNORE_COMP, List.of(SysMcpKeyEntity.class))))
                    .where(key -> key.id().in(keyIds))
                    .toList().stream()
                    .collect(Collectors.toMap(SysMcpKeyEntity::getId, Function.identity(), (a, _) -> a));
        } catch (Throwable e) {
            log.warn("[MCP] 补全会话密钥信息失败", e);
            return Map.of();
        }
    }

    /**
     * 批量加载用户（忽略租户过滤与逻辑删除）
     */
    private Map<Long, SysUserEntity> loadUsers(List<Long> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        try {
            return masterDb.queryable(SysUserEntity.class)
                    .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                    .where(user -> user.id().in(userIds))
                    .toList().stream()
                    .collect(Collectors.toMap(SysUserEntity::getId, Function.identity(), (a, _) -> a));
        } catch (Throwable e) {
            log.warn("[MCP] 补全会话用户信息失败", e);
            return Map.of();
        }
    }

    /**
     * 当前会话存活时间（秒）
     *
     * @return 存活时间，配置非法时返回默认值
     */
    private int ttlSeconds() {
        Integer ttl = configService.getInteger(ConfigKey.MCP_SESSION_TTL);
        return ttl != null && ttl > 0 ? ttl : DEFAULT_TTL_SECONDS;
    }

    /**
     * 缓存键
     */
    private static String key(String serverKey, String sessionId) {
        return CacheKey.MCP_SESSION + serverKey + ":" + sessionId;
    }

    /**
     * 会话标识与键是否可用于登记
     */
    private static boolean usable(@Nullable String serverKey, @Nullable String sessionId) {
        return StringUtils.isNotEmpty(serverKey) && StringUtils.isNotEmpty(sessionId)
                && sessionId.length() <= MAX_SESSION_ID_LEN && sessionId.chars().allMatch(McpSessionService::isSessionIdChar);
    }

    /**
     * 会话标识允许的字符：字母、数字、下划线、中划线
     */
    private static boolean isSessionIdChar(int ch) {
        return ch >= 'a' && ch <= 'z' || ch >= 'A' && ch <= 'Z' || ch >= '0' && ch <= '9'
                || ch == '_' || ch == '-';
    }

    /**
     * 截断文本
     */
    private static String truncate(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }

    /**
     * 密钥掩码：库中只存摘要，明文仅创建时返回一次
     */
    private static final String MASKED_ACCESS_KEY = "olk_****";

    /**
     * 账号展示名：账号(姓名)
     */
    private static String displayName(SysUserEntity user) {
        var account = user.getAccount() == null ? "" : user.getAccount();
        var name = user.getName() == null ? "" : user.getName();
        if (name.isEmpty()) {
            return account;
        }
        return account.isEmpty() ? name : account + "(" + name + ")";
    }
}

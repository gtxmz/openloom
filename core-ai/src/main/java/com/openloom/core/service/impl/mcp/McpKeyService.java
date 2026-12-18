package com.openloom.core.service.impl.mcp;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.InsertException;
import com.openloom.common.exception.UpdateException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.HashUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.domain.dyapi.SysDyApiEntity;
import com.openloom.core.domain.mcp.McpKeyDTO;
import com.openloom.core.domain.mcp.McpKeyGrantToolDTO;
import com.openloom.core.domain.mcp.McpKeyGrantTreeDTO;
import com.openloom.core.domain.mcp.McpKeyQuery;
import com.openloom.core.domain.mcp.McpKeySaveDTO;
import com.openloom.core.domain.mcp.McpKeySaveResult;
import com.openloom.core.domain.mcp.SysMcpCallLogEntity;
import com.openloom.core.domain.mcp.SysMcpKeyEntity;
import com.openloom.core.domain.mcp.SysMcpKeyToolEntity;
import com.openloom.core.domain.mcp.SysMcpServerDTO;
import com.openloom.core.domain.mcp.SysMcpServerEntity;
import com.openloom.core.domain.mcp.SysMcpToolEntity;
import com.openloom.core.domain.mcp.proxy.SysMcpKeyEntityProxy;
import com.openloom.core.domain.user.SimpleSysUserDTO;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.mcp.IMcpKeyService;
import com.openloom.core.service.user.IUserService;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.validator.IpValidator;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.Valid;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * MCP 密钥实现：密钥与授权清单管理、端点鉴权查询。
 * <p>密钥与令牌管理（sys_token）完全解耦，归属账号只作为租户、数据权限与审计的身份锚点；
 * 密钥能访问哪些工具完全由授权清单决定。环境本地资源，不参与配置同步</p>
 */
@Valid
@Component
public class McpKeyService extends BaseService<SysMcpKeyEntity, SysMcpKeyEntityProxy> implements IMcpKeyService {
    /**
     * IP 白名单上限
     */
    private static final int MAX_IP_LIST = 10;
    /**
     * 业务名称（锁等待提示用）
     */
    private static final String BUSINESS_NAME = "MCP密钥";
    /**
     * 明文凭据前缀：便于识别凭据类型并支持泄漏告警规则
     */
    private static final String ACCESS_KEY_PREFIX = "olk_";
    /**
     * 列表展示掩码：明文凭据仅在创建时返回一次，库中只存摘要
     */
    private static final String MASKED_ACCESS_KEY = ACCESS_KEY_PREFIX + "****";

    @Inject
    protected IUserService userService;

    @Override
    @SuperAdmin
    public EasyPageResult<McpKeyDTO> getPageList(McpKeyQuery param) {
        final List<Long> matchUserIds = StringUtils.isEmpty(param.getUser()) ? null
                : db.queryable(SysUserEntity.class)
                .where(u -> u.or(() -> {
                    u.account().like(param.getUser());
                    u.name().like(param.getUser());
                }))
                .select(u -> u.FETCHER.id())
                .toList().stream()
                .map(SysUserEntity::getId)
                .filter(Objects::nonNull)
                .toList();
        var page = query(k -> {
            if (matchUserIds != null) {
                if (matchUserIds.isEmpty()) {
                    //账号关键字无匹配：直接空结果
                    k.id().isNull();
                } else {
                    k.userId().in(matchUserIds);
                }
            }
        }).whereObject(param)
                .orderByObject(param.getSortParam() != null, param.getSortParam())
                .select(McpKeyDTO.class)
                .toPageResult(param.getPageNum(), param.getPageSize());
        var list = page.getData();
        if (list.isEmpty()) {
            return page;
        }
        var ids = list.stream().map(McpKeyDTO::getId).filter(Objects::nonNull).toList();
        var scopeById = scopeCounts(ids);
        var userNameById = userNames(list.stream().map(McpKeyDTO::getUserId).filter(Objects::nonNull).distinct().toList());
        var lastCallById = lastCallTimes(ids);
        for (var item : list) {
            item.setMaskedKey(MASKED_ACCESS_KEY);
            item.setUser(userNameById.get(item.getUserId()));
            var scope = scopeById.get(item.getId());
            item.setServerCount(scope == null ? 0 : scope.serverCount);
            item.setToolCount(scope == null ? 0 : scope.toolCount);
            item.setGrants(scope == null ? List.of() : List.copyOf(scope.grants));
            item.setLastCallTime(lastCallById.get(item.getId()));
        }
        return page;
    }

    @Override
    @SuperAdmin
    public McpKeyDTO getById(@NonNull Long id) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "MCP密钥ID[" + id + "]不存在");
        var dto = entity.toVo();
        dto.setMaskedKey(MASKED_ACCESS_KEY);
        dto.setUser(userNames(List.of(entity.getUserId())).get(entity.getUserId()));
        var toolIds = db.queryable(SysMcpKeyToolEntity.class)
                .where(g -> g.keyId().eq(id))
                .select(g -> g.FETCHER.toolId())
                .toList().stream()
                .map(SysMcpKeyToolEntity::getToolId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        dto.setToolIds(toolIds);
        var scope = scopeCounts(List.of(id)).get(id);
        dto.setServerCount(scope == null ? 0 : scope.serverCount);
        dto.setToolCount(scope == null ? 0 : scope.toolCount);
        dto.setLastCallTime(lastCallTimes(List.of(id)).get(id));
        return dto;
    }

    @Override
    @Lock(value = LockKey.MCP_KEY_EDIT, name = BUSINESS_NAME)
    @Transaction
    @CacheRemove(tags = CacheKey.MCP_KEY_TAG)
    @SuperAdmin
    public McpKeySaveResult save(McpKeySaveDTO dto) {
        var name = dto.getName() == null ? "" : dto.getName().trim();
        AssertUtils.notEmpty(name, "密钥名称不能为空");
        //名称应用层唯一（不建唯一索引：逻辑删除会撞索引）
        AssertUtils.isFalse(query(k -> {
            k.name().eq(name);
            if (dto.getId() != null) {
                k.id().ne(dto.getId());
            }
        }).any(), "密钥名称[" + name + "]已存在");
        assertOwner(dto.getUserId());
        var ips = normalizeIps(dto.getAllowedIpList());
        if (dto.getOverdueTime() != null) {
            AssertUtils.isTrue(dto.getOverdueTime().isAfter(LocalDateTime.now()), "过期时间不能早于当前时间");
        }
        var toolIds = dto.getToolIds() == null ? List.<Long>of()
                : dto.getToolIds().stream().filter(Objects::nonNull).distinct().toList();
        AssertUtils.notEmpty(toolIds, "请至少授权一个工具");
        var tools = db.queryable(SysMcpToolEntity.class)
                .where(t -> t.id().in(toolIds))
                .toList();
        AssertUtils.isTrue(tools.size() == toolIds.size(), "授权工具中存在已删除的工具，请刷新后重新勾选");
        var result = new McpKeySaveResult();
        if (dto.getId() == null) {
            var entity = new SysMcpKeyEntity();
            entity.setId(IdUtils.getId());
            var plainAccessKey = ACCESS_KEY_PREFIX + IdUtils.getSimpleUUID().replace("-", "");
            //只存摘要，明文仅本次返回
            entity.setAccessKey(HashUtils.sha256(plainAccessKey));
            applyFields(entity, name, dto, ips);
            if (insert(entity) == 0) {
                throw new InsertException();
            }
            replaceGrants(entity.getId(), tools);
            result.setId(entity.getId());
            result.setAccessKey(plainAccessKey);
            return result;
        }
        var entity = queryById(dto.getId());
        AssertUtils.notNull(entity, "MCP密钥ID[" + dto.getId() + "]不存在");
        applyFields(entity, name, dto, ips);
        if (update(entity) == 0) {
            throw new UpdateException();
        }
        replaceGrants(entity.getId(), tools);
        result.setId(entity.getId());
        return result;
    }

    @Override
    @Lock(value = LockKey.MCP_KEY_EDIT, name = BUSINESS_NAME)
    @Transaction
    @CacheRemove(tags = CacheKey.MCP_KEY_TAG)
    @SuperAdmin
    public void delete(@NonNull List<Long> ids) {
        AssertUtils.notEmpty(ids, "请选择要删除的密钥");
        deleteByIds(ids);
        db.deletable(SysMcpKeyToolEntity.class).where(g -> g.keyId().in(ids)).executeRows();
    }

    @Override
    public List<McpKeyGrantTreeDTO> grantTree() {
        var servers = db.queryable(SysMcpServerEntity.class)
                .orderBy(s -> s.id().asc())
                .select(SysMcpServerDTO.class)
                .toList();
        if (servers.isEmpty()) {
            return List.of();
        }
        var serverIds = servers.stream().map(SysMcpServerDTO::getId).filter(Objects::nonNull).toList();
        var tools = db.queryable(SysMcpToolEntity.class)
                .where(t -> t.serverId().in(serverIds))
                .orderBy(t -> t.sort().asc())
                .orderBy(t -> t.createTime().asc())
                .toList();
        var apiIds = tools.stream().map(SysMcpToolEntity::getApiId).filter(Objects::nonNull).distinct().toList();
        final Set<Long> publishedApiIds = apiIds.isEmpty() ? Set.of()
                : db.queryable(SysDyApiEntity.class)
                .where(a -> {
                    a.id().in(apiIds);
                    a.enable().eq(true);
                    a.version().gt(0);
                })
                .select(a -> a.FETCHER.id())
                .toList().stream()
                .map(SysDyApiEntity::getId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        var toolsByServer = tools.stream()
                .filter(t -> t.getServerId() != null)
                .collect(Collectors.groupingBy(SysMcpToolEntity::getServerId, LinkedHashMap::new, Collectors.toList()));
        var result = new ArrayList<McpKeyGrantTreeDTO>(servers.size());
        for (var server : servers) {
            var tree = new McpKeyGrantTreeDTO();
            tree.setServerId(server.getId());
            tree.setServerKey(server.getServerKey());
            tree.setName(server.getName());
            var prefix = StringUtils.isEmpty(server.getToolNamePrefix()) ? "" : server.getToolNamePrefix();
            var items = new ArrayList<McpKeyGrantToolDTO>();
            for (var tool : toolsByServer.getOrDefault(server.getId(), List.of())) {
                var item = new McpKeyGrantToolDTO();
                item.setId(tool.getId());
                item.setToolName(tool.getToolName());
                item.setExternalName(prefix + tool.getToolName());
                item.setPublished(Boolean.TRUE.equals(tool.getEnable()) && publishedApiIds.contains(tool.getApiId()));
                items.add(item);
            }
            tree.setTools(items);
            result.add(tree);
        }
        return result;
    }

    @Override
    @Cache(key = CacheKey.MCP_KEY_ACCESS + "${accessKeyHash}", seconds = 300, tags = CacheKey.MCP_KEY_TAG)
    @Nullable
    public McpKeyDTO getByAccessKeyHash(@Nullable String accessKeyHash) {
        if (StringUtils.isEmpty(accessKeyHash)) {
            return null;
        }
        var entity = query(k -> k.accessKey().eq(accessKeyHash)).firstOrNull();
        return entity == null ? null : entity.toVo();
    }

    @Override
    @Cache(key = CacheKey.MCP_KEY_TOOL + "${keyId}:${serverId}", seconds = 300, tags = CacheKey.MCP_KEY_TAG)
    @NonNull
    public List<Long> authorizedToolIds(@Nullable Long keyId, @Nullable Long serverId) {
        if (keyId == null || serverId == null) {
            return List.of();
        }
        return db.queryable(SysMcpKeyToolEntity.class)
                .where(g -> {
                    g.keyId().eq(keyId);
                    g.serverId().eq(serverId);
                })
                .select(g -> g.FETCHER.toolId())
                .toList().stream()
                .map(SysMcpKeyToolEntity::getToolId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    /**
     * 校验归属账号存在、启用且未过期
     *
     * @param userId 归属账号ID
     */
    private void assertOwner(@Nullable Long userId) {
        AssertUtils.notNull(userId, "归属账号不能为空");
        var user = userService.getById(userId);
        AssertUtils.notNull(user, "归属账号ID[" + userId + "]不存在");
        AssertUtils.isTrue(Boolean.TRUE.equals(user.getEnable()), "归属账号已停用，不能用于密钥");
        AssertUtils.isTrue(user.getOverdueTime() == null || user.getOverdueTime().isAfter(LocalDateTime.now()),
                "归属账号已过期，不能用于密钥");
    }

    /**
     * 写入密钥可编辑字段（凭据与归属关系不变）
     *
     * @param entity 密钥实体
     * @param name   密钥名称
     * @param dto    保存入参
     * @param ips    规范化后的 IP 白名单
     */
    private void applyFields(SysMcpKeyEntity entity, String name, McpKeySaveDTO dto, @Nullable List<String> ips) {
        entity.setName(name);
        entity.setUserId(dto.getUserId());
        entity.setAllowedIpList(ips);
        entity.setOverdueTime(dto.getOverdueTime());
        entity.setEnable(Boolean.TRUE.equals(dto.getEnable()));
        entity.setRemark(dto.getRemark());
    }

    /**
     * 重写授权清单：先删后插（同一事务与锁内）
     *
     * @param keyId 密钥ID
     * @param tools 授权工具实体清单
     */
    private void replaceGrants(Long keyId, List<SysMcpToolEntity> tools) {
        db.deletable(SysMcpKeyToolEntity.class).where(g -> g.keyId().eq(keyId)).executeRows();
        for (var tool : tools) {
            var grant = new SysMcpKeyToolEntity();
            grant.setId(IdUtils.getId());
            grant.setKeyId(keyId);
            grant.setServerId(tool.getServerId());
            grant.setToolId(tool.getId());
            if (db.insertable(grant).executeRows() == 0) {
                throw new InsertException();
            }
        }
    }

    /**
     * 规范化 IP 白名单：去空、去重、逐个校验格式并限制数量
     *
     * @param source 原始 IP 清单
     * @return 规范化后的清单（空返回null表示不限）
     */
    @Nullable
    private List<String> normalizeIps(@Nullable List<String> source) {
        if (source == null || source.isEmpty()) {
            return null;
        }
        var result = new ArrayList<String>(source.size());
        for (var item : source) {
            var ip = item == null ? "" : item.trim();
            if (ip.isEmpty()) {
                continue;
            }
            AssertUtils.isFalse(IpValidator.getInstance().verifyFailed(ip), "IP地址[" + ip + "]格式不正确");
            if (!result.contains(ip)) {
                result.add(ip);
            }
        }
        AssertUtils.isTrue(result.size() <= MAX_IP_LIST, "允许的IP列表不能超过" + MAX_IP_LIST + "个");
        return result.isEmpty() ? null : result;
    }

    /**
     * 统计各密钥授权范围（服务数、工具数与授权明细）
     *
     * @param keyIds 密钥ID列表
     * @return 密钥ID → 授权范围
     */
    private Map<Long, ScopeCount> scopeCounts(List<Long> keyIds) {
        var map = new HashMap<Long, ScopeCount>();
        if (keyIds.isEmpty()) {
            return map;
        }
        var grants = db.queryable(SysMcpKeyToolEntity.class)
                .where(g -> g.keyId().in(keyIds))
                .select(g -> g.FETCHER.keyId().serverId().toolId())
                .toList();
        var servers = new HashMap<Long, Set<Long>>();
        for (var grant : grants) {
            if (grant.getKeyId() == null) {
                continue;
            }
            var scope = map.computeIfAbsent(grant.getKeyId(), _ -> new ScopeCount());
            scope.toolCount++;
            if (grant.getServerId() != null) {
                servers.computeIfAbsent(grant.getKeyId(), _ -> new LinkedHashSet<>()).add(grant.getServerId());
            }
        }
        servers.forEach((keyId, set) -> map.get(keyId).serverCount = set.size());
        fillGrantNames(map, grants);
        return map;
    }

    /**
     * 填充授权明细（服务名 / 工具名），已删除的工具跳过
     *
     * @param map    授权范围映射
     * @param grants 授权行
     */
    private void fillGrantNames(Map<Long, ScopeCount> map, List<SysMcpKeyToolEntity> grants) {
        var toolIds = grants.stream().map(SysMcpKeyToolEntity::getToolId).filter(Objects::nonNull).distinct().toList();
        if (toolIds.isEmpty()) {
            return;
        }
        var toolNameById = db.queryable(SysMcpToolEntity.class)
                .where(t -> t.id().in(toolIds))
                .select(t -> t.FETCHER.id().serverId().toolName())
                .toList().stream()
                .filter(t -> t.getId() != null && t.getToolName() != null)
                .collect(Collectors.toMap(SysMcpToolEntity::getId, SysMcpToolEntity::getToolName, (a, _) -> a));
        var serverIds = grants.stream().map(SysMcpKeyToolEntity::getServerId).filter(Objects::nonNull).distinct().toList();
        var serverNameById = serverIds.isEmpty() ? Map.<Long, String>of()
                : db.queryable(SysMcpServerEntity.class)
                .where(s -> s.id().in(serverIds))
                .select(s -> s.FETCHER.id().name())
                .toList().stream()
                .filter(s -> s.getId() != null && s.getName() != null)
                .collect(Collectors.toMap(SysMcpServerEntity::getId, SysMcpServerEntity::getName, (a, _) -> a));
        for (var grant : grants) {
            var scope = map.get(grant.getKeyId());
            var toolName = grant.getToolId() == null ? null : toolNameById.get(grant.getToolId());
            if (scope == null || toolName == null) {
                continue;
            }
            var serverName = grant.getServerId() == null ? null : serverNameById.get(grant.getServerId());
            scope.grants.add((serverName == null ? "" : serverName + " / ") + toolName);
        }
    }

    /**
     * 批量取归属账号展示名（账号(姓名)）
     *
     * @param userIds 账号ID列表
     * @return 账号ID → 展示名
     */
    private Map<Long, String> userNames(List<Long> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        return userService.getByIds(userIds, null).stream()
                .collect(Collectors.toMap(SimpleSysUserDTO::getId, this::displayName, (a, _) -> a));
    }

    /**
     * 账号展示名
     *
     * @param user 账号
     * @return 账号(姓名)
     */
    private String displayName(SimpleSysUserDTO user) {
        var account = user.getAccount() == null ? "" : user.getAccount();
        var name = user.getName() == null ? "" : user.getName();
        if (name.isEmpty()) {
            return account;
        }
        return account.isEmpty() ? name : account + "(" + name + ")";
    }

    /**
     * 批量取最近调用时间（取各密钥调用日志的最新一条）
     *
     * @param keyIds 密钥ID列表
     * @return 密钥ID → 最近调用时间
     */
    private Map<Long, LocalDateTime> lastCallTimes(List<Long> keyIds) {
        var map = new HashMap<Long, LocalDateTime>();
        for (var keyId : keyIds) {
            var row = db.queryable(SysMcpCallLogEntity.class)
                    .where(l -> l.keyId().eq(keyId))
                    .orderBy(l -> l.createTime().desc())
                    .limit(1)
                    .select(l -> l.FETCHER.createTime())
                    .firstOrNull();
            if (row != null && row.getCreateTime() != null) {
                map.put(keyId, row.getCreateTime());
            }
        }
        return map;
    }

    /**
     * 授权范围计数
     */
    private static final class ScopeCount {
        /**
         * 授权服务数
         */
        private int serverCount;
        /**
         * 授权工具数
         */
        private int toolCount;
        /**
         * 授权明细（服务名 / 工具名）
         */
        private final Set<String> grants = new LinkedHashSet<>();
    }
}
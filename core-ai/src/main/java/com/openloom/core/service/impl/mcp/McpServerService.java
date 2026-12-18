package com.openloom.core.service.impl.mcp;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;
import com.openloom.common.annotation.Lock;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.InsertException;
import com.openloom.common.exception.UpdateException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.dyapi.DyApiCrudEnum;
import com.openloom.core.domain.dyapi.DyApiTypeEnum;
import com.openloom.core.domain.dyapi.SysDyApiDTO;
import com.openloom.core.domain.dyapi.SysDyApiEntity;
import com.openloom.core.domain.mcp.*;
import com.openloom.core.domain.mcp.proxy.SysMcpServerEntityProxy;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.dyapi.IDynamicApiService;
import com.openloom.core.service.mcp.IMcpServerService;
import com.openloom.common.utils.IdUtils;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.Valid;

import java.util.*;
import java.util.stream.Collectors;

/**
 * MCP 服务编排实现：服务 CRUD、工具挂载。
 * <p>服务/工具均纳入配置同步清单，正式区冻结由 easy-query 执行器层统一拦截，本类不重复判定。
 * 密钥（sys_mcp_key）与授权清单为本环境本地资源，不参与配置同步</p>
 */
@Valid
@Component
public class McpServerService extends BaseService<SysMcpServerEntity, SysMcpServerEntityProxy>
        implements IMcpServerService, TableSyncProvider {
    /**
     * 本模块负责启动同步的表（服务、工具、密钥、密钥授权、调用日志）
     */
    public static final Class<?>[] SYNC_TABLES = {SysMcpServerEntity.class, SysMcpToolEntity.class,
            SysMcpKeyEntity.class, SysMcpKeyToolEntity.class, SysMcpCallLogEntity.class};
    /**
     * 工具默认最大返回行数
     */
    private static final int DEFAULT_MAX_ROWS = 100;

    @Inject
    protected IMcpServerService self;
    @Inject
    protected IDynamicApiService dyApiService;

    /**
     * 业务名称（锁等待提示用）
     */
    protected final String businessName = "MCP服务";

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    @Override
    @Cache(key = CacheKey.MCP_SERVER_KEY + "${id}", seconds = 3600, tags = CacheKey.MCP_SERVER_TAG)
    @SuperAdmin
    public SysMcpServerDTO getById(@Nullable Long id) {
        var dto = queryById(id, SysMcpServerDTO.class);
        AssertUtils.notNull(dto, "MCP服务ID[" + id + "]不存在");
        return dto;
    }

    @Override
    @SuperAdmin
    public EasyPageResult<SysMcpServerDTO> getPageList(SysMcpServerQuery query) {
        var page = query()
                .whereObject(query)
                .orderByObject(query.getSortParam() != null, query.getSortParam())
                .select(SysMcpServerDTO.class)
                .toPageResult(query.getPageNum(), query.getPageSize());
        var list = page.getData();
        var ids = list.stream().map(SysMcpServerDTO::getId).filter(Objects::nonNull).toList();
        if (!ids.isEmpty()) {
            var toolCounts = countTools(ids);
            var keyCounts = countKeys(ids);
            for (var item : list) {
                item.setToolCount(toolCounts.getOrDefault(item.getId(), 0));
                item.setTokenCount(keyCounts.getOrDefault(item.getId(), 0));
            }
        }
        return page;
    }

    /**
     * 统计各服务的工具数（MCP 规模小，单列查询后内存归并）
     *
     * @param serverIds 服务ID列表
     * @return 服务ID → 工具数
     */
    private Map<Long, Integer> countTools(List<Long> serverIds) {
        var rows = db.queryable(SysMcpToolEntity.class)
                .where(t -> t.serverId().in(serverIds))
                .select(t -> t.FETCHER.serverId())
                .toList();
        return rows.stream().filter(t -> t.getServerId() != null)
                .collect(Collectors.groupingBy(SysMcpToolEntity::getServerId, Collectors.summingInt(_ -> 1)));
    }

    /**
     * 统计各服务被多少个密钥授权（同一密钥授权多个工具只计一次）
     *
     * @param serverIds 服务ID列表
     * @return 服务ID → 密钥数
     */
    private Map<Long, Integer> countKeys(List<Long> serverIds) {
        var rows = db.queryable(SysMcpKeyToolEntity.class)
                .where(g -> g.serverId().in(serverIds))
                .select(g -> g.FETCHER.serverId().keyId())
                .toList();
        var serverKeys = new HashMap<Long, Set<Long>>();
        for (var row : rows) {
            if (row.getServerId() == null || row.getKeyId() == null) {
                continue;
            }
            serverKeys.computeIfAbsent(row.getServerId(), _ -> new HashSet<>()).add(row.getKeyId());
        }
        var result = new HashMap<Long, Integer>(serverKeys.size());
        serverKeys.forEach((serverId, keys) -> result.put(serverId, keys.size()));
        return result;
    }

    @Override
    @Lock(value = LockKey.MCP_SERVER_EDIT, name = businessName)
    @Transaction
    @CacheRemove(keys = CacheKey.MCP_SERVER_KEY + "${dto.id}",
            tags = CacheKey.MCP_SERVER_TAG + "," + CacheKey.MCP_TOOL_TAG)
    @SuperAdmin
    public Long save(SysMcpServerDTO dto) {
        var serverKey = dto.getServerKey() == null ? "" : dto.getServerKey().trim();
        AssertUtils.notEmpty(serverKey, "服务键不能为空");
        //服务键是 URL 路径段与缓存键的组成部分：应用层唯一校验（不建唯一索引，逻辑删除会撞索引）
        AssertUtils.isFalse(query(s -> {
            s.serverKey().eq(serverKey);
            if (dto.getId() != null) {
                s.id().ne(dto.getId());
            }
        }).any(), "服务键[" + serverKey + "]已存在");
        var prefix = StringUtils.isEmpty(dto.getToolNamePrefix()) ? null : dto.getToolNamePrefix().trim();
        if (dto.getId() == null) {
            var entity = dto.toEntity();
            entity.setId(IdUtils.getId());
            entity.setServerKey(serverKey);
            entity.setToolNamePrefix(prefix);
            entity.setAiEnabled(Boolean.TRUE.equals(dto.getAiEnabled()));
            if (insert(entity) == 0) {
                throw new InsertException();
            }
            return entity.getId();
        }
        var entity = queryById(dto.getId());
        AssertUtils.notNull(entity, "MCP服务ID[" + dto.getId() + "]不存在");
        entity.setServerKey(serverKey);
        entity.setName(dto.getName());
        entity.setRemark(dto.getRemark());
        entity.setEnable(dto.getEnable());
        entity.setAiEnabled(Boolean.TRUE.equals(dto.getAiEnabled()));
        entity.setToolNamePrefix(prefix);
        if (update(entity) == 0) {
            throw new UpdateException();
        }
        return entity.getId();
    }

    @Override
    @Lock(value = LockKey.MCP_SERVER_EDIT, name = businessName)
    @Transaction
    @CacheRemove(tags = CacheKey.MCP_SERVER_TAG + "," + CacheKey.MCP_TOOL_TAG + "," + CacheKey.MCP_KEY_TAG + "," + CacheKey.DY_API_TAG)
    @SuperAdmin
    public void delete(@NonNull List<Long> ids) {
        AssertUtils.notEmpty(ids, "请选择要删除的服务");
        var apiIds = db.queryable(SysMcpToolEntity.class)
                .where(t -> t.serverId().in(ids))
                .select(t -> t.FETCHER.apiId()).toList()
                .stream().map(SysMcpToolEntity::getApiId).filter(Objects::nonNull).distinct().toList();
        deleteByIds(ids);
        db.deletable(SysMcpToolEntity.class).where(t -> t.serverId().in(ids)).executeRows();
        db.deletable(SysMcpKeyToolEntity.class).where(g -> g.serverId().in(ids)).executeRows();
        //服务删除后其工具绑定的 MCP 内建接口不再有引用，一并逻辑删除
        dyApiService.deleteOrphanMcpApis(apiIds);
    }

    @Override
    @Lock(value = LockKey.MCP_SERVER_EDIT, name = businessName)
    @CacheRemove(tags = CacheKey.MCP_SERVER_TAG + "," + CacheKey.MCP_TOOL_TAG)
    @SuperAdmin
    public void changeStatus(@NonNull List<Long> ids, @NonNull Boolean enable) {
        AssertUtils.notEmpty(ids, "请选择要变更的服务");
        updatable(s -> s.id().in(ids)).setColumns(s -> s.enable().set(enable)).executeRows();
    }

    @Override
    public List<SysMcpToolDTO> toolList(@NonNull Long serverId) {
        var list = db.queryable(SysMcpToolEntity.class)
                .where(t -> t.serverId().eq(serverId))
                .orderBy(t -> t.sort().asc())
                .orderBy(t -> t.createTime().asc())
                .select(SysMcpToolDTO.class)
                .toList();
        if (list.isEmpty()) {
            return list;
        }
        var apiIds = list.stream().map(SysMcpToolDTO::getApiId).filter(Objects::nonNull).distinct().toList();
        if (apiIds.isEmpty()) {
            return list;
        }
        var apiById = db.queryable(SysDyApiEntity.class)
                .where(a -> a.id().in(apiIds))
                .select(SysDyApiDTO.class)
                .toList().stream()
                .collect(Collectors.toMap(SysDyApiDTO::getId, a -> a, (a, _) -> a));
        for (var item : list) {
            var api = apiById.get(item.getApiId());
            if (api == null) {
                continue;
            }
            item.setApiName(api.getName());
            item.setApiPath(api.getPath());
            item.setApiType(api.getApiType());
            item.setApiCrudType(api.getCrudType());
            item.setApiVersion(api.getVersion());
            item.setApiOrigin(api.getOrigin());
        }
        return list;
    }

    @Override
    @Lock(value = LockKey.MCP_SERVER_EDIT, name = businessName)
    @Transaction
    @CacheRemove(tags = CacheKey.MCP_TOOL_TAG + "," + CacheKey.DY_API_TAG)
    @SuperAdmin
    public Long toolSave(SysMcpToolDTO dto) {
        AssertUtils.notNull(dto.getServerId(), "所属服务不能为空");
        var server = queryById(dto.getServerId());
        AssertUtils.notNull(server, "MCP服务ID[" + dto.getServerId() + "]不存在");
        var toolName = dto.getToolName() == null ? "" : dto.getToolName().trim();
        AssertUtils.notEmpty(toolName, "工具名不能为空");
        //服务内工具名唯一（对外名 = 前缀 + 工具名，同一服务前缀相同，等价于工具名唯一）
        AssertUtils.isFalse(db.queryable(SysMcpToolEntity.class).where(t -> {
            t.serverId().eq(dto.getServerId());
            t.toolName().eq(toolName);
            if (dto.getId() != null) {
                t.id().ne(dto.getId());
            }
        }).any(), "工具名[" + toolName + "]在该服务中已存在");

        var oldTool = dto.getId() == null ? null
                : db.queryable(SysMcpToolEntity.class).whereById(dto.getId()).firstOrNull();
        if (dto.getId() != null) {
            AssertUtils.notNull(oldTool, "工具ID[" + dto.getId() + "]不存在");
            AssertUtils.isTrue(Objects.equals(oldTool.getServerId(), dto.getServerId()), "工具不允许迁移到其它服务");
        }

        var apiId = dto.getApiId();
        var draft = dto.getApiDraft();
        if (draft != null) {
            //内联定义只允许维护 MCP 内建接口；动态接口的定义在动态接口菜单中维护
            if (oldTool != null && oldTool.getApiId() != null && dyApiService.getMcpApiById(oldTool.getApiId()) == null) {
                throw new ArgumentException("该工具绑定的是动态接口，不允许在MCP内修改其定义");
            }
            draft.setId(oldTool == null ? null : oldTool.getApiId());
            if (StringUtils.isEmpty(draft.getName())) {
                draft.setName(toolName);
            }
            apiId = dyApiService.saveMcpApi(draft);
        }
        AssertUtils.notNull(apiId, "绑定的动态接口不能为空");
        final var resolvedApiId = apiId;
        var boundApi = db.queryable(SysDyApiEntity.class)
                .where(a -> a.id().eq(resolvedApiId))
                .select(SysDyApiDTO.class)
                .firstOrNull();
        AssertUtils.notNull(boundApi, "动态接口ID[" + resolvedApiId + "]不存在");

        //最大返回行数只对「表绑定 + 列表查询」接口生效（McpArgumentBridge 仅在该组合下压 pageSize），
        //其余接口存空，避免界面显示一个不生效的上限误导使用者
        var maxRowsApplicable = boundApi.getApiType() == DyApiTypeEnum.TABLE
                && boundApi.getCrudType() == DyApiCrudEnum.LIST;
        var maxRows = !maxRowsApplicable ? null
                : dto.getMaxRows() == null ? DEFAULT_MAX_ROWS : Math.max(1, dto.getMaxRows());
        if (oldTool == null) {
            var entity = dto.toEntity();
            entity.setId(IdUtils.getId());
            entity.setApiId(apiId);
            entity.setToolName(toolName);
            //默认只读：写操作需显式关闭
            entity.setReadonly(!Boolean.FALSE.equals(dto.getReadonly()));
            entity.setMaxRows(maxRows);
            entity.setSort(dto.getSort() == null ? 0 : dto.getSort());
            if (db.insertable(entity).executeRows() == 0) {
                throw new InsertException();
            }
            return entity.getId();
        }
        var oldApiId = oldTool.getApiId();
        oldTool.setApiId(apiId);
        oldTool.setToolName(toolName);
        oldTool.setTitle(dto.getTitle());
        oldTool.setDescription(dto.getDescription());
        oldTool.setReadonly(!Boolean.FALSE.equals(dto.getReadonly()));
        oldTool.setMaxRows(maxRows);
        oldTool.setTimeout(dto.getTimeout());
        oldTool.setSort(dto.getSort() == null ? 0 : dto.getSort());
        oldTool.setEnable(dto.getEnable());
        if (db.updatable(oldTool).executeRows() == 0) {
            throw new UpdateException();
        }
        //改绑后原 MCP 内建接口若无其它工具引用则清理
        if (oldApiId != null && !Objects.equals(oldApiId, apiId)) {
            dyApiService.deleteOrphanMcpApis(List.of(oldApiId));
        }
        return oldTool.getId();
    }

    @Override
    @Lock(value = LockKey.MCP_SERVER_EDIT, name = businessName)
    @Transaction
    @CacheRemove(tags = CacheKey.MCP_TOOL_TAG + "," + CacheKey.MCP_KEY_TAG + "," + CacheKey.DY_API_TAG)
    @SuperAdmin
    public void toolDelete(@NonNull List<Long> ids) {
        AssertUtils.notEmpty(ids, "请选择要删除的工具");
        var apiIds = db.queryable(SysMcpToolEntity.class)
                .where(t -> t.id().in(ids))
                .select(t -> t.FETCHER.apiId()).toList()
                .stream().map(SysMcpToolEntity::getApiId).filter(Objects::nonNull).distinct().toList();
        db.deletable(SysMcpToolEntity.class).whereByIds(ids).executeRows();
        db.deletable(SysMcpKeyToolEntity.class).where(g -> g.toolId().in(ids)).executeRows();
        //工具删除后其绑定的 MCP 内建接口若无其它引用则清理
        dyApiService.deleteOrphanMcpApis(apiIds);
    }

    @Override
    @SuperAdmin
    @Nullable
    public SysDyApiDTO toolApiGetById(@Nullable Long apiId) {
        return dyApiService.getMcpApiById(apiId);
    }

    @Override
    @Cache(key = CacheKey.MCP_SERVER_KEY + "key:${serverKey}", seconds = 3600, tags = CacheKey.MCP_SERVER_TAG)
    @Nullable
    public SysMcpServerDTO getEnabledByKey(@Nullable String serverKey) {
        if (StringUtils.isEmpty(serverKey)) {
            return null;
        }
        return query(s -> {
            s.serverKey().eq(serverKey);
            s.enable().eq(true);
        }).select(SysMcpServerDTO.class).firstOrNull();
    }

    @Override
    @Cache(key = CacheKey.MCP_SERVER_KEY + "ai", seconds = 600, tags = CacheKey.MCP_SERVER_TAG)
    @NonNull
    public List<SysMcpServerDTO> listAiEnabled() {
        return query(s -> {
            s.enable().eq(true);
            s.aiEnabled().eq(true);
        }).orderBy(s -> s.id().asc()).select(SysMcpServerDTO.class).toList();
    }
}
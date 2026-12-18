package com.openloom.core.service.impl.dypage;

import com.openloom.common.exception.*;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.utils.TreeUtils;
import com.openloom.common.annotation.Lock;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.core.kernel.common.VersionListDTO;
import com.openloom.core.domain.dypage.DictPropsCompleter;
import com.openloom.core.domain.dypage.DynamicPageComponents;
import com.openloom.core.domain.dypage.DynamicPageQuery;
import com.openloom.core.domain.dypage.ShareGrants;
import com.openloom.core.domain.dypage.SysDynamicPageDTO;
import com.openloom.core.domain.dypage.SysDynamicPageEntity;
import com.openloom.core.domain.dypage.SysDynamicPageVersionDTO;
import com.openloom.core.domain.dypage.SysDynamicPageVersionEntity;
import com.openloom.core.domain.dypage.proxy.SysDynamicPageEntityProxy;
import com.openloom.core.domain.user.SimpleSysUserDTO;
import com.openloom.core.cache.OpenloomCacheExecutor;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.seed.ISeedImportService;
import com.openloom.core.service.seed.SeedImportSupport;
import com.openloom.core.service.dypage.IDynamicPageService;
import com.openloom.core.service.menu.IMenuService;
import com.openloom.core.service.perm.IPermService;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.domain.dypage.DynamicPageShareGuard;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.utils.VersionUtils;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.util.ArrayDeque;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import com.openloom.core.service.impl.bizDesign.BizModelMetaService;

@Component
@Valid
@XSlf4j
public class DynamicPageService extends BaseService<SysDynamicPageEntity, SysDynamicPageEntityProxy>
        implements IDynamicPageService, TableSyncProvider, ISeedImportService {
    protected final String businessName = "动态页面";
    @Inject
    protected IPermService permService;
    @Inject
    protected IMenuService menuService;
    @Inject
    protected IDynamicPageService self;
    @Inject
    protected BizModelMetaService modelMetaService;
    @Inject
    protected IUserService userService;
    @Inject
    protected ICacheService cacheService;

    @Override
    public Set<Class<?>> seedEntityTypes() {
        return Set.of(SysDynamicPageEntity.class);
    }

    @Override
    public int importSeed(Class<?> entityType, Collection<?> rows) {
        SeedImportSupport.checkEntityType(this, entityType);
        if (rows == null || rows.isEmpty()) {
            return 0;
        }
        int inserted = (int) insertSeed(rows);
        afterTranCommit(() -> OpenloomCacheExecutor.remove(cacheService, null,
                CacheKey.DYNAMIC_PAGE_TAG + "," + CacheKey.AI_PAGE_APP_TAG));
        return inserted;
    }

    @Override
    @Lock(value = LockKey.DYNAMIC_PAGE_EDIT, name = businessName)
    @Transaction
    @CacheRemove(keys = CacheKey.DYNAMIC_PAGE_ID + ":${pageDTO.id}",
            tags = CacheKey.AI_PAGE_APP_TAG + "," + CacheKey.DYNAMIC_PAGE_TAG)
    public void addOrUpdate(@NotNull @Validated SysDynamicPageDTO pageDTO) {
        AssertUtils.isTrue(Boolean.TRUE.equals(pageDTO.getIsDir()), "页面请通过保存草稿/发布接口保存");
        if (pageDTO.getIsDir()) {
            pageDTO.setSchema(null);
            pageDTO.setPlatform(null);
        }
        if (pageDTO.getParentId() != null) {
            var parent = query(dp -> dp.id().eq(pageDTO.getParentId())).select(dp -> dp.FETCHER.id().enable()).firstOrNull();
            AssertUtils.notNull(parent, "父级ID[" + pageDTO.getParentId() + "]不存在");
            AssertUtils.isTrue(pageDTO.getId() != null || parent.getEnable(), "父级ID[" + pageDTO.getParentId() + "]已停用");
        }
        var entity = pageDTO.toEntity();
        if (pageDTO.getId() == null) {//新增
            if (!pageDTO.getIsDir()) {
                AssertUtils.notNull(pageDTO.getPlatform(), "平台类型不能为空");
            }
            AssertUtils.isFalse(query(dp -> dp.name().eq(pageDTO.getName())).any(), "名称[" + pageDTO.getName() + "]已存在");
            entity.setId(IdUtils.getId());
            entity.setVersion(0);
            entity.setMaxVersion(0);
            setAncestors(entity);
            if (insert(entity) == 0) {
                throw new InsertException();
            }
        } else {//更新
            AssertUtils.isTrue(query(dp -> dp.id().eq(pageDTO.getId())).any(), "ID[" + pageDTO.getId() + "]不存在");
            AssertUtils.isFalse(query(dp -> {
                dp.name().eq(pageDTO.getName());
                dp.id().ne(pageDTO.getId());
            }).any(), "名称[" + pageDTO.getName() + "]已存在");
            setAncestors(entity);
            if (updatable(entity).setIgnoreColumns(dp -> dp.FETCHER.platform().shareable().shareLoginRequired()
                    .version().maxVersion().draftSchema().draftUpdateTime()).executeRows() == 0) {
                throw new UpdateException();
            }
        }
        setAncestors(entity);
    }

    @Override
    @Lock(value = LockKey.DYNAMIC_PAGE_EDIT, name = businessName)
    @Transaction
    @CacheRemove(keys = CacheKey.DYNAMIC_PAGE_ID + ":${pageDTO.id}", tags = CacheKey.DYNAMIC_PAGE_TAG)
    public Long saveDraft(@NotNull @Validated SysDynamicPageDTO pageDTO) {
        AssertUtils.isFalse(Boolean.TRUE.equals(pageDTO.getIsDir()), "文件夹不支持版本草稿");
        checkPageSchemaJson(pageDTO.getSchema());
        if (pageDTO.getId() == null) {
            AssertUtils.notNull(pageDTO.getPlatform(), "平台类型不能为空");
            AssertUtils.isFalse(query(dp -> dp.name().eq(pageDTO.getName())).any(), "名称[" + pageDTO.getName() + "]已存在");
            checkParent(pageDTO.getParentId(), true);
            var entity = pageDTO.toEntity();
            entity.setId(IdUtils.getId());
            entity.setVersion(0);
            entity.setMaxVersion(0);
            entity.setSchema(null);
            entity.setDraftSchema(pageDTO.getSchema());
            entity.setDraftUpdateTime(LocalDateTime.now());
            if (insert(entity) == 0) {
                throw new InsertException();
            }
            setAncestors(entity);
            return entity.getId();
        }
        var entity = queryById(pageDTO.getId());
        AssertUtils.notNull(entity, "ID[" + pageDTO.getId() + "]不存在");
        AssertUtils.isFalse(Boolean.TRUE.equals(entity.getIsDir()), "文件夹不支持版本草稿");
        AssertUtils.isFalse(query(dp -> {
            dp.name().eq(pageDTO.getName());
            dp.id().ne(pageDTO.getId());
        }).any(), "名称[" + pageDTO.getName() + "]已存在");
        checkParent(pageDTO.getParentId(), false);
        applyPageMeta(entity, pageDTO);
        entity.setDraftSchema(pageDTO.getSchema());
        entity.setDraftUpdateTime(LocalDateTime.now());
        setAncestors(entity);
        if (updatable(entity).executeRows() == 0) {
            throw new UpdateException();
        }
        return entity.getId();
    }

    @Override
    @Lock(value = LockKey.DYNAMIC_PAGE_EDIT, name = businessName)
    @Transaction
    @CacheRemove(keys = CacheKey.DYNAMIC_PAGE_ID + ":${pageDTO.id}",
            tags = CacheKey.DYNAMIC_PAGE_TAG + "," + CacheKey.AI_PAGE_APP_TAG)
    public boolean publish(@NotNull @Validated SysDynamicPageDTO pageDTO) {
        AssertUtils.notNull(pageDTO.getId(), "页面ID不能为空");
        AssertUtils.isFalse(Boolean.TRUE.equals(pageDTO.getIsDir()), "文件夹不支持版本发布");
        AssertUtils.notEmpty(pageDTO.getName(), "页面名称不能为空");
        AssertUtils.notNull(pageDTO.getSort(), "排序不能为空");
        AssertUtils.notNull(pageDTO.getEnable(), "是否启用不能为空");
        var entity = queryById(pageDTO.getId());
        AssertUtils.notNull(entity, "ID[" + pageDTO.getId() + "]不存在");
        AssertUtils.isFalse(Boolean.TRUE.equals(entity.getIsDir()), "文件夹不支持版本发布");
        AssertUtils.isFalse(query(dp -> {
            dp.name().eq(pageDTO.getName());
            dp.id().ne(pageDTO.getId());
        }).any(), "名称[" + pageDTO.getName() + "]已存在");
        checkParent(pageDTO.getParentId(), false);
        var hasDraft = StringUtils.isNotEmpty(entity.getDraftSchema());
        var content = StringUtils.isNotEmpty(pageDTO.getSchema()) ? pageDTO.getSchema()
                : hasDraft ? entity.getDraftSchema() : entity.getSchema();
        checkPageSchemaJson(content);
        applyPageMeta(entity, pageDTO);
        if (!VersionUtils.shouldCreateVersion(hasDraft, entity.getVersion(), content, entity.getSchema())
                && Objects.equals(entity.getName(), pageDTO.getName())) {
            setAncestors(entity);
            if (updatable(entity).executeRows() == 0) {
                throw new UpdateException();
            }
            return false;
        }
        var next = VersionUtils.nextVersion(entity.getMaxVersion(), entity.getVersion(), maxPageVersionRow(entity.getId()));
        var ver = new SysDynamicPageVersionEntity();
        ver.setId(IdUtils.getId());
        ver.setPageId(entity.getId());
        ver.setVersion(next);
        ver.setSchema(content);
        if (db.insertable(ver).executeRows() == 0) {
            throw new InsertException();
        }
        entity.setSchema(content);
        entity.setVersion(next);
        entity.setMaxVersion(next);
        entity.setDraftSchema(null);
        entity.setDraftUpdateTime(null);
        setAncestors(entity);
        if (updatable(entity).executeRows() == 0) {
            throw new UpdateException();
        }
        return true;
    }

    @Override
    public @NonNull VersionListDTO<SysDynamicPageVersionDTO> getVersions(
            @NotNull(message = "id不能为空") Long id,
            @NotNull(message = "页码不能为空") Integer pageNum,
            @NotNull(message = "每页条数不能为空") Integer pageSize) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "ID[" + id + "]不存在");
        var page = db.queryable(SysDynamicPageVersionEntity.class)
                .where(v -> v.pageId().eq(id))
                .orderBy(v -> v.version().desc())
                .select(SysDynamicPageVersionDTO.class)
                .toPageResult(pageNum, pageSize);
        var result = new VersionListDTO<SysDynamicPageVersionDTO>();
        result.setCurrentVersion(entity.getVersion() == null ? 0 : entity.getVersion());
        result.setLatestVersion(VersionUtils.latestVersion(entity.getVersion(), maxPageVersionRow(id)));
        var rows = page.getData();
        fillCreatorNames(rows);
        result.setList(rows);
        result.setTotal(page.getTotal());
        result.setPageNum((long) pageNum);
        result.setPageSize((long) pageSize);
        return result;
    }

    /**
     * 回填版本行发布人姓名
     *
     * @param rows 版本行
     */
    private void fillCreatorNames(List<SysDynamicPageVersionDTO> rows) {
        var ids = rows.stream().map(SysDynamicPageVersionDTO::getCreateBy)
                .filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return;
        }
        var nameById = userService.getByIds(ids, null).stream()
                .collect(Collectors.toMap(SimpleSysUserDTO::getId, SimpleSysUserDTO::getName, (a, _) -> a));
        rows.forEach(row -> row.setCreateByName(nameById.get(row.getCreateBy())));
    }

    @Override
    @Lock(value = LockKey.DYNAMIC_PAGE_EDIT, name = businessName)
    @Transaction
    @CacheRemove(keys = CacheKey.DYNAMIC_PAGE_ID + ":${id}",
            tags = CacheKey.DYNAMIC_PAGE_TAG + "," + CacheKey.AI_PAGE_APP_TAG)
    public void restoreVersion(@NotNull(message = "id不能为空") Long id,
                               @NotNull(message = "版本号不能为空") Integer version) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "ID[" + id + "]不存在");
        AssertUtils.isFalse(Boolean.TRUE.equals(entity.getIsDir()), "文件夹不支持版本恢复");
        var ver = db.queryable(SysDynamicPageVersionEntity.class)
                .where(v -> {
                    v.pageId().eq(id);
                    v.version().eq(version);
                }).firstOrNull();
        AssertUtils.notNull(ver, "版本[" + version + "]不存在");
        AssertUtils.isFalse(Objects.equals(entity.getVersion(), version), "版本[" + version + "]已是当前生效版本");
        entity.setSchema(ver.getSchema());
        entity.setVersion(version);
        var pageName = extractPageName(ver.getSchema());
        if (StringUtils.isNotEmpty(pageName)) {
            entity.setName(pageName);
        }
        if (updatable(entity).executeRows() == 0) {
            throw new UpdateException();
        }
    }

    @Override
    @Lock(value = LockKey.DYNAMIC_PAGE_EDIT, name = businessName)
    @Transaction
    @CacheRemove(keys = CacheKey.DYNAMIC_PAGE_ID + ":${id}", tags = CacheKey.DYNAMIC_PAGE_TAG)
    public void deleteVersion(@NotNull(message = "id不能为空") Long id,
                              @NotNull(message = "版本号不能为空") Integer version) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "ID[" + id + "]不存在");
        AssertUtils.isFalse(Objects.equals(entity.getVersion(), version), "当前生效版本[" + version + "]不允许删除");
        var rows = db.deletable(SysDynamicPageVersionEntity.class)
                .where(v -> {
                    v.pageId().eq(id);
                    v.version().eq(version);
                }).executeRows();
        AssertUtils.isTrue(rows > 0, "版本[" + version + "]不存在");
    }

    /**
     * 校验页面配置JSON可解析（保存草稿仅做解析级校验，允许半成品）
     *
     * @param schema 页面配置JSON
     */
    private void checkPageSchemaJson(String schema) {
        if (StringUtils.isEmpty(schema)) {
            return;
        }
        try {
            JsonUtils.deserialize(schema);
        } catch (Exception e) {
            throw new BusinessException("页面配置JSON格式不正确", e.getMessage());
        }
    }

    /**
     * 校验父级文件夹
     *
     * @param parentId       父级ID
     * @param requireEnabled 是否要求父级启用（新增场景要求）
     */
    private void checkParent(Long parentId, boolean requireEnabled) {
        if (parentId == null) {
            return;
        }
        var parent = query(dp -> dp.id().eq(parentId)).select(dp -> dp.FETCHER.id().isDir().enable()).firstOrNull();
        AssertUtils.notNull(parent, "父级ID[" + parentId + "]不存在");
        AssertUtils.isTrue(Boolean.TRUE.equals(parent.getIsDir()), "父级ID[" + parentId + "]不是文件夹");
        if (requireEnabled) {
            AssertUtils.isTrue(Boolean.TRUE.equals(parent.getEnable()), "父级ID[" + parentId + "]已停用");
        }
    }

    /**
     * 应用页面可即时生效的元数据
     *
     * @param entity 页面实体
     * @param dto    页面配置
     */
    private void applyPageMeta(SysDynamicPageEntity entity, SysDynamicPageDTO dto) {
        entity.setName(dto.getName());
        entity.setParentId(dto.getParentId());
        entity.setSort(dto.getSort());
        entity.setEnable(dto.getEnable());
        if (dto.getShareable() != null) {
            entity.setShareable(dto.getShareable());
        }
        if (dto.getShareLoginRequired() != null) {
            entity.setShareLoginRequired(dto.getShareLoginRequired());
        }
    }

    /**
     * 读取页面版本表现存最大版本号
     *
     * @param pageId 页面ID
     * @return 最大版本号（无版本为0）
     */
    private int maxPageVersionRow(Long pageId) {
        var row = db.queryable(SysDynamicPageVersionEntity.class)
                .where(v -> v.pageId().eq(pageId))
                .orderBy(v -> v.version().desc())
                .select(v -> v.FETCHER.version())
                .firstOrNull();
        return row == null || row.getVersion() == null ? 0 : row.getVersion();
    }

    /**
     * 从页面配置JSON中提取页面名称
     *
     * @param schema 页面配置JSON
     * @return 页面名称；无法提取时为null
     */
    private String extractPageName(String schema) {
        if (StringUtils.isEmpty(schema)) {
            return null;
        }
        try {
            Object parsed = JsonUtils.deserialize(schema);
            if (parsed instanceof Map<?, ?> map && map.get("pageName") != null) {
                return String.valueOf(map.get("pageName"));
            }
        } catch (Exception e) {
            log.warn("解析动态页面配置JSON失败", e);
        }
        return null;
    }

    @Override
    @Lock(value = LockKey.DYNAMIC_PAGE_EDIT, name = businessName)
    @CacheRemove(keys = CacheKey.DYNAMIC_PAGE_ID + ":${id}", tags = CacheKey.AI_PAGE_APP_TAG)
    public void setEnable(@NotNull(message = "id不能为空") Long id, @NotNull(message = "是否启用不能为空") Boolean enable) {
        var entity = query(dp -> dp.id().eq(id)).select(dp -> dp.FETCHER.id().isDir()).firstOrNull();
        AssertUtils.isTrue(entity != null, "ID[" + id + "]不存在");
        updatable(dp -> dp.id().eq(id)).setColumns(dp -> dp.enable().set(enable)).executeRows();
        if (entity.getIsDir()) {
            //如果是文件夹，还需要同步更新所有子页面/文件夹的状态（祖籍串首尾带逗号，like(",id,")精确分段匹配）
            updatable(dp -> dp.ancestors().like("," + id + ","))
                    .setColumns(dp -> dp.enable().set(enable))
                    .executeRows();
        }
    }

    @Override
    @CacheRemove(keys = CacheKey.DYNAMIC_PAGE_ID + ":${id}")
    public void setShare(@NotNull(message = "id不能为空") Long id,
                         @NotNull(message = "是否启用分享不能为空") Boolean shareable,
                         @NotNull(message = "是否需要登录不能为空") Boolean shareLoginRequired) {
        var entity = query(dp -> dp.id().eq(id)).select(dp -> dp.FETCHER.id().isDir().enable()).firstOrNull();
        AssertUtils.notNull(entity, "ID[" + id + "]不存在");
        AssertUtils.isTrue(!entity.getIsDir(), "ID[" + id + "]对应的是文件夹，不能设置分享");
        AssertUtils.isTrue(entity.getEnable(), "ID[" + id + "]已停用");
        updatable(dp -> dp.id().eq(id)).setColumns(dp -> {
            dp.shareable().set(shareable);
            dp.shareLoginRequired().set(shareLoginRequired);
        }).executeRows();
    }

    @Override
    @Lock(value = LockKey.DYNAMIC_PAGE_EDIT, name = businessName)
    @Transaction
    @CacheRemove(keys = CacheKey.DYNAMIC_PAGE_ID + ":${id}", tags = CacheKey.AI_PAGE_APP_TAG)
    public void delete(@NotNull(message = "id不能为空") Long id) {
        var entity = query(dp -> dp.id().eq(id)).select(dp -> dp.FETCHER.id().isDir()).firstOrNull();
        AssertUtils.notNull(entity, "ID[" + id + "]不存在");
        if (entity.getIsDir()) {
            //祖籍串首尾带逗号，like(",id,")精确分段匹配
            AssertUtils.isFalse(query(dp -> dp.ancestors().like("," + id + ",")).any(), "ID[" + id + "]对应文件夹有下级页面，请确认其为空后再删除");
        }
        var menu = menuService.getMenuByDyPageId(id);
        if (menu != null) {
            throw new NotAllowedException("您要删除的动态页面有处于绑定中的菜单[" + menu.getName() + "]");
        }
        if (deleteById(id) == 0) {
            throw new DeleteException();
        }
        db.deletable(SysDynamicPageVersionEntity.class)
                .where(v -> v.pageId().eq(id))
                .executeRows();
    }

    @Override
    @Cache(key = CacheKey.DYNAMIC_PAGE_ID + ":${id}", seconds = 3600 * 8, tags = CacheKey.DYNAMIC_PAGE_TAG)
    public @NonNull SysDynamicPageDTO getById(@NotNull(message = "id不能为空") Long id) {
        var dto = query(dp -> dp.id().eq(id)).select(SysDynamicPageDTO.class).firstOrNull();
        AssertUtils.notNull(dto, "您请求的动态页面不存在");
        AssertUtils.isTrue(dto.getEnable(), "您请求的动态页面已停用");
        dto.setHasDraft(dto.getDraftUpdateTime() != null);
        dto.setLatestVersion(VersionUtils.latestVersion(dto.getVersion(), maxPageVersionRow(id)));
        if (Boolean.TRUE.equals(dto.getHasDraft())) {
            var draft = query(dp -> dp.id().eq(id)).select(dp -> dp.FETCHER.draftSchema()).firstOrNull();
            dto.setDraftSchema(draft == null ? null : draft.getDraftSchema());
        }
        return dto;
    }

    @Override
    public String getSchema(@NotNull(message = "id不能为空") Long pageId, boolean checkPerm) {
        var dto = self.getById(pageId);
        AssertUtils.isFalse(dto.getIsDir(), "ID[" + pageId + "]为文件夹");
        AssertUtils.isTrue(dto.getVersion() != null && dto.getVersion() >= 1, "动态页面[" + pageId + "]未发布，暂不可访问");
        if (checkPerm) {
            if (dto.getShareable()) {
                if (dto.getShareLoginRequired()) {
                    AuthSupport.getUserInfoNotNull();
                }
                return completeDictProps(pageId, dto.getSchema());
            }
            var userInfo = AuthSupport.getUserInfoNotNull();
            //先检查有没有这个菜单，这个查询有缓存
            var menu = menuService.getMenuByDyPageId(pageId);
            AssertUtils.isTrue(menu != null && menu.getEnable(), "您查询的动态页面未启用分享功能并且未配置菜单(或菜单已停用)");
            if (!userInfo.isCompAdmin()) {
                //不是管理员则需要校验是否有相关的菜单权限（底层走权限缓存，不重复读表）
                AssertUtils.isTrue(permService.hasDynamicPagePerm(userInfo.getUserId(), pageId), "无该动态页面的访问权限");
            }
        }
        return completeDictProps(pageId, dto.getSchema());
    }

    @Override
    public String getSchema(Long pageId) {
        var entity = self.getById(pageId);
        AssertUtils.isFalse(entity.getIsDir(), "ID[" + pageId + "]为文件夹");
        AssertUtils.isTrue(entity.getVersion() != null && entity.getVersion() >= 1, "动态页面[" + pageId + "]未发布，暂不可访问");
        return completeDictProps(pageId, entity.getSchema());
    }

    @Override
    @Cache(key = CacheKey.DYNAMIC_PAGE_ID + ":${pageId}", seconds = 3600 * 8, tags = CacheKey.DYNAMIC_PAGE_TAG)
    public @NonNull SysDynamicPageDTO getSharePage(@NotNull(message = "id不能为空") Long pageId) {
        var dto = query(dp -> dp.id().eq(pageId)).select(SysDynamicPageDTO.class).firstOrNull();
        DynamicPageShareGuard.requireAvailable(dto);
        AssertUtils.isTrue(dto.getVersion() != null && dto.getVersion() >= 1, "动态页面[" + pageId + "]未发布，暂不可访问");
        return dto;
    }

    @Override
    public String getShareSchema(@NotNull(message = "id不能为空") Long pageId) {
        var dto = self.getSharePage(pageId);
        if (DynamicPageShareGuard.requireLogin(dto)) {
            AuthSupport.getUserInfoNotNull();
        }
        return completeDictProps(pageId, dto.getSchema());
    }

    /**
     * 补全 schema 中选项组件的数据来源为字段字典（绑定带字典的 CODE 字段后，数据来源锁定为字段字典）。
     *
     * <p>只作用于返回给前端的字符串副本：调用链上游的 {@code self.getById} 结果带 8 小时缓存，
     * 严禁把补全结果写回 DTO（会污染缓存，并串到设计器 getById 与分享声明集）。
     * 补全失败按原 schema 返回，不影响页面打开。</p>
     *
     * @param pageId 动态页面ID（仅用于日志定位）
     * @param schema 原始 schema 文本
     * @return 补全后的 schema 文本；无需补全或补全失败时为原文本
     */
    private String completeDictProps(Long pageId, String schema) {
        try {
            return DictPropsCompleter.complete(schema, modelMetaService::getFieldDictIds);
        } catch (Throwable e) {
            log.warn("==> [DICT-FILL] 页面[{}]字典补全失败，按原schema返回", pageId, e);
            return schema;
        }
    }

    @Override
    @Cache(key = CacheKey.DYNAMIC_PAGE_ID + ":shareGrants:${pageId}", seconds = 3600 * 8,
            tags = CacheKey.DYNAMIC_PAGE_TAG + "," + CacheKey.BIZ_MODEL_FIELD_LIST_TAG)
    public ShareGrants getShareGrants(@NotNull(message = "id不能为空") Long pageId) {
        var dto = self.getById(pageId);
        AssertUtils.isTrue(dto.getVersion() != null && dto.getVersion() >= 1, "动态页面[" + pageId + "]未发布，暂不可访问");
        var grants = new ShareGrants();
        if (StringUtils.isEmpty(dto.getSchema())) {
            return grants;
        }
        var modelFieldIds = new HashSet<Long>();
        try {
            Object parsed = JsonUtils.deserialize(dto.getSchema());
            if (parsed instanceof Map<?, ?> schema) {
                collectFromComponents(schema.get("components"), grants, modelFieldIds);
            }
        } catch (Exception e) {
            //解析失败按空声明集处理（安全侧：不授予任何数据访问）
            log.warn("解析动态页面[{}]schema失败，分享声明集按空处理", pageId, e);
        }
        //选项组件的字典在运行时以所绑定字段的字典为准（schema 出口处补全），
        //故字段字典必须进声明集，否则分享页会因未授权读不到选项
        if (!modelFieldIds.isEmpty()) {
            modelMetaService.getFieldDictIds(modelFieldIds.stream().sorted().toList())
                    .values().forEach(dictId -> addId(grants.getDictIds(), dictId));
        }
        expandModels(grants);
        return grants;
    }

    /**
     * 递归收集组件树中声明的业务/模型/字典ID与所绑定的模型字段ID（子组件口径与前端flattenComponentList一致：
     * children及标签/头部/头部右侧/底部子组件）
     *
     * @param components    组件列表（非列表结构时忽略）
     * @param grants        声明集累加器
     * @param modelFieldIds 组件根层 modelFieldId 累加集合（用于回填字段字典授权）
     */
    static void collectFromComponents(Object components, ShareGrants grants, Set<Long> modelFieldIds) {
        DynamicPageComponents.walk(components, comp -> {
            if (comp.get("props") instanceof Map<?, ?> props) {
                addId(grants.getBusinessIds(), props.get("businessId"));
                addId(grants.getModelIds(), props.get("modelId"));
                addId(grants.getDictIds(), props.get("dictId"));
            }
            addId(modelFieldIds, comp.get("modelFieldId"));
        });
    }

    /**
     * 把JSON中的ID配置值（数字或字符串）解析为Long并加入集合，空值/非ID形态值忽略
     *
     * @param target 目标集合
     * @param value  JSON原始值
     */
    static void addId(Set<Long> target, Object value) {
        if (value == null) {
            return;
        }
        if (value instanceof Number number) {
            target.add(number.longValue());
            return;
        }
        var text = String.valueOf(value).trim();
        if (StringUtils.isEmpty(text)) {
            return;
        }
        try {
            target.add(Long.valueOf(text));
        } catch (NumberFormatException ignored) {
            //非ID形态的配置值（如占位符）不参与声明集
        }
    }

    /**
     * 展开声明集：业务↔模型双向补齐（业务→主模型、模型行→所属业务）、递归展开子模型，
     * 并收集模型CODE字段元数据引用的字典（业务列表列字典翻译依赖）
     *
     * @param grants 声明集（原地扩充）
     */
    private void expandModels(ShareGrants grants) {
        var visitedBusinessIds = new HashSet<Long>();
        var pendingBusinessIds = new ArrayDeque<Long>(grants.getBusinessIds());
        var visitedModelIds = new HashSet<Long>();
        var pendingModelIds = new ArrayDeque<Long>(grants.getModelIds());
        //不动点迭代：反查新出的业务/模型继续展开，visited集合保证终止
        while (!pendingBusinessIds.isEmpty() || !pendingModelIds.isEmpty()) {
            while (!pendingBusinessIds.isEmpty()) {
                var businessId = pendingBusinessIds.poll();
                if (!visitedBusinessIds.add(businessId)) {
                    continue;
                }
                var mainMeta = modelMetaService.getMainMeta(businessId);
                if (mainMeta != null && mainMeta.getModel() != null && mainMeta.getModel().getId() != null) {
                    pendingModelIds.add(mainMeta.getModel().getId());
                }
            }
            while (!pendingModelIds.isEmpty()) {
                var modelId = pendingModelIds.poll();
                if (!visitedModelIds.add(modelId)) {
                    continue;
                }
                grants.getModelIds().add(modelId);
                var meta = modelMetaService.getMeta(modelId);
                if (meta == null) {
                    continue;
                }
                var businessId = meta.getModel().getBusinessId();
                if (businessId != null && grants.getBusinessIds().add(businessId)) {
                    pendingBusinessIds.add(businessId);
                }
                for (var field : meta.getFields()) {
                    if (field.getDictId() != null) {
                        grants.getDictIds().add(field.getDictId());
                    }
                }
                for (var subModel : meta.getSubModels()) {
                    if (subModel.getId() != null) {
                        pendingModelIds.add(subModel.getId());
                    }
                }
            }
        }
    }

    @Override
    @SuperAdmin
    public List<SysDynamicPageDTO> getTree(DynamicPageQuery query) {
        var list = query()
                .whereObject(query != null, query)
                .orderBy(dp -> dp.sort().asc())
                .select(SysDynamicPageDTO.class)
                .toList();
        TreeUtils.build(list);
        var pageIds = list.stream()
                .filter(page -> !Boolean.TRUE.equals(page.getIsDir()) && page.getId() != null)
                .map(SysDynamicPageDTO::getId)
                .toList();
        Map<Long, Integer> maxVersionByPage = Map.of();
        if (!pageIds.isEmpty()) {
            maxVersionByPage = db.queryable(SysDynamicPageVersionEntity.class)
                    .where(v -> v.pageId().in(pageIds))
                    .select(SysDynamicPageVersionDTO.class)
                    .toList().stream()
                    .filter(v -> v.getPageId() != null && v.getVersion() != null)
                    .collect(Collectors.toMap(SysDynamicPageVersionDTO::getPageId, SysDynamicPageVersionDTO::getVersion, Math::max));
        }
        for (var page : list) {
            page.setHasDraft(page.getDraftUpdateTime() != null);
            if (!Boolean.TRUE.equals(page.getIsDir())) {
                page.setLatestVersion(VersionUtils.latestVersion(page.getVersion(), maxVersionByPage.get(page.getId())));
            }
        }
        return list;
    }

    /**
     * 启动同步的表清单（判存建表；已存在则比对索引并补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysDynamicPageEntity.class, SysDynamicPageVersionEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }
}

package com.openloom.core.service.impl.onlineComp;

import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.exception.InsertException;
import com.openloom.common.exception.UpdateException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.onlineComp.OnlineCompArtifactDTO;
import com.openloom.core.domain.onlineComp.OnlineCompMaterialDTO;
import com.openloom.core.domain.onlineComp.OnlineCompRefDTO;
import com.openloom.core.domain.onlineComp.OnlineCompRefsDTO;
import com.openloom.core.domain.onlineComp.OnlineCompStatus;
import com.openloom.core.domain.onlineComp.OnlineCompVersionContentDTO;
import com.openloom.core.domain.onlineComp.OnlineCompVersionDTO;
import com.openloom.core.domain.onlineComp.SysOnlineCompDTO;
import com.openloom.core.domain.onlineComp.SysOnlineCompEntity;
import com.openloom.core.domain.onlineComp.SysOnlineCompListDTO;
import com.openloom.core.domain.onlineComp.SysOnlineCompVersionEntity;
import com.openloom.core.domain.onlineComp.proxy.SysOnlineCompEntityProxy;
import com.openloom.core.domain.user.SimpleSysUserDTO;
import com.openloom.core.domain.user.SysAdminDTO;
import com.openloom.core.kernel.common.VersionListDTO;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.onlineComp.IOnlineCompService;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.service.user.IAdminService;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.utils.VersionUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 在线组件服务实现
 * <p>
 * 前端保存时完成 Vue SFC 编译，后端只负责存储源码、产物与发布冻结，
 * 并在保存时做 JSON 结构级校验，不执行编译。
 * <p>
 * 草稿与生效两套内容分离：设计内容写 draft_* 列，发布时才回填 meta / source* 并冻结产物；
 * 每次发布在版本表留一份快照，恢复版本直接回切产物，不重新编译。
 *
 */
@Component
@Valid
@XSlf4j
public class OnlineCompService extends BaseService<SysOnlineCompEntity, SysOnlineCompEntityProxy>
        implements IOnlineCompService, TableSyncProvider {

    /**
     * 启动同步的表清单
     */
    public static final Class<?>[] SYNC_TABLES = {SysOnlineCompEntity.class, SysOnlineCompVersionEntity.class};

    /**
     * 业务名称
     */
    protected final String businessName = "在线组件";

    /**
     * 用户服务（版本发布人回填）
     */
    @Inject
    protected IUserService userService;

    /**
     * 超管服务（同步写入的创建人回填）
     */
    @Inject
    protected IAdminService adminService;

    /**
     * 引用扫描器（删除阻断）
     */
    @Inject
    protected OnlineCompRefScanner refScanner;

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    @Override
    public List<SysOnlineCompListDTO> getList(SysOnlineCompListDTO query) {
        var rows = query()
                .whereObject(query)
                .orderByObject(query.getSortParam() != null, query.getSortParam())
                .orderBy(query.getSortParam() == null, oc -> oc.sort().asc())
                .select(SysOnlineCompListDTO.class)
                .toList();
        for (var row : rows) {
            row.setHasDraft(row.getDraftUpdateTime() != null);
            row.setLatestVersion(VersionUtils.latestVersion(row.getVersion(), row.getMaxVersion()));
            if (StringUtils.isEmpty(row.getPlatform())) {
                row.setPlatform("all");
            }
        }
        return rows;
    }

    @Override
    public SysOnlineCompDTO getById(Long id) {
        var dto = queryById(id, SysOnlineCompDTO.class);
        AssertUtils.notNull(dto, "在线组件ID[" + id + "]不存在");
        dto.setHasDraft(dto.getDraftUpdateTime() != null);
        dto.setLatestVersion(VersionUtils.latestVersion(dto.getVersion(), dto.getMaxVersion()));
        if (StringUtils.isEmpty(dto.getPlatform())) {
            dto.setPlatform(derivePlatform(dto.getMeta(), dto.getSourcePc(), dto.getSourceMobile()));
        }
        return dto;
    }

    @Override
    @Lock(value = LockKey.ONLINE_COMP_EDIT, name = businessName)
    @Transaction
    @CacheRemove(tags = CacheKey.ONLINE_COMP_TAG)
    public Long saveDraft(@NotNull @Validated SysOnlineCompDTO dto) {
        checkMeta(dto.getMeta());
        checkArtifact(dto.getArtifactPc(), "PC端");
        checkArtifact(dto.getArtifactMobile(), "移动端");
        // 草稿允许缺端（双端全空也可保存），但只要该端写了源码，就必须带上可用产物
        AssertUtils.isTrue(StringUtils.isEmpty(dto.getSourcePc()) || StringUtils.isNotEmpty(dto.getArtifactPc()),
                "PC 端已填写源码，编译产物不能为空");
        AssertUtils.isTrue(StringUtils.isEmpty(dto.getSourceMobile()) || StringUtils.isNotEmpty(dto.getArtifactMobile()),
                "移动端已填写源码，编译产物不能为空");
        var hash = artifactHash(dto.getArtifactPc(), dto.getArtifactMobile());
        if (dto.getId() == null) {
            AssertUtils.isFalse(query(oc -> oc.code().eq(dto.getCode())).any(),
                    "组件编码[" + dto.getCode() + "]已存在");
            var entity = new SysOnlineCompEntity();
            entity.setId(IdUtils.getId());
            entity.setCode(dto.getCode());
            entity.setStatus(OnlineCompStatus.DRAFT);
            entity.setVersion(0);
            entity.setMaxVersion(0);
            entity.setEnable(dto.getEnable() == null || dto.getEnable());
            applyDisplay(entity, dto);
            applyDraft(entity, dto, hash);
            // 从未发布时设计内容等同生效展示口径，按草稿派生平台便于列表筛选
            entity.setPlatform(derivePlatform(dto.getMeta(), dto.getSourcePc(), dto.getSourceMobile()));
            if (insert(entity) == 0) {
                throw new InsertException();
            }
            return entity.getId();
        }
        var entity = queryById(dto.getId());
        AssertUtils.notNull(entity, "在线组件ID[" + dto.getId() + "]不存在");
        AssertUtils.isTrue(entity.getCode().equals(dto.getCode()), "组件编码不允许修改");
        // 已发布组件的平台只可放宽不可收窄，防止另一端已引用页面运行时报错
        if (entity.getVersion() != null && entity.getVersion() > 0) {
            assertPlatformNotNarrowed(entityPlatform(entity),
                    derivePlatform(dto.getMeta(), dto.getSourcePc(), dto.getSourceMobile()));
        }
        applyDisplay(entity, dto);
        applyDraft(entity, dto, hash);
        if (entity.getVersion() == null || entity.getVersion() == 0) {
            entity.setPlatform(derivePlatform(dto.getMeta(), dto.getSourcePc(), dto.getSourceMobile()));
        }
        if (updatable(entity).executeRows() == 0) {
            throw new UpdateException();
        }
        return entity.getId();
    }

    @Override
    @Lock(value = LockKey.ONLINE_COMP_EDIT, name = businessName)
    @Transaction
    @CacheRemove(tags = CacheKey.ONLINE_COMP_TAG)
    public Integer publish(@NotNull Long id) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "在线组件ID[" + id + "]不存在");
        var hasDraft = entity.getDraftUpdateTime() != null;
        if (!hasDraft) {
            if (entity.getVersion() != null && entity.getVersion() > 0) {
                return 0;
            }
            throw new BusinessException("请先保存草稿后再发布");
        }
        var currentVersion = entity.getVersion() == null ? 0 : entity.getVersion();
        var meta = entity.getDraftMeta();
        var sourcePc = entity.getDraftSourcePc();
        var sourceMobile = entity.getDraftSourceMobile();
        var artifactPc = entity.getArtifactPc();
        var artifactMobile = entity.getArtifactMobile();
        var hash = entity.getArtifactHash();
        var compilerVersion = entity.getCompilerVersion();
        // 草稿允许缺端，发布必须按平台齐备；平台只可放宽不可收窄（防止绕过前端直接调接口）
        checkPublishReady(meta, sourcePc, sourceMobile, artifactPc, artifactMobile);
        if (currentVersion > 0) {
            assertPlatformNotNarrowed(entityPlatform(entity), derivePlatform(meta, sourcePc, sourceMobile));
        }
        // 存量自愈：已发布但版本表缺当前版本行时，先用生效内容补建快照，保证版本历史连续
        if (currentVersion > 0 && !versionExists(id, currentVersion)) {
            insertVersionRow(id, currentVersion, entity.getMeta(), entity.getSourcePc(), entity.getSourceMobile(),
                    entity.getPublishedArtifactPc(), entity.getPublishedArtifactMobile(),
                    entity.getPublishedArtifactHash(), entity.getPublishedCompilerVersion());
        }
        var next = VersionUtils.nextVersion(entity.getMaxVersion(), entity.getVersion(), maxVersionRow(id));
        insertVersionRow(id, next, meta, sourcePc, sourceMobile, artifactPc, artifactMobile, hash, compilerVersion);
        entity.setMeta(meta);
        entity.setSourcePc(sourcePc);
        entity.setSourceMobile(sourceMobile);
        entity.setPublishedArtifactPc(artifactPc);
        entity.setPublishedArtifactMobile(artifactMobile);
        entity.setPublishedArtifactHash(hash);
        entity.setPublishedCompilerVersion(compilerVersion);
        entity.setPlatform(derivePlatform(meta, sourcePc, sourceMobile));
        entity.setVersion(next);
        entity.setMaxVersion(next);
        entity.setStatus(OnlineCompStatus.PUBLISHED);
        entity.setDraftMeta(null);
        entity.setDraftSourcePc(null);
        entity.setDraftSourceMobile(null);
        entity.setDraftUpdateTime(null);
        entity.setArtifactPc(null);
        entity.setArtifactMobile(null);
        entity.setArtifactHash(null);
        entity.setCompilerVersion(null);
        if (updatable(entity).executeRows() == 0) {
            throw new UpdateException();
        }
        return next;
    }

    @Override
    @Lock(value = LockKey.ONLINE_COMP_EDIT, name = businessName)
    @Transaction
    @CacheRemove(tags = CacheKey.ONLINE_COMP_TAG)
    public void setEnable(@NotNull Long id, @NotNull Boolean enable) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "在线组件ID[" + id + "]不存在");
        entity.setEnable(enable);
        if (updatable(entity).executeRows() == 0) {
            throw new UpdateException();
        }
    }

    @Override
    @Lock(value = LockKey.ONLINE_COMP_EDIT, name = businessName)
    @Transaction
    @CacheRemove(tags = CacheKey.ONLINE_COMP_TAG)
    public void remove(@NotNull Long id) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "在线组件ID[" + id + "]不存在");
        var refs = refScanner.scan(entity.getCode());
        if (refs.getBlockingCount() != null && refs.getBlockingCount() > 0) {
            var labels = refs.getList().stream()
                    .filter(ref -> !"VERSION".equals(ref.getLocation()))
                    .map(this::refLabel)
                    .distinct()
                    .collect(Collectors.joining("；"));
            throw new BusinessException("组件[" + entity.getCode() + "]被以下配置引用，无法删除：" + labels);
        }
        deleteById(id);
        db.deletable(SysOnlineCompVersionEntity.class)
                .where(v -> v.compId().eq(id))
                .executeRows();
    }

    @Override
    @Cache(key = CacheKey.ONLINE_COMP_MATERIALS, seconds = 3600, tags = CacheKey.ONLINE_COMP_TAG)
    public List<OnlineCompMaterialDTO> getMaterials() {
        return query(oc -> {
            oc.status().eq(OnlineCompStatus.PUBLISHED);
            oc.enable().eq(true);
        }).orderBy(oc -> oc.sort().asc()).select(OnlineCompMaterialDTO.class).toList();
    }

    @Override
    @Cache(key = CacheKey.ONLINE_COMP_ARTIFACT + ":${code}:${platform}", seconds = 3600, tags = CacheKey.ONLINE_COMP_TAG)
    public OnlineCompArtifactDTO getArtifact(String code, String platform) {
        // 停用只影响物料面板可见性，已引用该组件的页面继续读取已发布产物
        var entity = query(oc -> {
            oc.code().eq(code);
            oc.status().eq(OnlineCompStatus.PUBLISHED);
        }).firstOrNull();
        AssertUtils.notNull(entity, "在线组件[" + code + "]不存在或未发布");
        return toArtifact(entity, platform, true);
    }

    @Override
    public OnlineCompArtifactDTO getDraftArtifact(String code, String platform) {
        var entity = query(oc -> oc.code().eq(code)).firstOrNull();
        AssertUtils.notNull(entity, "在线组件[" + code + "]不存在");
        var hasDraftArtifact = StringUtils.isNotEmpty(entity.getArtifactPc())
                || StringUtils.isNotEmpty(entity.getArtifactMobile());
        // 发布后草稿产物已清空，回退生效产物，保证设计器预览仍可用
        return toArtifact(entity, platform, !hasDraftArtifact);
    }

    @Override
    public VersionListDTO<OnlineCompVersionDTO> getVersions(Long id, Integer pageNum, Integer pageSize) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "在线组件ID[" + id + "]不存在");
        var page = db.queryable(SysOnlineCompVersionEntity.class)
                .where(v -> v.compId().eq(id))
                .orderBy(v -> v.version().desc())
                .select(OnlineCompVersionDTO.class)
                .toPageResult(pageNum, pageSize);
        var result = new VersionListDTO<OnlineCompVersionDTO>();
        result.setCurrentVersion(entity.getVersion() == null ? 0 : entity.getVersion());
        result.setLatestVersion(VersionUtils.latestVersion(entity.getVersion(), maxVersionRow(id)));
        var rows = page.getData();
        fillCreatorNames(rows);
        result.setList(rows);
        result.setTotal(page.getTotal());
        result.setPageNum((long) pageNum);
        result.setPageSize((long) pageSize);
        return result;
    }

    @Override
    public OnlineCompVersionContentDTO getVersionContent(Long id, Integer version) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "在线组件ID[" + id + "]不存在");
        if (version != null) {
            var ver = db.queryable(SysOnlineCompVersionEntity.class)
                    .where(v -> {
                        v.compId().eq(id);
                        v.version().eq(version);
                    }).firstOrNull();
            AssertUtils.notNull(ver, "版本[" + version + "]不存在");
            var dto = new OnlineCompVersionContentDTO();
            dto.setSource("VERSION");
            dto.setVersion(ver.getVersion());
            dto.setMeta(ver.getMeta());
            dto.setSourcePc(ver.getSourcePc());
            dto.setSourceMobile(ver.getSourceMobile());
            dto.setArtifactHash(ver.getArtifactHash());
            dto.setCompilerVersion(ver.getCompilerVersion());
            dto.setUpdateTime(ver.getCreateTime());
            return dto;
        }
        var dto = new OnlineCompVersionContentDTO();
        if (entity.getDraftUpdateTime() != null) {
            dto.setSource("DRAFT");
            dto.setMeta(entity.getDraftMeta());
            dto.setSourcePc(entity.getDraftSourcePc());
            dto.setSourceMobile(entity.getDraftSourceMobile());
            dto.setArtifactHash(entity.getArtifactHash());
            dto.setCompilerVersion(entity.getCompilerVersion());
            dto.setUpdateTime(entity.getDraftUpdateTime());
        } else {
            dto.setSource("CURRENT");
            dto.setVersion(entity.getVersion());
            dto.setMeta(entity.getMeta());
            dto.setSourcePc(entity.getSourcePc());
            dto.setSourceMobile(entity.getSourceMobile());
            dto.setArtifactHash(entity.getPublishedArtifactHash());
            dto.setCompilerVersion(entity.getPublishedCompilerVersion());
            dto.setUpdateTime(entity.getUpdateTime());
        }
        return dto;
    }

    @Override
    @Lock(value = LockKey.ONLINE_COMP_EDIT, name = businessName)
    @Transaction
    @CacheRemove(tags = CacheKey.ONLINE_COMP_TAG)
    public void restoreVersion(@NotNull Long id, @NotNull Integer version) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "在线组件ID[" + id + "]不存在");
        var ver = db.queryable(SysOnlineCompVersionEntity.class)
                .where(v -> {
                    v.compId().eq(id);
                    v.version().eq(version);
                }).firstOrNull();
        AssertUtils.notNull(ver, "版本[" + version + "]不存在");
        AssertUtils.isFalse(Objects.equals(entity.getVersion(), version), "版本[" + version + "]已是当前生效版本");
        entity.setMeta(ver.getMeta());
        entity.setSourcePc(ver.getSourcePc());
        entity.setSourceMobile(ver.getSourceMobile());
        entity.setPublishedArtifactPc(ver.getArtifactPc());
        entity.setPublishedArtifactMobile(ver.getArtifactMobile());
        entity.setPublishedArtifactHash(ver.getArtifactHash());
        entity.setPublishedCompilerVersion(ver.getCompilerVersion());
        entity.setPlatform(derivePlatform(ver.getMeta(), ver.getSourcePc(), ver.getSourceMobile()));
        entity.setVersion(ver.getVersion());
        entity.setStatus(OnlineCompStatus.PUBLISHED);
        // 草稿保留不动（与动态页面恢复口径一致），maxVersion 不回退
        if (updatable(entity).executeRows() == 0) {
            throw new UpdateException();
        }
    }

    @Override
    @Lock(value = LockKey.ONLINE_COMP_EDIT, name = businessName)
    @Transaction
    @CacheRemove(tags = CacheKey.ONLINE_COMP_TAG)
    public void deleteVersion(@NotNull Long id, @NotNull Integer version) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "在线组件ID[" + id + "]不存在");
        AssertUtils.isFalse(Objects.equals(entity.getVersion(), version), "当前生效版本[" + version + "]不允许删除");
        var rows = db.deletable(SysOnlineCompVersionEntity.class)
                .where(v -> {
                    v.compId().eq(id);
                    v.version().eq(version);
                }).executeRows();
        AssertUtils.isTrue(rows > 0, "版本[" + version + "]不存在");
    }

    @Override
    public OnlineCompRefsDTO getReferences(Long id) {
        var entity = queryById(id);
        AssertUtils.notNull(entity, "在线组件ID[" + id + "]不存在");
        return refScanner.scan(entity.getCode());
    }

    /**
     * 回填版本行发布人姓名
     *
     * @param rows 版本行
     */
    private void fillCreatorNames(List<OnlineCompVersionDTO> rows) {
        var ids = rows.stream().map(OnlineCompVersionDTO::getCreateBy)
                .filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return;
        }
        var nameById = userService.getByIds(ids, null).stream()
                .collect(Collectors.toMap(SimpleSysUserDTO::getId, SimpleSysUserDTO::getName, (a, b) -> a));
        //同步写入的创建人取自正式区超管（sys_admin），sys_user查不到时回退解析
        var missing = ids.stream().filter(id -> !nameById.containsKey(id)).toList();
        if (!missing.isEmpty()) {
            var adminNames = adminService.getList().stream()
                    .collect(Collectors.toMap(SysAdminDTO::getId, SysAdminDTO::getName, (a, b) -> a));
            missing.forEach(id -> {
                var name = adminNames.get(id);
                if (name != null) {
                    nameById.put(id, name);
                }
            });
        }
        rows.forEach(row -> row.setCreateByName(nameById.get(row.getCreateBy())));
    }

    /**
     * 引用项展示文案
     *
     * @param ref 引用项
     * @return 来源 + 名称 + 位置
     */
    private String refLabel(OnlineCompRefDTO ref) {
        var type = "DYPAGE".equals(ref.getRefType()) ? "动态页面" : "业务视图";
        var location = switch (StringUtils.toString(ref.getLocation())) {
            case "DRAFT" -> "草稿";
            case "VERSION" -> "版本 v" + ref.getVersion();
            default -> "当前内容";
        };
        return type + "【" + ref.getRefName() + "】" + location;
    }

    /**
     * 判断版本行是否存在
     *
     * @param compId  组件ID
     * @param version 版本号
     * @return true=该版本行已存在
     */
    private boolean versionExists(Long compId, Integer version) {
        return db.queryable(SysOnlineCompVersionEntity.class)
                .where(v -> {
                    v.compId().eq(compId);
                    v.version().eq(version);
                }).any();
    }

    /**
     * 查询版本表现存最大版本号
     *
     * @param compId 组件ID
     * @return 最大版本号（无版本行返回 0）
     */
    private int maxVersionRow(Long compId) {
        var row = db.queryable(SysOnlineCompVersionEntity.class)
                .where(v -> v.compId().eq(compId))
                .orderBy(v -> v.version().desc())
                .select(v -> v.FETCHER.version())
                .firstOrNull();
        return row == null || row.getVersion() == null ? 0 : row.getVersion();
    }

    /**
     * 插入版本快照行
     *
     * @param compId          组件ID
     * @param version         版本号
     * @param meta            元数据
     * @param sourcePc        PC 端源码
     * @param sourceMobile    移动端源码
     * @param artifactPc      PC 端产物
     * @param artifactMobile  移动端产物
     * @param hash            产物哈希
     * @param compilerVersion 编译器版本
     */
    private void insertVersionRow(Long compId, int version, String meta, String sourcePc, String sourceMobile,
                                  String artifactPc, String artifactMobile, String hash, String compilerVersion) {
        var ver = new SysOnlineCompVersionEntity();
        ver.setId(IdUtils.getId());
        ver.setCompId(compId);
        ver.setVersion(version);
        ver.setMeta(meta);
        ver.setSourcePc(sourcePc);
        ver.setSourceMobile(sourceMobile);
        ver.setArtifactPc(artifactPc);
        ver.setArtifactMobile(artifactMobile);
        ver.setArtifactHash(hash);
        ver.setCompilerVersion(compilerVersion);
        if (db.insertable(ver).executeRows() == 0) {
            throw new InsertException();
        }
    }

    /**
     * 派生适用平台
     * <p>优先取元数据声明的 platform，缺省按双端源码是否为空推断；两端皆空兜底 all。</p>
     *
     * @param meta         元数据 JSON
     * @param sourcePc     PC 端源码
     * @param sourceMobile 移动端源码
     * @return pc / mobile / all
     */
    static String derivePlatform(String meta, String sourcePc, String sourceMobile) {
        var pc = StringUtils.isNotEmpty(sourcePc);
        var mobile = StringUtils.isNotEmpty(sourceMobile);
        if (StringUtils.isNotEmpty(meta)) {
            try {
                Map<String, Object> map = JsonUtils.deserialize(meta, Map.class);
                if (map != null && map.get("platform") instanceof List<?> list && !list.isEmpty()) {
                    var hasPc = list.stream().anyMatch(v -> "pc".equalsIgnoreCase(StringUtils.toString(v)));
                    var hasMobile = list.stream().anyMatch(v -> "mobile".equalsIgnoreCase(StringUtils.toString(v)));
                    if (hasPc || hasMobile) {
                        pc = hasPc;
                        mobile = hasMobile;
                    }
                }
            } catch (Exception e) {
                // 脏元数据不阻断发布：平台回退按源码推断
            }
        }
        if (pc && mobile) {
            return "all";
        }
        if (mobile) {
            return "mobile";
        }
        return pc ? "pc" : "all";
    }

    /**
     * 取组件当前生效平台
     * <p>平台列由生效元数据派生；存量空值按生效内容再派生一次，兜底双端。</p>
     *
     * @param entity 组件实体
     * @return pc / mobile / all
     */
    private String entityPlatform(SysOnlineCompEntity entity) {
        if (StringUtils.isNotEmpty(entity.getPlatform())) {
            return entity.getPlatform();
        }
        return derivePlatform(entity.getMeta(), entity.getSourcePc(), entity.getSourceMobile());
    }

    /**
     * 校验平台变更方向：只可放宽不可收窄
     * <p>已引用页面按端加载产物，把双端收成单端或单端切到另一端都会让原页面运行时报错。</p>
     *
     * @param current 当前生效平台
     * @param next    目标平台
     */
    private void assertPlatformNotNarrowed(String current, String next) {
        if ("all".equals(current)) {
            AssertUtils.isTrue("all".equals(next),
                    "组件已发布为双端，不能改为单端：另一端已引用页面会失效；如需拆分请新建组件");
            return;
        }
        var label = "pc".equals(current) ? "PC 端" : "移动端";
        AssertUtils.isTrue("all".equals(next) || current.equals(next),
                "组件已发布为" + label + "，不能切换为另一单端：已引用页面会失效；如需切换请新建组件");
    }

    /**
     * 发布完整性校验：按派生的适用平台检验源码与产物是否齐备
     *
     * @param meta           元数据
     * @param sourcePc       PC 端源码
     * @param sourceMobile   移动端源码
     * @param artifactPc     PC 端产物
     * @param artifactMobile 移动端产物
     */
    private void checkPublishReady(String meta, String sourcePc, String sourceMobile,
                                   String artifactPc, String artifactMobile) {
        var platform = derivePlatform(meta, sourcePc, sourceMobile);
        var label = switch (platform) {
            case "pc" -> "PC 端";
            case "mobile" -> "移动端";
            default -> "双端";
        };
        if (!"mobile".equals(platform)) {
            AssertUtils.notEmpty(sourcePc, label + "组件缺少 PC 端源码，请补齐后重新保存并发布");
            AssertUtils.notEmpty(artifactPc, label + "组件缺少 PC 端编译产物，请重新编译保存后再发布");
        }
        if (!"pc".equals(platform)) {
            AssertUtils.notEmpty(sourceMobile, label + "组件缺少移动端源码，请补齐后重新保存并发布");
            AssertUtils.notEmpty(artifactMobile, label + "组件缺少移动端编译产物，请重新编译保存后再发布");
        }
    }

    /**
     * 组装产物返回对象
     *
     * @param entity      组件实体
     * @param platform    平台
     * @param published   是否取已发布产物
     * @return 产物
     */
    private OnlineCompArtifactDTO toArtifact(SysOnlineCompEntity entity, String platform, boolean published) {
        var mobile = "mobile".equalsIgnoreCase(StringUtils.toString(platform));
        var artifact = published
                ? (mobile ? entity.getPublishedArtifactMobile() : entity.getPublishedArtifactPc())
                : (mobile ? entity.getArtifactMobile() : entity.getArtifactPc());
        AssertUtils.notEmpty(artifact, "组件[" + entity.getCode() + "]未提供[" + (mobile ? "移动端" : "PC端") + "]编译产物");
        var result = new OnlineCompArtifactDTO();
        result.setCode(entity.getCode());
        result.setPlatform(mobile ? "mobile" : "pc");
        result.setVersion(entity.getVersion());
        result.setArtifact(artifact);
        result.setArtifactHash(published ? entity.getPublishedArtifactHash() : entity.getArtifactHash());
        result.setCompilerVersion(published ? entity.getPublishedCompilerVersion() : entity.getCompilerVersion());
        return result;
    }

    /**
     * 写入即时生效的展示字段（名称/图标/分组/说明/排序/启用）
     *
     * @param entity 组件实体
     * @param dto    组件信息
     */
    private void applyDisplay(SysOnlineCompEntity entity, SysOnlineCompDTO dto) {
        entity.setName(dto.getName());
        entity.setIcon(dto.getIcon());
        entity.setGroupName(dto.getGroupName());
        entity.setDescription(dto.getDescription());
        if (dto.getEnable() != null) {
            entity.setEnable(dto.getEnable());
        }
        if (dto.getSort() != null) {
            entity.setSort(dto.getSort());
        }
    }

    /**
     * 将设计内容写入草稿列（发布后才回填生效列）
     *
     * @param entity 组件实体
     * @param dto    组件信息
     * @param hash   产物哈希
     */
    private void applyDraft(SysOnlineCompEntity entity, SysOnlineCompDTO dto, String hash) {
        entity.setDraftMeta(dto.getMeta());
        entity.setDraftSourcePc(dto.getSourcePc());
        entity.setDraftSourceMobile(dto.getSourceMobile());
        entity.setArtifactPc(dto.getArtifactPc());
        entity.setArtifactMobile(dto.getArtifactMobile());
        entity.setArtifactHash(hash);
        entity.setCompilerVersion(dto.getCompilerVersion());
        entity.setDraftUpdateTime(LocalDateTime.now());
    }

    /**
     * 校验组件元数据 JSON
     *
     * @param meta 元数据 JSON
     */
    private void checkMeta(String meta) {
        try {
            JsonUtils.deserialize(meta, Map.class);
        } catch (Exception e) {
            throw new BusinessException("组件元数据JSON格式不正确", e.getMessage());
        }
    }

    /**
     * 校验编译产物 JSON 结构
     *
     * @param artifact 产物 JSON
     * @param label    端标识
     */
    private void checkArtifact(String artifact, String label) {
        if (StringUtils.isEmpty(artifact)) {
            return;
        }
        Map<?, ?> map;
        try {
            map = JsonUtils.deserialize(artifact, Map.class);
        } catch (Exception e) {
            throw new BusinessException(label + "编译产物JSON格式不正确", e.getMessage());
        }
        for (var key : new String[]{"script", "render", "scopeId"}) {
            AssertUtils.notEmpty(StringUtils.toString(map.get(key)), label + "编译产物缺少字段[" + key + "]");
        }
    }

    /**
     * 计算双端产物合并哈希
     *
     * @param pc     PC 端产物
     * @param mobile 移动端产物
     * @return SHA-256 十六进制字符串
     */
    private String artifactHash(String pc, String mobile) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(StringUtils.toString(pc).getBytes(StandardCharsets.UTF_8));
            digest.update(StringUtils.toString(mobile).getBytes(StandardCharsets.UTF_8));
            var bytes = digest.digest();
            var sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new BusinessException("计算产物哈希失败", e.getMessage());
        }
    }
}

package com.openloom.core.service.impl.configSync;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.RsaUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.configSync.ConfigSyncPackageBuilder;
import com.openloom.core.domain.configSync.SyncApplyResult;
import com.openloom.core.domain.configSync.SyncCandidateDiffDTO;
import com.openloom.core.domain.configSync.SyncCandidateDiffQuery;
import com.openloom.core.domain.configSync.SyncCandidateDiffResult;
import com.openloom.core.domain.configSync.SyncCandidateDiffStatus;
import com.openloom.core.domain.configSync.SyncCandidatesQuery;
import com.openloom.core.domain.configSync.SyncCandidatesResult;
import com.openloom.core.domain.configSync.SyncExportObject;
import com.openloom.core.domain.configSync.SyncExportQuery;
import com.openloom.core.domain.configSync.SyncExportResult;
import com.openloom.core.domain.configSync.SyncInventoryItem;
import com.openloom.core.domain.configSync.SyncInventoryQuery;
import com.openloom.core.domain.configSync.SyncItemRef;
import com.openloom.core.domain.configSync.SyncManifest;
import com.openloom.core.domain.configSync.SyncObjectKind;
import com.openloom.core.domain.configSync.SyncPackage;
import com.openloom.core.domain.configSync.SyncPackageCodec;
import com.openloom.core.domain.configSync.SyncPreviewResult;
import com.openloom.core.domain.configSync.SyncRemoteRequest;
import com.openloom.core.domain.configSync.SyncSourceDTO;
import com.openloom.core.domain.configSync.SysConfigSyncSourceEntity;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.configSync.IConfigSyncService;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.Context;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.Valid;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/**
 * 配置同步发起端实现（测试区侧）。
 * <p>
 * 正式区地址在此处维护，传输安全（HTTPS / 内网直连）在保存与调用两处都会校验，
 * 避免存量配置被改坏后直接把超管凭据发到公网明文连接。
 * <p>
 * 凭据不进入任何持久化结构：{@link SyncRemoteRequest} 只作为单次请求入参，用完即丢；
 * 本类也不打印请求内容，审计只记录来源环境、操作者与对象规模。
 */
@XSlf4j
@Component
@Valid
public class ConfigSyncService implements IConfigSyncService, TableSyncProvider {
    /**
     * 来源环境名称的兜底值（未配置系统标题时使用）
     */
    private static final String DEFAULT_SOURCE_NAME = "测试区";
    /**
     * 本服务负责建表同步的实体
     */
    public static final Class<?>[] SYNC_TABLES = {SysConfigSyncSourceEntity.class};
    /**
     * 正式区同步令牌在测试区侧的复用时长（秒），与正式区签发有效期保持一致
     */
    private static final int REMOTE_TOKEN_SECONDS = 300;

    @Inject
    private EasyEntityQuery db;
    @Inject
    private ConfigSyncPackageBuilder packageBuilder;
    @Inject
    private ConfigSyncRemoteClient remoteClient;
    @Inject
    private IFileService fileService;
    @Inject
    private ICacheService cacheService;

    /**
     * {@inheritDoc}
     */
    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public List<SyncSourceDTO> listSources() {
        var result = new ArrayList<SyncSourceDTO>();
        for (var entity : db.queryable(SysConfigSyncSourceEntity.class).orderBy(s -> {
            s.id().asc();
        }).toList()) {
            result.add(toDto(entity));
        }
        return result;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    @Transaction
    public void saveSource(SyncSourceDTO dto) {
        var url = ConfigSyncRemoteClient.normalizeUrl(dto.getUrl(), dto.getInnerNet());
        SysConfigSyncSourceEntity entity;
        if (dto.getId() == null) {
            entity = new SysConfigSyncSourceEntity();
            entity.setId(IdUtils.getId());
            applyDto(entity, dto, url);
            db.insertable(entity).executeRows();
            return;
        }
        entity = db.queryable(SysConfigSyncSourceEntity.class).whereById(dto.getId()).firstOrNull();
        AssertUtils.notNull(entity, "目标环境不存在");
        applyDto(entity, dto, url);
        db.updatable(entity).executeRows();
    }

    /**
     * {@inheritDoc}
     */
    @Override
    @Transaction
    public void deleteSource(Long id) {
        AssertUtils.notNull(id, "环境ID不能为空");
        var entity = db.queryable(SysConfigSyncSourceEntity.class).whereById(id).firstOrNull();
        AssertUtils.notNull(entity, "目标环境不存在");
        db.deletable(entity).executeRows();
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public SyncCandidatesResult candidates(SyncCandidatesQuery query) {
        return packageBuilder.candidates(query);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public SyncCandidateDiffResult candidateDiff(SyncCandidateDiffQuery query) {
        var source = requireSource(query.getSourceId());
        var password = decryptPassword(query.getPassword());
        //每次打开候选清单都重新认证：凭据只在本次请求内使用，认证后即丢弃
        var auth = remoteClient.auth(source, query.getAccount(), password, query.getTotpCode());
        var local = packageBuilder.inventory();
        var remote = remoteClient.inventory(source, auth.getToken(), inventoryQueryOf(local)).data();
        var result = new SyncCandidateDiffResult();
        if (remote != null && remote.getExtras() != null) {
            result.setExtraItems(remote.getExtras());
        }
        var targetByKey = new HashMap<String, SyncInventoryItem>();
        if (remote != null && remote.getItems() != null) {
            for (var item : remote.getItems()) {
                if (item != null && item.getKind() != null && item.getId() != null) {
                    targetByKey.put(candidateKey(item.getKind(), item.getId()), item);
                }
            }
        }
        for (var item : local) {
            var dto = new SyncCandidateDiffDTO();
            dto.setKind(item.getKind());
            dto.setKindLabel(item.getKind().getLabel());
            dto.setId(item.getId());
            dto.setName(item.getName());
            dto.setBusinessKey(item.getBusinessKey());
            dto.setEntry(false);
            dto.setVersion(latestVersion(item));
            var target = targetByKey.get(candidateKey(item.getKind(), item.getId()));
            SyncCandidateDiffStatus status;
            if (target == null) {
                status = SyncCandidateDiffStatus.NEW;
            } else if (!Objects.equals(item.getBusinessKey(), target.getBusinessKey())) {
                status = SyncCandidateDiffStatus.CONFLICT;
            } else if (Objects.equals(item.getDigest(), target.getDigest())) {
                status = SyncCandidateDiffStatus.SAME;
            } else {
                status = SyncCandidateDiffStatus.CHANGED;
            }
            dto.setDiffStatus(status);
            dto.setDiffStatusLabel(status.getLabel());
            result.getItems().add(dto);
        }
        var changed = result.getItems().stream()
                .filter(item -> item.getDiffStatus() != SyncCandidateDiffStatus.SAME).count();
        log.info("[配置同步] 候选清单差异比对完成，目标={}，源侧对象={}，有差异={}，目标多出={}",
                source.getName(), local.size(), changed, result.getExtraItems().size());
        return result;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public SyncPreviewResult preview(SyncRemoteRequest request) {
        var source = requireSource(request.getSourceId());
        var pkg = buildPackage(request);
        var auth = remoteClient.auth(source, request.getAccount(), decryptPassword(request.getPassword()), request.getTotpCode());
        log.info("[配置同步] 发起预检，目标={}，操作者={}，对象数={}", source.getName(), operator(), pkg.getManifest().getObjectCount());
        var preview = remoteClient.preview(source, auth.getToken(), pkg);
        // 令牌留给随后的执行复用：动态码窗口仅约 90 秒，执行时二次认证会因过期而失败；
        // 令牌是一次性的，接收端校验后即轮换，必须存轮换后的新令牌，否则执行必然因旧令牌失效而失败
        cacheService.store(remoteTokenKey(source), nextToken(preview.token(), auth.getToken()), REMOTE_TOKEN_SECONDS);
        return preview.data();
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public SyncApplyResult execute(SyncRemoteRequest request) {
        var source = requireSource(request.getSourceId());
        var pkg = buildPackage(request);
        var token = cacheService.getString(remoteTokenKey(source));
        if (StringUtils.isEmpty(token)) {
            // 预检令牌已过期（超过复用时长）：按本次请求凭据重新认证
            token = remoteClient.auth(source, request.getAccount(),
                    decryptPassword(request.getPassword()), request.getTotpCode()).getToken();
        }
        log.info("[配置同步] 发起执行，目标={}，操作者={}，对象数={}", source.getName(), operator(), pkg.getManifest().getObjectCount());
        try {
            var result = remoteClient.apply(source, token, pkg).data();
            if (result != null) {
                log.info("[配置同步] 执行返回，目标={}，成功={}，说明={}", source.getName(), result.isSuccess(), result.getMessage());
            }
            return result;
        } finally {
            // 令牌只服务一次「预检 → 执行」，执行结束后即失效
            cacheService.remove(remoteTokenKey(source));
        }
    }

    /**
     * 取下一步要用的令牌：接收端已轮换则用新令牌，未轮换（旧版接收端）才回退原令牌
     *
     * @param rotated  响应头下发的轮换令牌
     * @param fallback 原令牌
     * @return 下一步调用所用令牌
     */
    private String nextToken(String rotated, String fallback) {
        return StringUtils.isNotEmpty(rotated) ? rotated : fallback;
    }

    /**
     * 预检令牌在测试区侧的缓存键：按操作者与目标环境隔离，避免不同人/不同环境的令牌串用
     *
     * @param source 目标环境
     * @return 缓存键
     */
    private String remoteTokenKey(SysConfigSyncSourceEntity source) {
        return CacheKey.CONFIG_SYNC_REMOTE_TOKEN + AuthSupport.getLoginIdNotNull() + ":" + source.getId();
    }

    /**
     * 解密前端传递的正式区超管密码（与登录同口径：浏览器传 RSA 密文，明文只在本进程内存中短暂存在）
     *
     * @param password 密码密文
     * @return 密码明文
     */
    @SuppressWarnings("deprecation")
    private String decryptPassword(String password) {
        try {
            return RsaUtils.isOaepMode() ? RsaUtils.decryptByPrivateKeyOaep(password) : RsaUtils.decryptByPrivateKey(password);
        } catch (Throwable e) {
            throw new ArgumentException("正式区密码解密失败，请重新输入");
        }
    }

    /**
     * 组装同步包（清单留痕来源环境、操作者与时间）
     *
     * @param request 同步请求
     * @return 同步包
     */
    private SyncPackage buildPackage(SyncRemoteRequest request) {
        return requireNonEmpty(packageBuilder.build(buildManifest(), request.getEntries()));
    }

    /**
     * 构造目标侧现状摘要请求（源侧全量对象清单）
     *
     * @param local 源侧对象摘要清单
     * @return 现状摘要请求
     */
    private SyncInventoryQuery inventoryQueryOf(List<SyncInventoryItem> local) {
        var query = new SyncInventoryQuery();
        for (var item : local) {
            var ref = new SyncItemRef();
            ref.setKind(item.getKind());
            ref.setId(item.getId());
            query.getItems().add(ref);
        }
        return query;
    }

    /**
     * 候选对象的差异索引键（类型 + ID）
     *
     * @param kind 对象类型
     * @param id   对象 ID
     * @return 索引键
     */
    private String candidateKey(SyncObjectKind kind, Long id) {
        return kind.name() + ":" + id;
    }

    /**
     * 已发布的最新版本号（取版本行最大版本号）
     *
     * @param item 对象摘要
     * @return 最新版本号，无版本管理的对象返回 null
     */
    private Integer latestVersion(SyncInventoryItem item) {
        if (item.getVersions() == null || item.getVersions().isEmpty()) {
            return null;
        }
        Integer latest = null;
        for (var version : item.getVersions()) {
            if (version == null || version.getVersion() == null) {
                continue;
            }
            if (latest == null || version.getVersion() > latest) {
                latest = version.getVersion();
            }
        }
        return latest;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public SyncExportResult exportPackage(SyncExportQuery query) {
        var entries = query == null ? List.<SyncItemRef>of() : query.getEntries();
        var pkg = requireNonEmpty(packageBuilder.build(buildManifest(), entries));
        var fileName = SyncPackageCodec.fileName("export");
        var result = new SyncExportResult();
        result.setFileId(fileService.save(SyncPackageCodec.write(pkg), fileName, null));
        result.setFileName(fileName);
        result.setObjectCount(pkg.getManifest().getObjectCount());
        for (var bundle : pkg.getBundles()) {
            result.getObjects().add(SyncExportObject.of(bundle.getKind(),
                    bundle.getRows() == null ? 0 : bundle.getRows().size()));
        }
        result.setMessage("导出完成：共 " + result.getObjectCount() + " 行配置");
        log.info("[配置同步] 导出离线包，操作者={}，对象数={}，文件={}",
                operator(), result.getObjectCount(), fileName);
        return result;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void downloadExport(Long fileId, Context ctx) {
        AssertUtils.notNull(fileId, "文件ID不能为空");
        var name = fileService.getName(fileId);
        AssertUtils.isTrue(name != null && name.startsWith(SyncPackageCodec.FILE_PREFIX),
                "该文件不是配置同步离线包");
        fileService.readToResponse(fileId, ctx, true);
    }

    /**
     * 空包统一拒绝（导出与同步共用同一提示）
     *
     * @param pkg 同步包
     * @return 非空同步包
     */
    private SyncPackage requireNonEmpty(SyncPackage pkg) {
        if (pkg.getBundles().isEmpty()) {
            throw new ArgumentException("没有可同步的配置对象，请先勾选要同步的项");
        }
        return pkg;
    }

    /**
     * 组装包清单
     *
     * @return 包清单
     */
    private SyncManifest buildManifest() {
        var manifest = new SyncManifest();
        manifest.setSourceName(DEFAULT_SOURCE_NAME);
        manifest.setSourceUrl("-");
        manifest.setOperator(operator());
        manifest.setSyncTime(LocalDateTime.now());
        return manifest;
    }

    /**
     * 当前登录账号（审计留痕），取不到时用占位符
     *
     * @return 账号
     */
    private String operator() {
        var userInfo = AuthSupport.getUserInfo();
        return userInfo == null || StringUtils.isEmpty(userInfo.getUserName()) ? "-" : userInfo.getUserName();
    }

    /**
     * 读取目标环境（校验存在与启用）
     *
     * @param sourceId 环境主键
     * @return 环境实体
     */
    private SysConfigSyncSourceEntity requireSource(Long sourceId) {
        AssertUtils.notNull(sourceId, "请选择目标环境");
        var source = db.queryable(SysConfigSyncSourceEntity.class).whereById(sourceId).firstOrNull();
        AssertUtils.notNull(source, "目标环境不存在");
        AssertUtils.isTrue(Boolean.TRUE.equals(source.getEnable()), "目标环境已停用");
        return source;
    }

    /**
     * DTO 写入实体
     *
     * @param entity 实体
     * @param dto    DTO
     * @param url    校验后的环境地址
     */
    private void applyDto(SysConfigSyncSourceEntity entity, SyncSourceDTO dto, String url) {
        entity.setName(dto.getName().trim());
        entity.setUrl(url);
        entity.setInnerNet(Boolean.TRUE.equals(dto.getInnerNet()));
        entity.setEnable(dto.getEnable() == null || dto.getEnable());
        entity.setRemark(dto.getRemark());
    }

    /**
     * 实体转 DTO
     *
     * @param entity 实体
     * @return DTO
     */
    private SyncSourceDTO toDto(SysConfigSyncSourceEntity entity) {
        var dto = new SyncSourceDTO();
        dto.setId(entity.getId());
        dto.setName(entity.getName());
        dto.setUrl(entity.getUrl());
        dto.setInnerNet(entity.getInnerNet());
        dto.setEnable(entity.getEnable());
        dto.setRemark(entity.getRemark());
        return dto;
    }
}

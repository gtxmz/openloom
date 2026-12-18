package com.openloom.core.service.impl.plugin;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.IdUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import com.openloom.core.domain.bizDesign.SysBizWorkflowEntity;
import com.openloom.core.domain.bizDesign.SysBizWorkflowVersionEntity;
import com.openloom.core.domain.dataflow.SysDataFlowRunEntity;
import com.openloom.core.domain.dept.SysDeptMenuEntity;
import com.openloom.core.domain.dict.SysDictEntity;
import com.openloom.core.domain.dyapi.SysDynamicApiVersionEntity;
import com.openloom.core.domain.dyapi.SysDyApiEntity;
import com.openloom.core.domain.menu.SysMenuEntity;
import com.openloom.core.domain.post.SysPostMenuEntity;
import com.openloom.core.domain.role.SysRoleMenuEntity;
import com.openloom.core.domain.user.SysUserMenuEntity;
import com.openloom.core.domain.event.PluginChangeEvent;
import com.openloom.core.domain.plugin.PluginListDTO;
import com.openloom.core.domain.plugin.PluginNodeState;
import com.openloom.core.domain.plugin.PluginPrepareStatusDTO;
import com.openloom.core.domain.plugin.PluginPreviewDTO;
import com.openloom.core.domain.plugin.PluginQuery;
import com.openloom.core.domain.plugin.PluginStatus;
import com.openloom.core.domain.plugin.PluginVersionDTO;
import com.openloom.core.domain.plugin.PluginVersionStatus;
import com.openloom.core.domain.plugin.SysPluginEntity;
import com.openloom.core.domain.plugin.SysPluginNodeEntity;
import com.openloom.core.domain.plugin.SysPluginVersionEntity;
import com.openloom.core.domain.plugin.proxy.SysPluginEntityProxy;
import com.openloom.core.domain.task.SysTaskEntity;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.cache.ILockService;
import com.openloom.core.service.impl.file.storage.StorageBackendSelector;
import com.openloom.core.service.impl.file.storage.StorageKeys;
import com.openloom.core.service.impl.flow.FlowNodeRegistry;
import com.openloom.core.service.impl.hotplug.PluginFileCleaner;
import com.openloom.core.service.impl.hotplug.PluginJarInspector;
import com.openloom.core.service.impl.hotplug.PluginPaths;
import com.openloom.core.service.impl.hotplug.PluginRuntime;
import com.openloom.core.service.impl.hotplug.VersionComparator;
import com.openloom.core.service.plugin.IPluginCoordinator;
import com.openloom.core.service.plugin.IPluginService;
import com.openloom.dataflow.engine.node.NodeRegistry;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.UploadedFile;
import org.noear.solon.data.annotation.Transaction;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 插件管理服务：期望态写入 + 资产落统一存储 + 集群协调（各节点按事件对账到本节点实况）。
 * <p>期望态（{@code sys_plugin}）只由本服务的写接口维护；节点实况由协调器在各自节点上报，
 * 任一节点失败只记该节点 FAILED，不回写全局 enabled。</p>
 * <p>升级「先铺后切」：写 UPGRADING + expectedVersion → 广播 PREPARE → 各节点预铺（DOWNLOADED/LOADED）
 * → 就绪后切换激活版本并广播 ACTIVATE；准备超时保持原版本不变。</p>
 */
@Component
@Slf4j
public class PluginService extends BaseService<SysPluginEntity, SysPluginEntityProxy> implements IPluginService {
    /**
     * 单个插件的维护锁时长（秒）
     */
    private static final long PLUGIN_LOCK_SECONDS = 10L * 60;
    /**
     * 错误信息入库长度上限
     */
    private static final int MAX_ERROR_LENGTH = 2000;
    /**
     * 数据处理流任务类型
     */
    private static final String TASK_TYPE_DATA_FLOW = "DATA_FLOW";

    @Inject
    private PluginService self;//注入自身，保证内部调用经过事务等 AOP 拦截
    @Inject
    private PluginPaths pluginPaths;
    @Inject
    private PluginRuntime pluginRuntime;
    @Inject
    private PluginFileCleaner pluginFileCleaner;
    @Inject
    private ILockService lockService;
    @Inject
    private IPluginCoordinator pluginCoordinator;
    @Inject
    private StorageBackendSelector backendSelector;
    @Inject
    private PluginNodeService pluginNodeService;
    @Inject
    private FlowNodeRegistry flowNodeRegistry;
    @Inject
    private NodeRegistry dataflowNodeRegistry;

    @Override
    public EasyPageResult<PluginListDTO> getPageList(PluginQuery query) {
        EasyPageResult<PluginListDTO> result = query().whereObject(query)
                .orderByObject(query.getSortParam() != null, query.getSortParam())
                .select(PluginListDTO.class)
                .toPageResult(query.getPageNum(), query.getPageSize());
        result.getData().forEach(dto -> dto.setLoaded(isLoaded(dto.getPluginId())));
        return result;
    }

    @Override
    public List<PluginVersionDTO> getVersionList(String pluginId) {
        if (StringUtils.isEmpty(pluginId)) {
            throw new BusinessException("插件ID不能为空");
        }
        return db.queryable(SysPluginVersionEntity.class)
                .where(v -> v.pluginId().eq(pluginId))
                .orderBy(v -> v.installTime().desc())
                .select(PluginVersionDTO.class)
                .toList();
    }

    @Override
    public PluginPreviewDTO preview(UploadedFile file) {
        PluginJarInspector.JarInfo info = PluginJarInspector.inspect(readBytes(file));
        SysPluginEntity existing = findByPluginId(info.pluginId());

        PluginPreviewDTO dto = new PluginPreviewDTO();
        dto.setPluginId(info.pluginId());
        dto.setName(info.name());
        dto.setVersion(info.version());
        dto.setAuthor(info.author());
        dto.setDescription(info.description());
        dto.setSha256(info.sha256());
        dto.setSize(info.size());
        if (existing == null) {
            dto.setCanUpgrade(true);
            return dto;
        }
        dto.setCurrentVersion(existing.getActiveVersion());
        if (canInstallVersion(existing, info.version())) {
            dto.setCanUpgrade(true);
        } else {
            dto.setCanUpgrade(false);
            dto.setReason("当前版本为[" + existing.getActiveVersion() + "]，只允许安装更高版本");
        }
        return dto;
    }

    @Override
    public void install(UploadedFile file, boolean enableAfterInstall) {
        byte[] bytes = readBytes(file);
        PluginJarInspector.JarInfo info = PluginJarInspector.inspect(bytes);
        String lockKey = LockKey.PLUGIN_EDIT + info.pluginId();
        lockService.tryLock(lockKey, "插件安装", PLUGIN_LOCK_SECONDS, TimeUnit.SECONDS,
                () -> doInstall(info, bytes, enableAfterInstall));
    }

    @Override
    public void enable(String pluginId) {
        lockService.tryLock(LockKey.PLUGIN_EDIT + pluginId, "插件启用", PLUGIN_LOCK_SECONDS, TimeUnit.SECONDS,
                () -> doEnable(pluginId));
    }

    @Override
    public void disable(String pluginId) {
        lockService.tryLock(LockKey.PLUGIN_EDIT + pluginId, "插件停用", PLUGIN_LOCK_SECONDS, TimeUnit.SECONDS,
                () -> doDisable(pluginId));
    }

    @Override
    public void uninstall(String pluginId) {
        lockService.tryLock(LockKey.PLUGIN_EDIT + pluginId, "插件卸载", PLUGIN_LOCK_SECONDS, TimeUnit.SECONDS,
                () -> doUninstall(pluginId));
    }

    @Override
    public void rollback(String pluginId, String targetVersion) {
        lockService.tryLock(LockKey.PLUGIN_EDIT + pluginId, "插件回滚", PLUGIN_LOCK_SECONDS, TimeUnit.SECONDS,
                () -> doRollback(pluginId, targetVersion));
    }

    @Override
    public PluginPrepareStatusDTO prepareStatus(String pluginId) {
        if (StringUtils.isEmpty(pluginId)) {
            throw new BusinessException("插件ID不能为空");
        }
        SysPluginEntity plugin = findByPluginId(pluginId);
        if (plugin == null) {
            throw new BusinessException("插件不存在: " + pluginId);
        }
        String expected = plugin.getExpectedVersion();
        String target = StringUtils.isNotEmpty(expected) ? expected : plugin.getActiveVersion();
        PluginPrepareStatusDTO dto = new PluginPrepareStatusDTO();
        dto.setPluginId(pluginId);
        dto.setActiveVersion(plugin.getActiveVersion());
        dto.setExpectedVersion(expected);
        dto.setPreparing(StringUtils.isNotEmpty(expected));
        dto.setPrepared(StringUtils.isEmpty(target) || pluginCoordinator.isPrepared(pluginId, target));
        dto.setNodes(pluginCoordinator.listNodes(pluginId));
        return dto;
    }

    @Override
    public boolean isLoaded(String pluginId) {
        SysPluginEntity plugin = findByPluginId(pluginId);
        if (plugin == null || StringUtils.isEmpty(plugin.getActiveVersion())) {
            return false;
        }
        return pluginRuntime.isLoaded(pluginId, plugin.getActiveVersion());
    }

    @Override
    public void restoreOnStartup() {
        try {
            pluginPaths.ensureDirs();
            //中断的升级按原版本恢复（期望版本未切换成功，保持 activeVersion 运行）
            for (SysPluginEntity upgrading : query().where(p -> p.status().eq(PluginStatus.UPGRADING)).toList()) {
                upgrading.setStatus(PluginStatus.ENABLED);
                upgrading.setExpectedVersion(null);
                upgrading.setLastError("升级中断，已保持原版本");
                update(upgrading);
            }
            pluginCoordinator.reconcileAll();
            cleanupFiles();
        } catch (Throwable e) {
            log.error("插件启动恢复异常（不影响宿主启动）", e);
        }
    }

    @Override
    public void cleanupFiles() {
        try {
            var safeBefore = LocalDateTime.now().minusMinutes(Solon.cfg().getLong(ConfigKey.PLUGIN_CLEANUP_SAFE_MINUTES, 30L));
            long keepVersions = Solon.cfg().getLong(ConfigKey.PLUGIN_KEEP_VERSIONS, 3L);
            Set<String> keep = new LinkedHashSet<>();
            List<String> staleAssets = new ArrayList<>();
            for (SysPluginEntity plugin : query().where(p -> p.status().ne(PluginStatus.UNINSTALLED)).toList()) {
                //升级先铺后切期间版本账本处于中间态：只清理本地目录，不动共享资产，避免把刚铺的新版本当超保留删除
                boolean unstable = plugin.getStatus() == PluginStatus.UPGRADING
                        || StringUtils.isNotEmpty(plugin.getExpectedVersion());
                List<SysPluginVersionEntity> rows = db.queryable(SysPluginVersionEntity.class)
                        .where(v -> {
                            v.pluginId().eq(plugin.getPluginId());
                            v.status().ne(PluginVersionStatus.REMOVED);
                        })
                        .orderBy(v -> v.installTime().desc())
                        .toList();
                long kept = 0;
                for (SysPluginVersionEntity row : rows) {
                    boolean active = row.getVersion().equals(plugin.getActiveVersion());
                    boolean retained = active || kept < keepVersions;
                    if (retained) {
                        if (StringUtils.isNotEmpty(row.getJarPath())) {
                            keep.add(row.getJarPath());
                        }
                        if (!active) {
                            kept++;
                        }
                    } else if (!unstable && StringUtils.isNotEmpty(row.getStorageKey())
                            //安全期内的版本可能仍在铺建/切换途中，共享资产一律不删
                            && row.getInstallTime() != null && row.getInstallTime().isBefore(safeBefore)) {
                        staleAssets.add(row.getStorageKey());
                    }
                }
            }
            pluginFileCleaner.cleanup(keep);
            for (String key : staleAssets) {
                try {
                    backendSelector.current().delete(key);
                } catch (Throwable e) {
                    log.warn("清理超保留期插件资产失败[{}]: {}", key, e.toString());
                }
            }
        } catch (Throwable e) {
            log.error("清理插件失效版本文件失败", e);
        }
    }

    private void doInstall(PluginJarInspector.JarInfo info, byte[] bytes, boolean enableAfterInstall) {
        String pluginId = info.pluginId();
        SysPluginEntity existing = findByPluginId(pluginId);
        if (!canInstallVersion(existing, info.version())) {
            throw new BusinessException("插件[" + pluginId + "]当前版本为[" + existing.getActiveVersion()
                    + "]，只允许安装更高版本");
        }
        String oldVersion = existing == null ? null : existing.getActiveVersion();
        boolean wasEnabled = existing != null
                && existing.getStatus() != PluginStatus.UNINSTALLED
                && Boolean.TRUE.equals(existing.getEnabled());

        String jarName = pluginPaths.jarName(pluginId, info.version());
        String storageKey = StorageKeys.pluginKey(pluginId, info.version(), jarName);
        writeAsset(storageKey, bytes, info.sha256());
        try {
            self.recordInstall(info, storageKey);
        } catch (RuntimeException e) {
            deleteAssetQuietly(storageKey);
            throw e;
        }

        if (wasEnabled && oldVersion != null && !oldVersion.equals(info.version())) {
            upgrade(pluginId, oldVersion, info.version());
        } else if (wasEnabled || enableAfterInstall) {
            enableInternal(pluginId, info.version());
        } else {
            log.info("插件[{}]版本[{}]已安装（未启用）", pluginId, info.version());
        }
        cleanupFiles();
    }

    /**
     * 写入版本账本并更新主表：已启用插件的升级不动 activeVersion（先铺后切由 upgrade 完成切换）；
     * 同版本失败行/卸载后重装复用原行（唯一键 pluginId+version）
     *
     * @param info       jar 元信息
     * @param storageKey 统一存储键
     */
    @Transaction
    public void recordInstall(PluginJarInspector.JarInfo info, String storageKey) {
        LocalDateTime now = LocalDateTime.now();
        SysPluginVersionEntity versionRow = findVersion(info.pluginId(), info.version());
        boolean insertVersion = versionRow == null;
        if (insertVersion) {
            versionRow = new SysPluginVersionEntity();
            versionRow.setId(IdUtils.getId());
            versionRow.setPluginId(info.pluginId());
            versionRow.setVersion(info.version());
        }
        versionRow.setStorageKey(storageKey);
        versionRow.setJarPath(pluginPaths.relativeJarPath(info.pluginId(), info.version()));
        versionRow.setJarName(pluginPaths.jarName(info.pluginId(), info.version()));
        versionRow.setSha256(info.sha256());
        versionRow.setSize(info.size());
        versionRow.setStatus(PluginVersionStatus.INSTALLED);
        versionRow.setPluginClasses(info.pluginClasses());
        versionRow.setInstallTime(now);
        versionRow.setLastError("");
        if (insertVersion) {
            db.insertable(versionRow).executeRows();
        } else {
            db.updatable(versionRow).executeRows();
        }

        SysPluginEntity plugin = findByPluginId(info.pluginId());
        boolean insertPlugin = plugin == null;
        boolean upgrading = !insertPlugin && plugin.getStatus() == PluginStatus.ENABLED
                && Boolean.TRUE.equals(plugin.getEnabled())
                && StringUtils.isNotEmpty(plugin.getActiveVersion())
                && !plugin.getActiveVersion().equals(info.version());
        if (insertPlugin) {
            plugin = new SysPluginEntity();
            plugin.setId(IdUtils.getId());
            plugin.setPluginId(info.pluginId());
            plugin.setInstalledTime(now);
            plugin.setEnabled(false);
            plugin.setStatus(PluginStatus.INSTALLED);
        }
        plugin.setName(info.name());
        plugin.setDescription(info.description());
        plugin.setAuthor(info.author());
        plugin.setLastError("");
        if (!upgrading) {
            plugin.setActiveVersion(info.version());
            plugin.setActiveVersionId(versionRow.getId());
            plugin.setExpectedVersion(null);
            plugin.setStatus(PluginStatus.INSTALLED);
        }

        if (insertPlugin) {
            insert(plugin);
        } else {
            update(plugin);
        }
    }

    private void doEnable(String pluginId) {
        SysPluginEntity plugin = requirePlugin(pluginId);
        if (plugin.getStatus() == PluginStatus.UNINSTALLED) {
            throw new BusinessException("插件[" + pluginId + "]已卸载，请重新安装");
        }
        if (StringUtils.isEmpty(plugin.getActiveVersion())) {
            throw new BusinessException("插件[" + pluginId + "]没有可用的版本");
        }
        if (plugin.getStatus() == PluginStatus.ENABLED && isLoaded(pluginId)) {
            return;
        }
        enableInternal(pluginId, plugin.getActiveVersion());
    }

    private void doDisable(String pluginId) {
        SysPluginEntity plugin = requirePlugin(pluginId);
        if (plugin.getStatus() == PluginStatus.UNINSTALLED) {
            return;
        }
        plugin.setStatus(PluginStatus.DISABLED);
        plugin.setEnabled(false);
        plugin.setExpectedVersion(null);
        plugin.setLastError("");
        update(plugin);
        pluginCoordinator.publishChange(pluginId, PluginChangeEvent.ACTION_DISABLE, plugin.getActiveVersion());
        pluginCoordinator.reconcile(pluginId);
        log.info("插件[{}]已停用", pluginId);
    }

    private void doUninstall(String pluginId) {
        SysPluginEntity plugin = requirePlugin(pluginId);
        guardUninstall(plugin);
        plugin.setStatus(PluginStatus.UNINSTALLED);
        plugin.setEnabled(false);
        plugin.setExpectedVersion(null);
        plugin.setLastError("");
        update(plugin);
        pluginCoordinator.publishChange(pluginId, PluginChangeEvent.ACTION_UNINSTALL, null);
        pluginCoordinator.reconcile(pluginId);
        markVersionsRemoved(pluginId);
        deleteAssets(pluginId);
        cleanupFiles();
        log.info("插件[{}]已卸载", pluginId);
    }

    private void doRollback(String pluginId, String targetVersion) {
        if (StringUtils.isEmpty(targetVersion)) {
            throw new BusinessException("目标版本不能为空");
        }
        SysPluginEntity plugin = requirePlugin(pluginId);
        if (plugin.getStatus() == PluginStatus.UNINSTALLED) {
            throw new BusinessException("插件[" + pluginId + "]已卸载，无法回滚");
        }
        SysPluginVersionEntity target = findVersion(pluginId, targetVersion);
        if (target == null || target.getStatus() == PluginVersionStatus.REMOVED) {
            throw new BusinessException("插件[" + pluginId + "]版本[" + targetVersion + "]不存在或已删除");
        }
        if (targetVersion.equals(plugin.getActiveVersion())) {
            return;
        }
        long keepVersions = Solon.cfg().getLong(ConfigKey.PLUGIN_KEEP_VERSIONS, 3L);
        List<String> retained = retainedVersions(pluginId, keepVersions);
        if (!retained.contains(targetVersion)) {
            throw new BusinessException("插件[" + pluginId + "]仅可回滚到最近保留的版本" + retained
                    + "，[" + targetVersion + "]不在保留清单内");
        }
        String oldVersion = plugin.getActiveVersion();
        boolean enabled = Boolean.TRUE.equals(plugin.getEnabled());
        self.applyActive(pluginId, targetVersion, enabled ? PluginStatus.ENABLED : PluginStatus.DISABLED,
                enabled, oldVersion);
        pluginCoordinator.publishChange(pluginId, PluginChangeEvent.ACTION_ROLLBACK, targetVersion);
        if (enabled) {
            pluginCoordinator.reconcile(pluginId);
        }
        log.info("插件[{}]已回滚：{} -> {}", pluginId, oldVersion, targetVersion);
    }

    /**
     * 启用（加载 activeVersion）：写期望态后由协调器在本节点加载；本节点失败读出节点行报错
     */
    private void enableInternal(String pluginId, String version) {
        SysPluginVersionEntity versionRow = requireVersion(pluginId, version);
        SysPluginEntity plugin = requirePlugin(pluginId);
        plugin.setEnabled(true);
        plugin.setStatus(PluginStatus.ENABLED);
        plugin.setActiveVersion(version);
        plugin.setActiveVersionId(versionRow.getId());
        plugin.setExpectedVersion(null);
        plugin.setEnabledTime(LocalDateTime.now());
        plugin.setLastError("");
        update(plugin);
        self.markVersionActive(pluginId, version);

        pluginCoordinator.publishChange(pluginId, PluginChangeEvent.ACTION_ENABLE, version);
        pluginCoordinator.reconcile(pluginId);
        SysPluginNodeEntity local = pluginNodeService.find(pluginId, pluginNodeService.currentNodeId());
        if (local == null || local.getState() != PluginNodeState.ACTIVE) {
            String reason = local == null || StringUtils.isEmpty(local.getLastError())
                    ? "未知原因" : local.getLastError();
            throw new BusinessException("插件[" + pluginId + "]启用失败: " + reason);
        }
        log.info("插件[{}]已启用，版本[{}]", pluginId, version);
    }

    /**
     * 升级「先铺后切」：预铺就绪后才切换激活版本；超时/本节点预铺失败保持原版本不变
     */
    private void upgrade(String pluginId, String oldVersion, String newVersion) {
        SysPluginEntity plugin = requirePlugin(pluginId);
        plugin.setStatus(PluginStatus.UPGRADING);
        plugin.setExpectedVersion(newVersion);
        plugin.setLastError("");
        update(plugin);
        pluginCoordinator.publishChange(pluginId, PluginChangeEvent.ACTION_PREPARE, newVersion);
        pluginCoordinator.reconcile(pluginId);

        SysPluginNodeEntity local = pluginNodeService.find(pluginId, pluginNodeService.currentNodeId());
        if (local != null && local.getState() == PluginNodeState.FAILED) {
            String reason = StringUtils.isEmpty(local.getLastError()) ? "未知原因" : local.getLastError();
            revertUpgrade(pluginId, oldVersion, "本节点预铺新版本[" + newVersion + "]失败: " + reason);
            throw new BusinessException("插件[" + pluginId + "]升级失败（本节点预铺失败），已保持原版本["
                    + oldVersion + "]: " + reason);
        }
        long seconds = Solon.cfg().getLong(ConfigKey.CLUSTER_PLUGIN_PREPARE_TIMEOUT_SECONDS, 90L);
        if (!pluginCoordinator.awaitPrepared(pluginId, newVersion, Duration.ofSeconds(seconds))) {
            revertUpgrade(pluginId, oldVersion, "升级准备超时（" + seconds + "秒内部分节点未就绪）");
            throw new BusinessException("插件[" + pluginId + "]升级准备超时，部分节点未就绪，已保持原版本["
                    + oldVersion + "]");
        }

        self.applyActive(pluginId, newVersion, PluginStatus.ENABLED, true, null);
        pluginCoordinator.publishChange(pluginId, PluginChangeEvent.ACTION_ACTIVATE, newVersion);
        pluginCoordinator.reconcile(pluginId);
        log.info("插件[{}]升级完成：{} -> {}", pluginId, oldVersion, newVersion);
    }

    private void revertUpgrade(String pluginId, String oldVersion, String reason) {
        SysPluginEntity plugin = requirePlugin(pluginId);
        plugin.setStatus(PluginStatus.ENABLED);
        plugin.setExpectedVersion(null);
        plugin.setActiveVersion(oldVersion);
        plugin.setLastError(truncate(reason));
        update(plugin);
        pluginCoordinator.publishChange(pluginId, PluginChangeEvent.ACTION_ACTIVATE, oldVersion);
        pluginCoordinator.reconcile(pluginId);
    }

    /**
     * 切换激活版本（先铺后切切换/启用/回滚共用）：版本账本与主表在同一事务内落定
     *
     * @param pluginId    插件ID
     * @param version     目标版本
     * @param status      主表状态
     * @param enabled     期望运行态
     * @param rollbackFrom 回滚来源版本（非回滚传 null）
     */
    @Transaction
    public void applyActive(String pluginId, String version, PluginStatus status, boolean enabled, String rollbackFrom) {
        LocalDateTime now = LocalDateTime.now();
        db.updatable(SysPluginVersionEntity.class)
                .where(v -> {
                    v.pluginId().eq(pluginId);
                    v.status().eq(PluginVersionStatus.ACTIVE);
                    v.version().ne(version);
                })
                .setColumns(v -> {
                    v.status().set(PluginVersionStatus.SUPERSEDED);
                    v.removeTime().set(now);
                })
                .executeRows();

        SysPluginVersionEntity versionRow = requireVersion(pluginId, version);
        versionRow.setStatus(PluginVersionStatus.ACTIVE);
        versionRow.setActiveTime(now);
        versionRow.setLastError("");
        db.updatable(versionRow).executeRows();

        SysPluginEntity plugin = requirePlugin(pluginId);
        plugin.setActiveVersion(version);
        plugin.setActiveVersionId(versionRow.getId());
        plugin.setStatus(status);
        plugin.setEnabled(enabled);
        plugin.setExpectedVersion(null);
        plugin.setLastError("");
        if (rollbackFrom != null) {
            plugin.setRollbackFrom(rollbackFrom);
        }
        if (enabled) {
            plugin.setEnabledTime(now);
        }
        update(plugin);
    }

    /**
     * 标记版本行为激活（版本账本内部切换，不改主表运行态）
     */
    @Transaction
    public void markVersionActive(String pluginId, String version) {
        LocalDateTime now = LocalDateTime.now();
        db.updatable(SysPluginVersionEntity.class)
                .where(v -> {
                    v.pluginId().eq(pluginId);
                    v.status().eq(PluginVersionStatus.ACTIVE);
                    v.version().ne(version);
                })
                .setColumns(v -> {
                    v.status().set(PluginVersionStatus.SUPERSEDED);
                    v.removeTime().set(now);
                })
                .executeRows();
        SysPluginVersionEntity versionRow = requireVersion(pluginId, version);
        versionRow.setStatus(PluginVersionStatus.ACTIVE);
        versionRow.setActiveTime(now);
        versionRow.setLastError("");
        db.updatable(versionRow).executeRows();
    }

    private void markVersionsRemoved(String pluginId) {
        db.updatable(SysPluginVersionEntity.class)
                .where(v -> {
                    v.pluginId().eq(pluginId);
                    v.status().ne(PluginVersionStatus.REMOVED);
                })
                .setColumns(v -> {
                    v.status().set(PluginVersionStatus.REMOVED);
                    v.removeTime().set(LocalDateTime.now());
                })
                .executeRows();
    }

    /**
     * 卸载保护：节点定义/运行实例、插件菜单授权、插件字典引用任一命中即阻断卸载
     */
    private void guardUninstall(SysPluginEntity plugin) {
        String pluginId = plugin.getPluginId();
        List<String> refs = new ArrayList<>();
        guardDefinitionRefs(plugin, refs);
        guardMenuRefs(pluginId, refs);
        guardDictRefs(pluginId, refs);
        if (!refs.isEmpty()) {
            throw new BusinessException("插件[" + pluginId + "]仍被以下定义/运行/授权引用，请先调整后再卸载："
                    + String.join("；", refs));
        }
    }

    /**
     * 节点定义与运行实例引用：插件登记的节点类型仍被工作流/数据流定义或运行中的实例引用
     */
    private void guardDefinitionRefs(SysPluginEntity plugin, List<String> refs) {
        String pluginId = plugin.getPluginId();
        Set<String> types = new LinkedHashSet<>(storedNodeTypes(plugin));
        types.addAll(flowNodeRegistry.typesOf(pluginId));
        types.addAll(dataflowNodeRegistry.typesOf(pluginId));
        if (types.isEmpty()) {
            log.debug("插件[{}]未记录节点类型，跳过节点定义引用检查", pluginId);
            return;
        }
        for (SysBizWorkflowEntity workflow : db.queryable(SysBizWorkflowEntity.class)
                .select(w -> w.FETCHER.id().name().definition()).toList()) {
            if (containsAnyType(workflow.getDefinition(), types)) {
                refs.add("工作流[" + workflow.getName() + "]");
            }
        }
        for (SysBizWorkflowVersionEntity version : db.queryable(SysBizWorkflowVersionEntity.class)
                .select(v -> v.FETCHER.workflowId().version().definition()).toList()) {
            if (containsAnyType(version.getDefinition(), types)) {
                refs.add("工作流版本[" + version.getWorkflowId() + "#" + version.getVersion() + "]");
            }
        }
        for (SysTaskEntity task : db.queryable(SysTaskEntity.class)
                .where(t -> t.taskType().eq(TASK_TYPE_DATA_FLOW))
                .select(t -> t.FETCHER.id().name().flowDefinition()).toList()) {
            if (containsAnyType(task.getFlowDefinition(), types)) {
                refs.add("数据流任务[" + task.getName() + "]");
            }
        }
        for (SysDyApiEntity api : db.queryable(SysDyApiEntity.class)
                .select(a -> a.FETCHER.id().name().flowDefinition().draftDefinition()).toList()) {
            if (containsAnyType(api.getFlowDefinition(), types) || containsAnyType(api.getDraftDefinition(), types)) {
                refs.add("动态接口[" + api.getName() + "]");
            }
        }
        for (SysDynamicApiVersionEntity version : db.queryable(SysDynamicApiVersionEntity.class)
                .select(v -> v.FETCHER.apiId().version().definition()).toList()) {
            if (containsAnyType(version.getDefinition(), types)) {
                refs.add("动态接口版本[" + version.getApiId() + "#" + version.getVersion() + "]");
            }
        }
        for (SysDataFlowRunEntity run : db.queryable(SysDataFlowRunEntity.class)
                .where(r -> r.status().in(List.of(DfRunStatusEnum.RUNNING, DfRunStatusEnum.WAITING_PLUGIN)))
                .select(r -> r.FETCHER.id().graphSnapshot()).toList()) {
            if (containsAnyType(run.getGraphSnapshot(), types)) {
                refs.add("运行中的数据流[" + run.getId() + "]");
            }
        }
    }

    /**
     * 菜单引用：插件登记的菜单仍被角色/岗位/用户/部门授权时阻断卸载
     */
    private void guardMenuRefs(String pluginId, List<String> refs) {
        List<SysMenuEntity> menus = db.queryable(SysMenuEntity.class)
                .where(m -> m.pluginId().eq(pluginId))
                .select(m -> m.FETCHER.id().title())
                .toList();
        if (menus.isEmpty()) {
            return;
        }
        List<Long> menuIds = menus.stream().map(SysMenuEntity::getId).toList();
        long roleRefs = db.queryable(SysRoleMenuEntity.class).where(x -> x.menuId().in(menuIds)).count();
        long postRefs = db.queryable(SysPostMenuEntity.class).where(x -> x.menuId().in(menuIds)).count();
        long userRefs = db.queryable(SysUserMenuEntity.class).where(x -> x.menuId().in(menuIds)).count();
        long deptRefs = db.queryable(SysDeptMenuEntity.class).where(x -> x.menuId().in(menuIds)).count();
        if (roleRefs + postRefs + userRefs + deptRefs > 0) {
            refs.add("菜单[" + menuTitles(menus) + "]仍被授权引用（角色" + roleRefs + "、岗位" + postRefs
                    + "、用户" + userRefs + "、部门" + deptRefs + "）");
        }
    }

    /**
     * 字典引用：插件登记的字典仍被数据模型字段引用时阻断卸载
     */
    private void guardDictRefs(String pluginId, List<String> refs) {
        List<SysDictEntity> dicts = db.queryable(SysDictEntity.class)
                .where(d -> d.pluginId().eq(pluginId))
                .select(d -> d.FETCHER.id().name())
                .toList();
        if (dicts.isEmpty()) {
            return;
        }
        List<Long> dictIds = dicts.stream().map(SysDictEntity::getId).toList();
        long fieldRefs = db.queryable(SysBizDataModelFieldEntity.class).where(f -> f.dictId().in(dictIds)).count();
        if (fieldRefs > 0) {
            refs.add("字典[" + dictTitles(dicts) + "]仍被数据模型字段引用（" + fieldRefs + " 处）");
        }
    }

    /**
     * 菜单标题清单（最多列 5 个，超出给出总数）
     */
    private static String menuTitles(List<SysMenuEntity> menus) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < menus.size() && i < 5; i++) {
            if (i > 0) {
                sb.append("、");
            }
            sb.append(menus.get(i).getTitle());
        }
        if (menus.size() > 5) {
            sb.append(" 等").append(menus.size()).append("个");
        }
        return sb.toString();
    }

    /**
     * 字典名称清单（最多列 5 个，超出给出总数）
     */
    private static String dictTitles(List<SysDictEntity> dicts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < dicts.size() && i < 5; i++) {
            if (i > 0) {
                sb.append("、");
            }
            sb.append(dicts.get(i).getName());
        }
        if (dicts.size() > 5) {
            sb.append(" 等").append(dicts.size()).append("个");
        }
        return sb.toString();
    }

    private List<String> storedNodeTypes(SysPluginEntity plugin) {
        if (StringUtils.isEmpty(plugin.getNodeTypes())) {
            return List.of();
        }
        try {
            List<String> types = JsonUtils.deserialize(plugin.getNodeTypes(), JsonUtils.listType(String.class));
            return types == null ? List.of() : types;
        } catch (Exception e) {
            log.warn("插件[{}]登记节点类型解析失败: {}", plugin.getPluginId(), e.toString());
            return List.of();
        }
    }

    private static boolean containsAnyType(String json, Set<String> types) {
        if (StringUtils.isEmpty(json)) {
            return false;
        }
        for (String type : types) {
            if (json.contains("\"type\":\"" + type + "\"") || json.contains("\"type\": \"" + type + "\"")) {
                return true;
            }
        }
        return false;
    }

    /**
     * 保留版本清单：未删除版本按安装时间倒序取前 keep 个（含当前激活版本）
     */
    private List<String> retainedVersions(String pluginId, long keepVersions) {
        List<SysPluginVersionEntity> rows = db.queryable(SysPluginVersionEntity.class)
                .where(v -> {
                    v.pluginId().eq(pluginId);
                    v.status().ne(PluginVersionStatus.REMOVED);
                })
                .orderBy(v -> v.installTime().desc())
                .toList();
        List<String> retained = new ArrayList<>();
        for (SysPluginVersionEntity row : rows) {
            if (retained.size() >= keepVersions) {
                break;
            }
            retained.add(row.getVersion());
        }
        return retained;
    }

    private void deleteAssets(String pluginId) {
        List<SysPluginVersionEntity> rows = db.queryable(SysPluginVersionEntity.class)
                .where(v -> v.pluginId().eq(pluginId))
                .toList();
        for (SysPluginVersionEntity row : rows) {
            if (StringUtils.isNotEmpty(row.getStorageKey())) {
                deleteAssetQuietly(row.getStorageKey());
            }
        }
    }

    private void writeAsset(String storageKey, byte[] bytes, String sha256) {
        try {
            backendSelector.current().put(storageKey, new ByteArrayInputStream(bytes), bytes.length, sha256);
        } catch (Throwable e) {
            throw new BusinessException("写入插件资产失败: " + rootMessage(e), e);
        }
    }

    private void deleteAssetQuietly(String storageKey) {
        try {
            backendSelector.current().delete(storageKey);
        } catch (Throwable e) {
            log.warn("删除插件资产失败[{}]: {}", storageKey, e.toString());
        }
    }

    private boolean canInstallVersion(SysPluginEntity existing, String newVersion) {
        if (existing == null
                || existing.getStatus() == PluginStatus.UNINSTALLED
                || existing.getStatus() == PluginStatus.FAILED
                || StringUtils.isEmpty(existing.getActiveVersion())) {
            return true;
        }
        return VersionComparator.compare(newVersion, existing.getActiveVersion()) > 0;
    }

    private SysPluginEntity findByPluginId(String pluginId) {
        if (StringUtils.isEmpty(pluginId)) {
            return null;
        }
        return query().where(p -> p.pluginId().eq(pluginId)).firstOrNull();
    }

    private SysPluginEntity requirePlugin(String pluginId) {
        SysPluginEntity plugin = findByPluginId(pluginId);
        if (plugin == null) {
            throw new BusinessException("插件[" + pluginId + "]不存在");
        }
        return plugin;
    }

    private SysPluginVersionEntity findVersion(String pluginId, String version) {
        if (StringUtils.isEmpty(pluginId) || StringUtils.isEmpty(version)) {
            return null;
        }
        return db.queryable(SysPluginVersionEntity.class)
                .where(v -> {
                    v.pluginId().eq(pluginId);
                    v.version().eq(version);
                })
                .firstOrNull();
    }

    private SysPluginVersionEntity requireVersion(String pluginId, String version) {
        SysPluginVersionEntity row = findVersion(pluginId, version);
        if (row == null) {
            throw new BusinessException("插件[" + pluginId + "]版本[" + version + "]不存在");
        }
        return row;
    }

    private byte[] readBytes(UploadedFile file) {
        if (file == null) {
            throw new BusinessException("请选择要上传的插件 jar 文件");
        }
        try {
            if (file.isEmpty()) {
                throw new BusinessException("请选择要上传的插件 jar 文件");
            }
            return file.getContentAsBytes();
        } catch (IOException e) {
            throw new BusinessException("读取上传文件失败: " + e.getMessage(), e);
        }
    }

    private static String rootMessage(Throwable e) {
        Throwable current = e;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return StringUtils.isNotEmpty(message) ? message : current.getClass().getSimpleName();
    }

    private static String truncate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() > MAX_ERROR_LENGTH ? text.substring(0, MAX_ERROR_LENGTH) : text;
    }
}

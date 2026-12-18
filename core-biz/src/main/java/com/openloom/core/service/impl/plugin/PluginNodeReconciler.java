package com.openloom.core.service.impl.plugin;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.HashUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.dataflow.SysDataFlowRunEntity;
import com.openloom.core.domain.dyapi.SysDynamicApiVersionEntity;
import com.openloom.core.domain.dyapi.SysDyApiEntity;
import com.openloom.core.domain.plugin.PluginNodeState;
import com.openloom.core.domain.plugin.PluginStatus;
import com.openloom.core.domain.plugin.SysPluginEntity;
import com.openloom.core.domain.plugin.SysPluginVersionEntity;
import com.openloom.core.domain.task.SysTaskEntity;
import com.openloom.core.kernel.plugin.PluginDrainRegistry;
import com.openloom.core.service.cluster.ILeaderService;
import com.openloom.core.service.dataflow.IDataFlowRunService;
import com.openloom.core.service.flow.IFlowEngineService;
import com.openloom.core.service.impl.file.storage.StorageBackendSelector;
import com.openloom.core.service.impl.flow.FlowNodeRegistry;
import com.openloom.dataflow.engine.FlowRunSpec;
import com.openloom.dataflow.engine.TriggerContext;
import com.openloom.dataflow.engine.node.NodeRegistry;
import com.openloom.dataflow.spi.DfOwnerTypeEnum;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import com.openloom.core.service.impl.file.storage.StorageKeys;
import com.openloom.core.service.impl.hotplug.PluginPaths;
import com.openloom.core.service.impl.hotplug.PluginRuntime;
import com.openloom.core.service.plugin.IPluginExtensionRegistrar;
import com.openloom.core.service.plugin.IPluginNodeReconciler;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 本节点插件对账：把全局期望态（{@code sys_plugin}）对齐到本节点运行时，并维护本节点实况行。
 * <p>纯幂等操作：读期望态 → 预铺/加载/卸载 → 上报节点行。失败只记本节点 FAILED（不动全局 enabled），
 * 由事件唤醒或定时对账重试自愈。</p>
 * <p>升级「先铺后切」：期望表存在与激活版本不同的 {@code expectedVersion} 时只铺资产并上报 DOWNLOADED，
 * 不切换运行版本；全局切换后 expectedVersion 清空，再次对账才加载新版本。</p>
 */
@Component
@Slf4j
public class PluginNodeReconciler implements IPluginNodeReconciler {
    /**
     * 同一插件的对账串行化（事件与定时对账可能并发触发）
     */
    private final ConcurrentHashMap<String, ReentrantLock> locks = new ConcurrentHashMap<>();

    @Inject
    private EasyEntityQuery db;
    @Inject
    private PluginRuntime pluginRuntime;
    @Inject
    private PluginPaths pluginPaths;
    @Inject
    private PluginNodeService nodeService;
    @Inject
    private StorageBackendSelector backendSelector;
    @Inject
    private IPluginExtensionRegistrar extensionRegistrar;
    @Inject
    private ILeaderService leaderService;
    @Inject
    private IFlowEngineService flowEngineService;
    @Inject
    private IDataFlowRunService dataFlowRunService;
    @Inject
    private FlowNodeRegistry flowNodeRegistry;
    @Inject
    private NodeRegistry dataflowNodeRegistry;

    @Override
    public void reconcile(String pluginId) {
        if (StringUtils.isEmpty(pluginId)) {
            return;
        }
        ReentrantLock lock = locks.computeIfAbsent(pluginId, key -> new ReentrantLock());
        lock.lock();
        try {
            doReconcile(pluginId);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void reconcileAll() {
        for (SysPluginEntity plugin : db.queryable(SysPluginEntity.class).toList()) {
            try {
                reconcile(plugin.getPluginId());
            } catch (Throwable e) {
                log.error("插件[{}]对账异常", plugin.getPluginId(), e);
            }
        }
    }

    private void doReconcile(String pluginId) {
        SysPluginEntity plugin = findByPluginId(pluginId);
        if (plugin == null) {
            drainAndUnload(pluginId);
            nodeService.reportSelf(pluginId, null, PluginNodeState.UNLOADED, "");
            return;
        }
        if (plugin.getStatus() == PluginStatus.UNINSTALLED || !Boolean.TRUE.equals(plugin.getEnabled())) {
            drainAndUnload(pluginId);
            nodeService.reportSelf(pluginId, plugin.getActiveVersion(), PluginNodeState.UNLOADED, "");
            return;
        }
        String active = plugin.getActiveVersion();
        if (StringUtils.isEmpty(active)) {
            nodeService.reportSelf(pluginId, null, PluginNodeState.FAILED, "插件缺少激活版本");
            return;
        }
        String expected = plugin.getExpectedVersion();
        boolean prepareOnly = StringUtils.isNotEmpty(expected) && !expected.equals(active);
        String target = prepareOnly ? expected : active;
        try {
            Path jar = ensureJar(pluginId, target);
            if (prepareOnly) {
                nodeService.reportSelf(pluginId, target, PluginNodeState.DOWNLOADED, "");
                log.info("插件[{}]已在本节点预铺版本[{}]（等待全局切换）", pluginId, target);
                return;
            }
            if (pluginRuntime.isLoaded(pluginId, target)) {
                nodeService.reportSelf(pluginId, target, PluginNodeState.ACTIVE, "");
                recordNodeTypes(pluginId);
                resumeFlows(pluginId);
                return;
            }
            pluginRuntime.stopAndUnloadAll(pluginId);
            extensionRegistrar.unregister(pluginId);
            pluginRuntime.loadAndStart(pluginId, target, jar);
            nodeService.reportSelf(pluginId, target, PluginNodeState.ACTIVE, "");
            log.info("插件[{}]已在本节点加载版本[{}]", pluginId, target);
            recordNodeTypes(pluginId);
            resumeFlows(pluginId);
        } catch (Throwable e) {
            String reason = rootMessage(e);
            log.warn("插件[{}]在本节点对齐版本[{}]失败: {}", pluginId, target, reason);
            nodeService.reportSelf(pluginId, target, PluginNodeState.FAILED, reason);
        }
    }

    /**
     * 回写插件登记的节点类型（供卸载引用检查在插件未加载时使用）
     */
    private void recordNodeTypes(String pluginId) {
        var types = new java.util.ArrayList<String>(flowNodeRegistry.typesOf(pluginId));
        types.addAll(dataflowNodeRegistry.typesOf(pluginId));
        if (types.isEmpty()) {
            return;
        }
        db.updatable(SysPluginEntity.class)
                .where(p -> p.pluginId().eq(pluginId))
                .setColumns(p -> p.nodeTypes().set(JsonUtils.serialize(types)))
                .executeRows();
    }

    /**
     * 插件在本节点就绪后恢复被阻塞的运行：仅首领节点执行一次
     * <p>流程实例停在插件节点（PAUSED_WAIT_PLUGIN）的令牌续推；数据流运行（WAITING_PLUGIN）
     * 按宿主当前定义重跑一份新记录。每节点都执行会重复推进，故以首领身份单点驱动；
     * 失败只告警，随下次对账重试。</p>
     */
    private void resumeFlows(String pluginId) {
        if (!leaderService.isLeader()) {
            return;
        }
        try {
            int resumed = flowEngineService.resumePausedForPlugin(pluginId);
            if (resumed > 0) {
                log.info("插件[{}]恢复后已续推 {} 个暂停实例", pluginId, resumed);
            }
        } catch (Throwable e) {
            log.warn("插件[{}]恢复后流程续推失败: {}", pluginId, rootMessage(e));
        }
        resumeDataflowRuns(pluginId);
    }

    /**
     * 重跑等待该插件的数据流运行：快照含该插件节点类型才重跑；先条件关闭旧等待记录
     * （CAS），避免多节点或重复对账在同一运行上重复重跑
     */
    private void resumeDataflowRuns(String pluginId) {
        Collection<String> types = dataflowNodeRegistry.typesOf(pluginId);
        if (types.isEmpty()) {
            return;
        }
        List<SysDataFlowRunEntity> runs;
        try {
            runs = db.queryable(SysDataFlowRunEntity.class)
                    .where(r -> r.status().eq(DfRunStatusEnum.WAITING_PLUGIN))
                    .toList();
        } catch (Throwable e) {
            log.warn("插件[{}]恢复后查询等待插件的数据流运行失败: {}", pluginId, rootMessage(e));
            return;
        }
        int resumed = 0;
        for (SysDataFlowRunEntity run : runs) {
            if (!containsAnyType(run.getGraphSnapshot(), types)) {
                continue;
            }
            try {
                FlowRunSpec spec = rebuildSpec(run);
                if (spec == null) {
                    log.warn("数据流运行[{}]等待的插件[{}]已恢复，但宿主定义缺失，跳过自动重跑", run.getId(), pluginId);
                    continue;
                }
                long closed = db.updatable(SysDataFlowRunEntity.class)
                        .where(r -> {
                            r.id().eq(run.getId());
                            r.status().eq(DfRunStatusEnum.WAITING_PLUGIN);
                        })
                        .setColumns(r -> {
                            r.status().set(DfRunStatusEnum.CANCELED);
                            r.endedAt().set(LocalDateTime.now());
                            r.errorMessage().set("插件[" + pluginId + "]恢复后自动重跑，原等待记录关闭");
                        })
                        .executeRows();
                if (closed == 0) {
                    continue;
                }
                dataFlowRunService.runDefinitionAsync(spec);
                resumed++;
            } catch (Throwable e) {
                log.warn("数据流运行[{}]插件[{}]恢复后重跑失败: {}", run.getId(), pluginId, rootMessage(e));
            }
        }
        if (resumed > 0) {
            log.info("插件[{}]恢复后已重跑 {} 个等待插件的数据流运行", pluginId, resumed);
        }
    }

    /**
     * 按运行记录重建运行规格：宿主定义取当前生效定义（任务）或运行时的发布版本定义（接口，缺版本行回退当前定义），
     * 触发入参复用运行时的入参快照；宿主已删除或未定义时返回 null
     */
    private FlowRunSpec rebuildSpec(SysDataFlowRunEntity run) {
        Map<String, Object> inputVars = StringUtils.isEmpty(run.getInputParams())
                ? Map.of()
                : JsonUtils.deserialize(run.getInputParams());
        Map<String, Object> vars = inputVars == null ? Map.of() : inputVars;
        if (run.getOwnerType() == DfOwnerTypeEnum.TASK) {
            SysTaskEntity task = db.queryable(SysTaskEntity.class)
                    .where(t -> t.id().eq(run.getOwnerId()))
                    .firstOrNull();
            if (task == null || StringUtils.isEmpty(task.getFlowDefinition())) {
                return null;
            }
            Long compId = run.getCompId() != null ? run.getCompId() : task.getCompId();
            TriggerContext trigger = TriggerContext.cron(run.getOperatorId(), run.getOperatorName(), compId, vars, null);
            return new FlowRunSpec(DfOwnerTypeEnum.TASK, task.getId(), null, task.getFlowDefinition(), trigger);
        }
        SysDynamicApiVersionEntity version = run.getOwnerVersion() == null ? null
                : db.queryable(SysDynamicApiVersionEntity.class)
                .where(v -> {
                    v.apiId().eq(run.getOwnerId());
                    v.version().eq(run.getOwnerVersion());
                })
                .firstOrNull();
        String definition;
        Long compId = run.getCompId();
        if (version != null && StringUtils.isNotEmpty(version.getDefinition())) {
            definition = version.getDefinition();
        } else {
            SysDyApiEntity api = db.queryable(SysDyApiEntity.class)
                    .where(a -> a.id().eq(run.getOwnerId()))
                    .firstOrNull();
            if (api == null || StringUtils.isEmpty(api.getFlowDefinition())) {
                return null;
            }
            definition = api.getFlowDefinition();
        }
        TriggerContext trigger = TriggerContext.api(run.getOperatorId(), run.getOperatorName(), compId,
                run.getTriggerIp(), vars, run.getOwnerId());
        return new FlowRunSpec(DfOwnerTypeEnum.API, run.getOwnerId(), run.getOwnerVersion(), definition, trigger);
    }

    /**
     * 插件节点类型是否出现在图快照中（与卸载检查同口径，按 {@code "type":"xxx"} 精确匹配）
     */
    private static boolean containsAnyType(String json, Collection<String> types) {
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
     * 排空并卸载本节点该插件的全部版本（停用/卸载共用）
     */
    private void drainAndUnload(String pluginId) {
        if (!pluginRuntime.isLoadedAnyVersion(pluginId)) {
            return;
        }
        nodeService.reportSelf(pluginId, null, PluginNodeState.DRAINING, "");
        long seconds = Solon.cfg().getLong(ConfigKey.CLUSTER_PLUGIN_DRAIN_TIMEOUT_SECONDS, 30L);
        if (!PluginDrainRegistry.awaitDrained(pluginId, Duration.ofSeconds(seconds))) {
            log.warn("插件[{}]停用排空超时（{}秒），仍有 {} 个在途执行，强制停止",
                    pluginId, seconds, PluginDrainRegistry.inFlight(pluginId));
        }
        List<String> versions = pluginRuntime.stopAndUnloadAll(pluginId);
        extensionRegistrar.unregister(pluginId);
        log.info("插件[{}]已在本节点卸载版本{}", pluginId, versions);
    }

    /**
     * 确保目标版本 jar 落在本节点可用位置：优先统一存储（校验 sha256），历史行回退本地路径校验
     */
    private Path ensureJar(String pluginId, String version) {
        SysPluginVersionEntity row = findVersion(pluginId, version);
        if (row == null) {
            throw new BusinessException("插件[" + pluginId + "]版本[" + version + "]不存在");
        }
        String storageKey = row.getStorageKey();
        if (StringUtils.isNotEmpty(storageKey)) {
            StorageKeys.validate(storageKey);
            return backendSelector.current().ensureLocal(storageKey, row.getSha256());
        }
        Path jar;
        try {
            jar = pluginPaths.resolve(row.getJarPath());
        } catch (IllegalArgumentException e) {
            throw new BusinessException("插件文件路径非法: " + row.getJarPath(), e);
        }
        if (!Files.isRegularFile(jar)) {
            throw new BusinessException("插件文件缺失: " + row.getJarPath() + "，请重新安装");
        }
        String actual = HashUtils.sha256(jar.toFile());
        if (!actual.equalsIgnoreCase(row.getSha256())) {
            throw new BusinessException("插件文件校验失败（SHA-256 不一致）: " + row.getJarPath());
        }
        return jar;
    }

    private SysPluginEntity findByPluginId(String pluginId) {
        return db.queryable(SysPluginEntity.class)
                .where(p -> p.pluginId().eq(pluginId))
                .firstOrNull();
    }

    private SysPluginVersionEntity findVersion(String pluginId, String version) {
        return db.queryable(SysPluginVersionEntity.class)
                .where(v -> {
                    v.pluginId().eq(pluginId);
                    v.version().eq(version);
                })
                .firstOrNull();
    }

    private static String rootMessage(Throwable e) {
        Throwable current = e;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return StringUtils.isNotEmpty(message) ? message : current.getClass().getSimpleName();
    }
}

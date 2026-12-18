package com.openloom.core.service.impl.hotplug;

import com.openloom.core.kernel.plugin.PluginLoadScope;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.core.handle.Action;
import org.noear.solon.core.handle.Handler;
import org.noear.solon.core.route.Router;
import org.noear.solon.core.route.RouterDefault;
import org.noear.solon.core.route.Routing;
import org.noear.solon.core.route.VersionedTarget;
import org.noear.solon.hotplug.PluginInfo;
import org.noear.solon.hotplug.PluginManager;
import org.noear.solon.hotplug.PluginPackage;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 插件热加载运行时：封装 solon-hotplug 的 {@link PluginManager}，负责加载/启动/停止/卸载，
 * 以及停用前的路由摘除。
 * <p>登记名固定为 {@code {pluginId}@{version}}：{@link PluginManager#add} 同名不会覆盖，
 * 且 Windows 下旧 jar 被旧类加载器持有时无法原地删除，必须按版本使用不同路径。</p>
 * <p>插件在 {@code start()} 期间注册扩展点时，通过 {@link PluginLoadScope} 得知归属插件ID。</p>
 */
@Component
@Slf4j
public class PluginRuntime {
    /**
     * 插件登记名分隔符
     */
    private static final String NAME_SEPARATOR = "@";

    /**
     * 插件登记名
     *
     * @param pluginId 插件ID
     * @param version  版本号
     * @return 登记名
     */
    public static String registrationName(String pluginId, String version) {
        return pluginId + NAME_SEPARATOR + version;
    }

    /**
     * 加载并启动插件：在 {@link PluginLoadScope} 内执行 start，扩展点注册据此获得归属插件ID
     *
     * @param pluginId 插件ID
     * @param version  版本号
     * @param jar      jar 文件
     */
    public void loadAndStart(String pluginId, String version, Path jar) {
        String name = registrationName(pluginId, version);
        PluginManager.add(name, jar.toFile());
        PluginLoadScope.enter(pluginId);
        try {
            PluginManager.start(name);
        } finally {
            PluginLoadScope.exit();
        }
    }

    /**
     * 指定版本是否已启动
     *
     * @param pluginId 插件ID
     * @param version  版本号
     * @return 已启动返回 true
     */
    public boolean isLoaded(String pluginId, String version) {
        PluginInfo info = find(registrationName(pluginId, version));
        return info != null && info.getStarted();
    }

    /**
     * 该插件的任意版本是否已在本节点加载
     *
     * @param pluginId 插件ID
     * @return 已加载返回 true
     */
    public boolean isLoadedAnyVersion(String pluginId) {
        String prefix = pluginId + NAME_SEPARATOR;
        for (PluginInfo info : PluginManager.getPlugins()) {
            if (info.getName().startsWith(prefix) && info.getStarted()) {
                return true;
            }
        }
        return false;
    }

    /**
     * 停止插件：先摘除该插件类加载器注册到主容器的路由（必须在类加载器关闭前），再停止插件包
     *
     * @param pluginId 插件ID
     * @param version  版本号
     */
    public void stop(String pluginId, String version) {
        String name = registrationName(pluginId, version);
        PluginInfo info = find(name);
        if (info == null) {
            return;
        }
        ClassLoader classLoader = classLoaderOf(info);
        if (classLoader != null) {
            purgeRoutes(classLoader);
        }
        PluginManager.stop(name);
    }

    /**
     * 卸载插件类加载器并摘除登记（调用前应已 {@link #stop}）
     *
     * @param pluginId 插件ID
     * @param version  版本号
     */
    public void unload(String pluginId, String version) {
        String name = registrationName(pluginId, version);
        if (find(name) == null) {
            return;
        }
        PluginManager.unload(name);
        PluginManager.remove(name);
    }

    /**
     * 停止并卸载该插件在本节点加载的全部版本（升级前清场、停用与卸载共用）
     *
     * @param pluginId 插件ID
     * @return 实际处理过的版本号清单（停止或卸载任一步成功即计入）
     */
    public List<String> stopAndUnloadAll(String pluginId) {
        String prefix = pluginId + NAME_SEPARATOR;
        List<PluginInfo> matched = new ArrayList<>();
        for (PluginInfo info : PluginManager.getPlugins()) {
            if (info.getName().startsWith(prefix)) {
                matched.add(info);
            }
        }
        List<String> versions = new ArrayList<>();
        for (PluginInfo info : matched) {
            String version = info.getName().substring(prefix.length());
            try {
                stop(pluginId, version);
            } catch (Throwable e) {
                log.warn("停止插件[{}@{}]失败: {}", pluginId, version, e.toString());
            }
            try {
                unload(pluginId, version);
            } catch (Throwable e) {
                log.warn("卸载插件[{}@{}]失败: {}", pluginId, version, e.toString());
            }
            versions.add(version);
        }
        return versions;
    }

    /**
     * 该插件版本的类加载器
     *
     * @param pluginId 插件ID
     * @param version  版本号
     * @return 已加载返回类加载器，未加载返回 null
     */
    @Nullable
    public ClassLoader classLoader(String pluginId, String version) {
        PluginInfo info = find(registrationName(pluginId, version));
        return info == null ? null : classLoaderOf(info);
    }

    /**
     * 摘除指定类加载器注册的全部控制器路由
     * <p>进程内路由统一注册到主 {@link Router}，插件子上下文停止不会移除它们；必须在
     * {@link PluginPackage#unloadJar} 关闭类加载器之前调用。</p>
     *
     * @param classLoader 插件类加载器
     */
    public void purgeRoutes(ClassLoader classLoader) {
        Router router = Solon.app().router();
        Set<Class<?>> controllers = new HashSet<>();
        Set<String> routeKeys = new HashSet<>();

        for (Routing<Handler> routing : router.findAll()) {
            for (VersionedTarget<Handler> target : routing.targets()) {
                if (target.getTarget() instanceof Action action
                        && action.controller().clz().getClassLoader() == classLoader) {
                    controllers.add(action.controller().clz());
                    String method = routing.method() == null ? "" : routing.method().name();
                    routeKeys.add(routing.path() + ":" + method);
                }
            }
        }

        if (controllers.isEmpty()) {
            return;
        }
        for (Class<?> controller : controllers) {
            router.remove(controller);
        }
        evictRoutingCache(router, routeKeys);
        log.info("已摘除插件路由 {} 条（控制器 {} 个）", routeKeys.size(), controllers.size());
    }

    /**
     * 清理 Solon 路由匹配缓存的条目
     * <p>{@code Router.remove(Class)} 只从路由表摘除目标，不清理 {@code routingCache}；不清理会导致
     * 同一路径+方法再次注册时复用已摘除的路由对象，重新启用的插件路由永远不生效。
     * 该缓存为 {@link RouterDefault} 私有字段（Solon 4.0.x），升级 Solon 时必须复核字段名。</p>
     */
    private void evictRoutingCache(Router router, Collection<String> routeKeys) {
        if (!(router instanceof RouterDefault)) {
            return;
        }
        try {
            Field field = RouterDefault.class.getDeclaredField("routingCache");
            field.setAccessible(true);
            Object value = field.get(router);
            if (value instanceof Map<?, ?> cache) {
                for (String key : routeKeys) {
                    cache.remove(key);
                }
            }
        } catch (Throwable e) {
            log.warn("清理 Solon 路由缓存失败，插件重新启用后同路径路由可能不生效: {}", e.toString());
        }
    }

    @Nullable
    private PluginInfo find(String name) {
        for (PluginInfo info : PluginManager.getPlugins()) {
            if (name.equals(info.getName())) {
                return info;
            }
        }
        return null;
    }

    @Nullable
    private ClassLoader classLoaderOf(PluginInfo info) {
        PluginPackage pluginPackage = info.getAddinPackage();
        return pluginPackage == null ? null : pluginPackage.getClassLoader();
    }
}

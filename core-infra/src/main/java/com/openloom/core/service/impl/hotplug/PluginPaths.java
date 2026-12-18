package com.openloom.core.service.impl.hotplug;

import com.openloom.core.service.impl.file.storage.StorageRootResolver;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 插件目录布局：位于存储根下的 {@code plugins}（shared 模式即共享卷，s3 模式为节点本地缓存根）。
 * <pre>
 * {storageRoot}/plugins/{pluginId}/{version}/{pluginId}-{version}.jar
 * {storageRoot}/plugins/.staging/          上传暂存
 * {storageRoot}/plugins/.pending-delete/   删不掉的旧 jar 兜底（Windows 下已加载 jar 无法删除时移入）
 * </pre>
 */
@Component
@Slf4j
public class PluginPaths {
    /**
     * 插件根目录名
     */
    public static final String PLUGIN_DIR = "plugins";
    /**
     * 上传暂存目录名
     */
    public static final String STAGING_DIR = ".staging";
    /**
     * 待删目录名
     */
    public static final String PENDING_DELETE_DIR = ".pending-delete";

    @Inject
    private StorageRootResolver rootResolver;

    /**
     * 插件根目录
     *
     * @return 插件根目录绝对路径
     */
    public Path root() {
        return rootResolver.pluginsRoot();
    }

    /**
     * 上传暂存目录
     *
     * @return 暂存目录
     */
    public Path stagingDir() {
        return root().resolve(STAGING_DIR);
    }

    /**
     * 待删目录
     *
     * @return 待删目录
     */
    public Path pendingDeleteDir() {
        return root().resolve(PENDING_DELETE_DIR);
    }

    /**
     * jar 文件名
     *
     * @param pluginId 插件ID
     * @param version  版本号
     * @return 文件名
     */
    public String jarName(String pluginId, String version) {
        return pluginId + "-" + version + ".jar";
    }

    /**
     * jar 相对插件根目录的路径（入库格式，统一使用 /）
     *
     * @param pluginId 插件ID
     * @param version  版本号
     * @return 相对路径
     */
    public String relativeJarPath(String pluginId, String version) {
        return pluginId + "/" + version + "/" + jarName(pluginId, version);
    }

    /**
     * jar 绝对路径
     *
     * @param pluginId 插件ID
     * @param version  版本号
     * @return 绝对路径
     */
    public Path jarFile(String pluginId, String version) {
        return root().resolve(pluginId).resolve(version).resolve(jarName(pluginId, version));
    }

    /**
     * 解析库中记录的相对路径，拒绝越出插件根目录的路径
     *
     * @param relativePath 相对路径
     * @return 绝对路径
     */
    public Path resolve(String relativePath) {
        Path root = root();
        Path resolved = root.resolve(relativePath).normalize();
        if (!resolved.startsWith(root)) {
            throw new IllegalArgumentException("插件路径越界: " + relativePath);
        }
        return resolved;
    }

    /**
     * 创建根目录、暂存目录与待删目录
     *
     * @throws IOException 创建失败
     */
    public void ensureDirs() throws IOException {
        Files.createDirectories(root());
        Files.createDirectories(stagingDir());
        Files.createDirectories(pendingDeleteDir());
    }
}

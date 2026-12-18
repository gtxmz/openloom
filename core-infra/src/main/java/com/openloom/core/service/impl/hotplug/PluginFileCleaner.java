package com.openloom.core.service.impl.hotplug;

import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * 插件文件清理：删除不在保留集合中的版本 jar、孤儿目录、{@code .pending-delete} 中的待删文件与过期暂存文件。
 * <p>Windows 下已加载（或刚卸载但句柄未释放）的 jar 删除会失败，此时移入 {@code .pending-delete} 等待下次清理；
 * Linux 下删除天然成功，不做系统分支判断——判据是操作结果本身。</p>
 * <p>调用方负责给出保留集合（当前激活版本 jar 的相对路径），清理器不访问数据库。</p>
 */
@Component
@Slf4j
public class PluginFileCleaner {
    /**
     * 上传暂存文件的过期时长（毫秒）
     */
    private static final long STAGING_EXPIRE_MILLIS = 60L * 60 * 1000;

    @Inject
    private PluginPaths pluginPaths;

    /**
     * 执行清理
     *
     * @param keepRelativePaths 需要保留的 jar 相对路径集合（{pluginId}/{version}/{pluginId}-{version}.jar）
     * @return 删除的文件数（含移入待删目录的文件）
     */
    public int cleanup(Set<String> keepRelativePaths) {
        Path root = pluginPaths.root();
        if (!Files.isDirectory(root)) {
            return 0;
        }
        try {
            Files.createDirectories(pluginPaths.pendingDeleteDir());
            Files.createDirectories(pluginPaths.stagingDir());
        } catch (IOException e) {
            log.warn("创建插件清理目录失败: {}", e.toString());
            return 0;
        }

        int removed = cleanPendingDelete();
        removed += cleanStaging();

        List<Path> jars = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(root, 3)) {
            stream.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".jar"))
                    .forEach(jars::add);
        } catch (IOException e) {
            log.warn("遍历插件目录失败: {}", e.toString());
            return removed;
        }

        Set<Path> parents = new LinkedHashSet<>();
        for (Path jar : jars) {
            if (jar.startsWith(pluginPaths.pendingDeleteDir()) || jar.startsWith(pluginPaths.stagingDir())) {
                continue;
            }
            String relative = root.relativize(jar).toString().replace('\\', '/');
            if (!keepRelativePaths.contains(relative)) {
                removed += deleteOrQuarantine(jar) ? 1 : 0;
                parents.add(jar.getParent());
            }
        }

        for (Path parent : parents) {
            deleteEmptyDirsUpTo(root, parent);
        }

        if (removed > 0) {
            log.info("插件文件清理完成：删除/隔离 {} 个文件", removed);
        }
        return removed;
    }

    private int cleanPendingDelete() {
        Path pending = pluginPaths.pendingDeleteDir();
        int removed = 0;
        try (Stream<Path> stream = Files.list(pending)) {
            for (Path file : stream.toList()) {
                if (Files.isRegularFile(file) && deleteOrQuarantine(file)) {
                    removed++;
                }
            }
        } catch (IOException e) {
            log.warn("清理插件待删目录失败: {}", e.toString());
        }
        return removed;
    }

    private int cleanStaging() {
        Path staging = pluginPaths.stagingDir();
        long expireBefore = System.currentTimeMillis() - STAGING_EXPIRE_MILLIS;
        int removed = 0;
        try (Stream<Path> stream = Files.list(staging)) {
            for (Path file : stream.toList()) {
                try {
                    if (Files.isRegularFile(file)
                            && Files.getLastModifiedTime(file).toMillis() < expireBefore
                            && Files.deleteIfExists(file)) {
                        removed++;
                    }
                } catch (IOException e) {
                    log.warn("清理插件暂存文件失败: {}，原因: {}", file, e.toString());
                }
            }
        } catch (IOException e) {
            log.warn("清理插件暂存目录失败: {}", e.toString());
        }
        return removed;
    }

    /**
     * 删除文件；失败时移入 {@code .pending-delete}（同名冲突时追加时间戳）
     *
     * @param file 文件
     * @return 已删除返回 true，移入待删目录或彻底失败返回 false
     */
    public boolean deleteOrQuarantine(Path file) {
        try {
            if (Files.deleteIfExists(file)) {
                return true;
            }
            return false;
        } catch (IOException e) {
            Path quarantine = pluginPaths.pendingDeleteDir()
                    .resolve(file.getFileName() + "." + System.currentTimeMillis());
            try {
                Files.move(file, quarantine, StandardCopyOption.REPLACE_EXISTING);
                if (isWindows()) {
                    log.info("插件文件暂无法删除，已移入待删目录: {} -> {}", file, quarantine.getFileName());
                } else {
                    log.warn("插件文件删除失败，已移入待删目录: {}，原因: {}", file, e.toString());
                }
            } catch (IOException moveError) {
                log.warn("插件文件删除与隔离均失败，等待下次清理: {}，原因: {}", file, moveError.toString());
            }
            return false;
        }
    }

    private void deleteEmptyDirsUpTo(Path root, Path dir) {
        Path current = dir;
        while (current != null && !current.equals(root) && current.startsWith(root)) {
            try (Stream<Path> children = Files.list(current)) {
                if (children.findAny().isPresent()) {
                    return;
                }
            } catch (IOException e) {
                return;
            }
            try {
                Files.deleteIfExists(current);
            } catch (IOException e) {
                return;
            }
            current = current.getParent();
        }
    }

    private boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("windows");
    }
}

package com.openloom.core.service.impl.dydatasource;

import com.openloom.core.service.impl.file.storage.StorageRootResolver;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 历史自定义驱动目录布局：{@code {root}/jdbc-driver/{uuid}/{fileName}}。
 * <p>新上传已改用统一存储（{@link JdbcDriverFileStore} + {@code storageKey}），本类仅用于兼容读取与清理
 * 旧版本落盘绝对路径的历史记录；{@link #driverDir(String)} 不再用于写入新文件。</p>
 */
@Component
@Slf4j
public class JdbcDriverPaths {
    /**
     * 驱动根目录名
     */
    public static final String DRIVER_DIR = "jdbc-driver";

    @Inject
    private StorageRootResolver rootResolver;

    /**
     * 驱动根目录
     *
     * @return 驱动根目录绝对路径
     */
    public Path root() {
        return rootResolver.jdbcDriverRoot();
    }

    /**
     * 新驱动文件目录
     *
     * @param uuid 目录名（随机 uuid）
     * @return 目录绝对路径
     */
    public Path driverDir(String uuid) {
        return root().resolve(uuid).toAbsolutePath().normalize();
    }

    /**
     * 解析库中记录的绝对路径，拒绝越出驱动根目录的路径
     *
     * @param absolutePath 记录的绝对路径
     * @return 绝对路径
     */
    public Path resolve(String absolutePath) {
        Path root = root();
        Path resolved = Paths.get(absolutePath).toAbsolutePath().normalize();
        if (!resolved.startsWith(root)) {
            throw new IllegalArgumentException("驱动文件路径越界: " + absolutePath);
        }
        return resolved;
    }
}

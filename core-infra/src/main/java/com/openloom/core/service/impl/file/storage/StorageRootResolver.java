package com.openloom.core.service.impl.file.storage;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.event.ConfigEvent;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.service.file.storage.IStorageBackend;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 存储根解析：统一业务文件、插件资产与自定义驱动的根目录来源。
 * <p>shared 模式下为共享卷根目录（缺省 /home/openloom/upload）；s3 模式下为各节点本地缓存根。</p>
 * <p>配置值以共享配置为准，本地缓存短 TTL 后刷新；ConfigEvent 仅作提前失效提示（事件丢失时由 TTL 兜底收敛）。</p>
 */
@Slf4j
@Component
public class StorageRootResolver {
    /**
     * 缺省共享根目录
     */
    private static final String DEFAULT_SHARED_ROOT = "/home/openloom/upload";

    /**
     * 共享配置本地缓存有效期：过期后重新读取共享配置，保证多节点配置一致
     */
    private static final long CONFIG_CACHE_TTL_MS = 5000L;

    @Inject
    private IConfigService configService;
    @Inject
    private IEventBusService eventBusService;

    private volatile String storageType = IStorageBackend.TYPE_SHARED;
    private volatile String sharedRoot = DEFAULT_SHARED_ROOT;
    private volatile boolean sharedRootExplicit;
    private volatile String localCacheDir;
    private volatile String jdbcDir;
    private volatile long lastLoadAt;
    private final Object reloadLock = new Object();

    @Init
    public void init() {
        reload();
        eventBusService.subscribe(ConfigEvent.class, message -> {
            var event = message.data();
            if (event == null) {
                return;
            }
            var key = event.key();
            if (ConfigKey.STORAGE_TYPE.equals(key)
                    || ConfigKey.STORAGE_SHARED_ROOT.equals(key)
                    || ConfigKey.STORAGE_LOCAL_CACHE_DIR.equals(key)
                    || ConfigKey.STORAGE_JDBC_DIR.equals(key)) {
                //仅作提前失效提示，真正取值仍从共享配置读取，事件丢失或乱序时由 TTL 兜底
                lastLoadAt = 0L;
            }
        });
    }

    private void ensureFresh() {
        if (System.currentTimeMillis() - lastLoadAt < CONFIG_CACHE_TTL_MS) {
            return;
        }
        synchronized (reloadLock) {
            if (System.currentTimeMillis() - lastLoadAt < CONFIG_CACHE_TTL_MS) {
                return;
            }
            reload();
        }
    }

    private void reload() {
        try {
            var type = configService.getString(ConfigKey.STORAGE_TYPE);
            storageType = StringUtils.isNotEmpty(type) ? type.trim().toLowerCase() : IStorageBackend.TYPE_SHARED;

            var root = configService.getString(ConfigKey.STORAGE_SHARED_ROOT);
            if (StringUtils.isNotEmpty(root)) {
                sharedRoot = root;
                sharedRootExplicit = true;
            } else {
                sharedRoot = DEFAULT_SHARED_ROOT;
                sharedRootExplicit = false;
            }

            var cache = configService.getString(ConfigKey.STORAGE_LOCAL_CACHE_DIR);
            localCacheDir = StringUtils.isNotEmpty(cache) ? cache : null;

            var jdbc = configService.getString(ConfigKey.STORAGE_JDBC_DIR);
            jdbcDir = StringUtils.isNotEmpty(jdbc) ? jdbc : null;
        } catch (Exception e) {
            log.warn("读取存储配置失败，沿用上次配置: storageType={}, sharedRoot={}", storageType, sharedRoot, e);
        } finally {
            //失败也推进刷新时间，避免配置源不可用时每次调用都重试
            lastLoadAt = System.currentTimeMillis();
        }
    }

    /**
     * 当前存储类型（shared/s3）
     */
    public String storageType() {
        ensureFresh();
        return storageType;
    }

    /**
     * 共享卷根目录（绝对路径）
     */
    public Path sharedRoot() {
        ensureFresh();
        return Paths.get(sharedRoot).toAbsolutePath().normalize();
    }

    /**
     * 共享卷根目录是否来自显式配置（未配置时使用缺省根目录）
     */
    public boolean sharedRootExplicit() {
        ensureFresh();
        return sharedRootExplicit;
    }

    /**
     * 本地缓存根目录：s3 模式下 ensureLocal 的落盘位置；shared 模式与共享根相同
     */
    public Path localCacheRoot() {
        ensureFresh();
        if (!IStorageBackend.TYPE_S3.equals(storageType)) {
            return Paths.get(sharedRoot).toAbsolutePath().normalize();
        }
        var cache = localCacheDir;
        if (StringUtils.isEmpty(cache)) {
            cache = Paths.get(System.getProperty("java.io.tmpdir"), "openloom-storage-cache").toString();
        }
        return Paths.get(cache).toAbsolutePath().normalize();
    }

    /**
     * 插件资产根目录（{root}/plugins）
     */
    public Path pluginsRoot() {
        return localCacheRoot().resolve("plugins");
    }

    /**
     * 历史自定义驱动根目录（仅兼容读取旧记录）：配置了 {@code open-loom.storage.jdbc-dir} 用它，否则 {root}/jdbc-driver
     */
    public Path jdbcDriverRoot() {
        ensureFresh();
        if (StringUtils.isNotEmpty(jdbcDir)) {
            return Paths.get(jdbcDir).toAbsolutePath().normalize();
        }
        return localCacheRoot().resolve("jdbc-driver");
    }
}

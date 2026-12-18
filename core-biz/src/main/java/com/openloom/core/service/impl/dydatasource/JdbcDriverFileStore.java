package com.openloom.core.service.impl.dydatasource;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.HashUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.dydatasource.SysJdbcDriverFileEntity;
import com.openloom.core.service.impl.file.storage.StorageBackendSelector;
import com.openloom.core.service.impl.file.storage.StorageKeys;
import com.openloom.core.utils.ClusterUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 自定义 JDBC 驱动文件统一存取：新上传文件写入当前存储后端（shared 共享卷 / s3 对象存储），
 * 存储键落入 sys_jdbc_driver_file.storage_key；历史仅保存绝对路径的记录按本地路径兼容读取并尽力惰性迁移。
 * <p>各节点不缓存驱动文件，首次使用时按 driverId 查库并从这里读取，因此不需要节点间互相同步文件。</p>
 */
@Component
@XSlf4j
public class JdbcDriverFileStore {
    /**
     * 启动扫描历史记录的分批大小
     */
    private static final int LEGACY_BATCH_SIZE = 200;

    @Inject
    private EasyEntityQuery db;
    @Inject
    private StorageBackendSelector backendSelector;
    @Inject
    private JdbcDriverPaths driverPaths;

    /**
     * 生成驱动文件统一存储键
     *
     * @param uuid     一次上传的唯一标识
     * @param index    JAR 序号（从 1 开始）
     * @param fileName 原始文件名
     * @return 通过校验的存储键
     */
    public String keyOf(String uuid, int index, String fileName) {
        return StorageKeys.driverKey(uuid, index, fileName);
    }

    /**
     * 写入统一存储后端
     *
     * @param storageKey 存储键
     * @param bytes      文件内容
     * @param sha256     内容 SHA-256
     */
    public void store(String storageKey, byte[] bytes, String sha256) {
        StorageKeys.validate(storageKey);
        try {
            backendSelector.current().put(storageKey, new ByteArrayInputStream(bytes), bytes.length, sha256);
        } catch (RuntimeException e) {
            throw new BusinessException("写入驱动文件失败: " + rootMessage(e), e);
        } catch (Throwable e) {
            throw new BusinessException("写入驱动文件失败: " + rootMessage(e));
        }
    }

    /**
     * 尽力删除统一存储中的驱动文件，失败仅记录告警
     *
     * @param storageKey 存储键，为空时直接返回
     */
    public void deleteQuietly(String storageKey) {
        if (StringUtils.isEmpty(storageKey)) {
            return;
        }
        try {
            StorageKeys.validate(storageKey);
            backendSelector.current().delete(storageKey);
        } catch (Throwable e) {
            log.warn("删除驱动文件失败[{}]: {}", storageKey, e.toString());
        }
    }

    /**
     * 读取驱动文件内容并做 SHA-256 校验：优先按 storageKey 从统一存储读取；
     * 历史记录回退本地绝对路径读取，读取成功后尽力惰性迁移到统一存储
     *
     * @param file 驱动文件记录
     * @return 文件字节内容
     */
    public byte[] load(SysJdbcDriverFileEntity file) {
        AssertUtils.notNull(file, "驱动文件记录不能为空");
        String storageKey = file.getStorageKey();
        if (StringUtils.isNotEmpty(storageKey)) {
            StorageKeys.validate(storageKey);
            try {
                Path local = backendSelector.current().ensureLocal(storageKey, file.getSha256());
                return readAndVerify(file, local);
            } catch (BusinessException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new BusinessException("读取驱动文件失败: " + file.getFileName() + "（" + rootMessage(e) + "）", e);
            }
        }
        byte[] bytes = readLegacy(file);
        migrateLegacy(file, bytes);
        return bytes;
    }

    private byte[] readLegacy(SysJdbcDriverFileEntity file) {
        if (StringUtils.isEmpty(file.getPath())) {
            throw new BusinessException("驱动文件记录缺少存储信息: " + file.getFileName() + "，请重新上传");
        }
        Path path;
        try {
            path = driverPaths.resolve(file.getPath());
        } catch (IllegalArgumentException e) {
            throw new BusinessException(e.getMessage(), e);
        }
        if (!Files.isRegularFile(path)) {
            throw new BusinessException("驱动文件缺失: " + file.getFileName() + "，请重新上传");
        }
        return readAndVerify(file, path);
    }

    private static byte[] readAndVerify(SysJdbcDriverFileEntity file, Path local) {
        try {
            byte[] bytes = Files.readAllBytes(local);
            if (StringUtils.isNotEmpty(file.getSha256())
                    && !HashUtils.sha256(bytes).equalsIgnoreCase(file.getSha256())) {
                throw new BusinessException("驱动文件校验失败（SHA-256 不一致）: " + file.getFileName());
            }
            return bytes;
        } catch (IOException e) {
            throw new BusinessException("读取驱动文件失败: " + file.getFileName(), e);
        }
    }

    /**
     * 将历史绝对路径记录迁移到统一存储并回填 storageKey；使用确定性键，多节点并发迁移幂等
     *
     * @return 是否迁移成功（失败只告警，不阻断本次读取）
     */
    boolean migrateLegacy(SysJdbcDriverFileEntity file, byte[] bytes) {
        if (file == null || file.getId() == null || bytes == null) {
            return false;
        }
        String storageKey;
        try {
            int index = (file.getSort() == null ? 0 : file.getSort()) + 1;
            storageKey = StorageKeys.driverKey("legacy-" + file.getId(), index, legacyFileName(file));
        } catch (RuntimeException e) {
            log.warn("历史驱动文件[{}]生成存储键失败，跳过迁移: {}", file.getId(), e.getMessage());
            return false;
        }
        try {
            String sha = StringUtils.isNotEmpty(file.getSha256()) ? file.getSha256() : HashUtils.sha256(bytes);
            store(storageKey, bytes, sha);
            db.updatable(SysJdbcDriverFileEntity.class)
                    .setColumns(f -> f.storageKey().set(storageKey))
                    .where(f -> {
                        f.id().eq(file.getId());
                        f.or(() -> {
                            f.storageKey().isNull();
                            f.storageKey().eq("");
                        });
                    })
                    .executeRows();
            log.info("历史驱动文件[{}]已迁移到统一存储: {}", file.getId(), storageKey);
            return true;
        } catch (RuntimeException e) {
            log.warn("历史驱动文件[{}]迁移失败（不影响本次读取，下次访问重试）: {}", file.getId(), rootMessage(e));
            return false;
        }
    }

    private static String legacyFileName(SysJdbcDriverFileEntity file) {
        String name = file.getFileName();
        if (StringUtils.isEmpty(name)) {
            name = "driver-" + file.getId() + ".jar";
        }
        name = name.replaceAll("[^A-Za-z0-9._\\-\\u4e00-\\u9fa5]", "_");
        if (name.length() > 200) {
            name = name.substring(name.length() - 200);
        }
        return name;
    }

    /**
     * 启动时扫描历史绝对路径记录：可读的惰性迁移到统一存储；集群模式下存在历史记录时打印明显告警，不阻塞启动
     */
    @Init(async = true)
    public void ensureLegacyMigratedOnStartup() {
        if (db == null) {
            return;
        }
        try {
            long legacyCount = db.queryable(SysJdbcDriverFileEntity.class)
                    .where(f -> f.or(() -> {
                        f.storageKey().isNull();
                        f.storageKey().eq("");
                    }))
                    .count();
            if (legacyCount <= 0) {
                return;
            }
            if (ClusterUtils.isClusterMode()) {
                log.warn("集群模式下存在{}条仅保存绝对路径的历史 JDBC 驱动文件记录：这些路径可能只在个别节点可读；"
                                + "请确认 {} 挂载路径各节点一致并启用当前统一存储（shared/s3），或删除这些历史驱动后重新上传",
                        legacyCount, ConfigKey.STORAGE_SHARED_ROOT);
            }
            long lastId = 0L;
            int migrated = 0;
            while (true) {
                final long cursor = lastId;
                List<SysJdbcDriverFileEntity> rows = db.queryable(SysJdbcDriverFileEntity.class)
                        .configure(c -> c.setPrintSQL(false))
                        .where(f -> {
                            f.id().gt(cursor);
                            f.or(() -> {
                                f.storageKey().isNull();
                                f.storageKey().eq("");
                            });
                        })
                        .orderBy(f -> f.id().asc())
                        .limit(0, LEGACY_BATCH_SIZE)
                        .toList();
                if (rows.isEmpty()) {
                    break;
                }
                for (var row : rows) {
                    lastId = row.getId();
                    try {
                        byte[] bytes = readLegacy(row);
                        if (migrateLegacy(row, bytes)) {
                            migrated++;
                        }
                    } catch (RuntimeException e) {
                        log.debug("历史驱动文件[{}]在本节点不可读，跳过惰性迁移: {}", row.getId(), e.getMessage());
                    }
                }
            }
            if (migrated > 0) {
                log.info("历史 JDBC 驱动文件惰性迁移完成：{}个", migrated);
            }
        } catch (Throwable e) {
            log.warn("启动扫描历史 JDBC 驱动文件异常（不影响启动）：{}", e.getMessage());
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
}

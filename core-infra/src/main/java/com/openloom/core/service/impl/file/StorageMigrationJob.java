package com.openloom.core.service.impl.file;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.constant.JobName;
import com.openloom.core.domain.file.SysFilePathEntity;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.file.storage.IStorageBackend;
import com.openloom.core.service.impl.file.storage.StorageKeys;
import com.openloom.core.service.impl.file.storage.StorageRootResolver;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.scheduling.ScheduledAnno;
import org.noear.solon.scheduling.scheduled.manager.IJobManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * 存量文件迁移：把 {@code storage_type} 为空或 {@code local-abs} 的历史绝对路径记录迁入当前存储后端。
 * <p>由开关 {@code open-loom.storage.migrate.enabled} 控制，调度语义 LEADER_ONLY（由协调层认领）；
 * 批量 200、按主键游标推进天然可断点续跑；只增不删（不删除旧绝对路径文件），
 * 目标 key 由内容确定，重复执行结果一致。</p>
 */
@Slf4j
@Component
public class StorageMigrationJob {
    /**
     * 单批迁移条数
     */
    private static final int BATCH_SIZE = 200;

    @Inject
    private IJobManager jobManager;
    @Inject
    private EasyEntityQuery db;
    @Inject
    private IConfigService configService;
    @Inject
    private StorageRootResolver rootResolver;

    private final Map<String, IStorageBackend> backends = new HashMap<>();

    @Init
    public void init() {
        for (var backend : Solon.context().getBeansOfType(IStorageBackend.class)) {
            backends.put(backend.type(), backend);
        }
        if (!jobManager.jobExists(JobName.STORAGE_MIGRATION)) {
            var scheduled = new ScheduledAnno()
                    .name(JobName.STORAGE_MIGRATION)
                    .cron("0 40 3 * * ?")
                    .enable(true)
                    .zone("Asia/Shanghai");
            jobManager.jobAdd(JobName.STORAGE_MIGRATION, scheduled, _ -> migrate());
        }
    }

    /**
     * 执行迁移（一次任务执行内循环处理全部分批）
     *
     * @return 本次迁移的记录数
     */
    public int migrate() {
        var enabled = configService.getString(ConfigKey.STORAGE_MIGRATE_ENABLED);
        if (enabled == null || !"true".equalsIgnoreCase(enabled.trim())) {
            return 0;
        }
        var backend = currentBackend();
        long lastId = 0L;
        int migrated = 0;
        while (true) {
            final long cursor = lastId;
            var rows = db.queryable(SysFilePathEntity.class)
                    .where(f -> {
                        f.id().gt(cursor);
                        f.or(() -> {
                            f.storageType().isNull();
                            f.storageType().eq(IStorageBackend.TYPE_LOCAL_ABS);
                        });
                    })
                    .orderBy(f -> f.id().asc())
                    .limit(0, BATCH_SIZE)
                    .toList();
            if (rows.isEmpty()) {
                break;
            }
            for (var row : rows) {
                lastId = row.getId();
                if (migrateOne(row, backend)) {
                    migrated++;
                }
            }
        }
        if (migrated > 0) {
            log.info("==> 存量文件迁移完成:{}个", migrated);
        }
        return migrated;
    }

    private boolean migrateOne(SysFilePathEntity row, IStorageBackend backend) {
        var legacyPath = row.getPath();
        if (StringUtils.isEmpty(legacyPath)) {
            return false;
        }
        var target = row.getSize() == null || StringUtils.isEmpty(row.getHash())
                ? null
                : StorageKeys.migrateKey(LocalDateTime.now(), row.getHash(), row.getSize());
        if (target == null) {
            log.warn("存量文件记录缺少 hash/size，跳过迁移: id={}", row.getId());
            return false;
        }
        Path source = Path.of(legacyPath);
        if (!Files.isRegularFile(source)) {
            log.warn("存量文件缺失，保留原记录待人工处理: id={}, path={}", row.getId(), legacyPath);
            return false;
        }
        try {
            // shared 模式且文件已在共享根内：直接接管为相对 key，零拷贝
            if (IStorageBackend.TYPE_SHARED.equals(backend.type())) {
                var root = rootResolver.sharedRoot();
                var normalized = source.toAbsolutePath().normalize();
                if (normalized.startsWith(root)) {
                    var key = root.relativize(normalized).toString().replace('\\', '/');
                    updateRow(row.getId(), key, backend.type());
                    return true;
                }
            }
            if (!backend.exists(target)) {
                backend.put(target, source, null);
            }
            updateRow(row.getId(), target, backend.type());
            return true;
        } catch (Exception e) {
            log.warn("存量文件迁移失败，保留原记录待下次重试: id={}, path={}, 原因:{}",
                    row.getId(), legacyPath, e.getMessage(), e);
            return false;
        }
    }

    private void updateRow(Long id, String key, String storageType) {
        StorageKeys.validate(key);
        db.updatable(SysFilePathEntity.class)
                .setColumns(f -> {
                    f.path().set(key);
                    f.storageType().set(storageType);
                })
                .whereById(id)
                .executeRows();
    }

    private IStorageBackend currentBackend() {
        var backend = backends.get(rootResolver.storageType());
        if (backend == null) {
            backend = backends.get(IStorageBackend.TYPE_SHARED);
        }
        if (backend == null) {
            throw new BusinessException("没有可用的文件存储后端，请检查 open-loom.storage.type 配置");
        }
        return backend;
    }
}

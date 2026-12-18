package com.openloom.core.service.impl.file;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.ThreadUtils;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.service.file.storage.IStorageBackend;
import com.openloom.core.service.impl.file.storage.StorageRootResolver;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.Valid;

import java.util.HashMap;
import java.util.Map;

/**
 * 文件服务唯一实现（standalone/cluster 共用）：按 {@code open-loom.storage.type} 选择存储后端。
 */
@Slf4j
@Component
@Valid
public class DefaultFileService extends AbstractFileService implements IFileService {
    @Inject
    private StorageRootResolver rootResolver;

    private final Map<String, IStorageBackend> backends = new HashMap<>();

    @Init
    public void initBackends() {
        for (var backend : Solon.context().getBeansOfType(IStorageBackend.class)) {
            backends.put(backend.type(), backend);
        }
        if (!backends.containsKey(rootResolver.storageType())) {
            log.warn("未找到存储类型[{}]的实现，可用：{}，将使用 {}",
                    rootResolver.storageType(), backends.keySet(), IStorageBackend.TYPE_SHARED);
        }
        //集群启动存储校验放到后台，不阻塞启动（迁移/告警由日志呈现）
        ThreadUtils.run(this::checkClusterStorageOnStartup);
    }

    @Override
    protected IStorageBackend currentBackend() {
        var backend = backends.get(rootResolver.storageType());
        if (backend == null) {
            backend = backends.get(IStorageBackend.TYPE_SHARED);
        }
        if (backend == null) {
            throw new BusinessException("没有可用的文件存储后端，请检查 open-loom.storage.type 配置");
        }
        return backend;
    }

    @Override
    protected IStorageBackend backendOf(String storageType) {
        var backend = backends.get(storageType);
        if (backend == null) {
            throw new BusinessException("未配置存储类型[" + storageType + "]的后端，无法读取历史文件");
        }
        return backend;
    }
}

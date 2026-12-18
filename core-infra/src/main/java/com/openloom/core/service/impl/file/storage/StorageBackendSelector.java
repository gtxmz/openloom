package com.openloom.core.service.impl.file.storage;

import com.openloom.core.service.file.storage.IStorageBackend;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;

import java.util.HashMap;
import java.util.Map;

/**
 * 存储后端选择器：收集容器内全部 {@link IStorageBackend} 实现，按 {@link StorageRootResolver#storageType()}
 * 返回当前生效的后端（与文件服务同一口径），供插件资产分发等场景复用。
 */
@Component
@XSlf4j
public class StorageBackendSelector {
    private final Map<String, IStorageBackend> backends = new HashMap<>();

    @Inject
    private StorageRootResolver rootResolver;

    @Init
    public void init() {
        for (var backend : Solon.context().getBeansOfType(IStorageBackend.class)) {
            backends.put(backend.type(), backend);
        }
        log.info("存储后端已装载：{}，当前类型：{}", backends.keySet(), rootResolver.storageType());
    }

    /**
     * 当前生效的存储后端
     *
     * @return 存储后端
     * @throws IllegalStateException 配置的类型无对应实现
     */
    public IStorageBackend current() {
        return require(rootResolver.storageType());
    }

    /**
     * 按类型取存储后端
     *
     * @param type 后端类型
     * @return 存储后端
     * @throws IllegalStateException 该类型无对应实现
     */
    public IStorageBackend require(String type) {
        IStorageBackend backend = backends.get(type);
        if (backend == null) {
            throw new IllegalStateException("存储类型[" + type + "]没有对应的后端实现，已装载: " + backends.keySet());
        }
        return backend;
    }
}

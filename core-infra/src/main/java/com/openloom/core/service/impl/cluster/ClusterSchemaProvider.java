package com.openloom.core.service.impl.cluster;

import com.openloom.core.domain.cluster.SysJobFireEntity;
import com.openloom.core.domain.cluster.SysNodeEntity;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import org.noear.solon.annotation.Component;

/**
 * 集群协调表的启动同步清单：节点注册表与任务触发协调表，实体定义在 core-model；
 * 单机模式同样建表（无害），保证切换部署形态时结构一致
 */
@Component
public class ClusterSchemaProvider implements TableSyncProvider {
    /**
     * 启动同步的表清单（由 TableSchemaSyncInitializer 统一执行判存建表/补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysNodeEntity.class, SysJobFireEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }
}

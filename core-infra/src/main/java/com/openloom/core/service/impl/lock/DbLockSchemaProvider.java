package com.openloom.core.service.impl.lock;

import com.openloom.core.domain.lock.SysDbLockEntity;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import org.noear.solon.annotation.Component;

/**
 * 数据库行锁表的启动同步清单：实体定义在 core-model，启动时自动建表/补列
 */
@Component
public class DbLockSchemaProvider implements TableSyncProvider {
    /**
     * 启动同步的表清单（由 TableSchemaSyncInitializer 统一执行判存建表/补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysDbLockEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }
}

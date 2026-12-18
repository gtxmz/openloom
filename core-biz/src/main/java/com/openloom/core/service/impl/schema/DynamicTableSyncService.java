package com.openloom.core.service.impl.schema;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.core.service.schema.IDynamicTableSync;
import org.noear.solon.annotation.Component;

/**
 * {@link IDynamicTableSync} 实现：委派静态门面 {@link DynamicTableFacade}，
 * 供基础设施模块在编译期只依赖接口。
 */
@Component
public class DynamicTableSyncService implements IDynamicTableSync {

    @Override
    public boolean exists(EasyEntityQuery db, Class<?> entityType) {
        return DynamicTableFacade.exists(db, entityType);
    }

    @Override
    public void syncColumns(EasyEntityQuery db, Class<?> entityType) {
        DynamicTableFacade.syncColumns(db, entityType);
    }

    @Override
    public void syncIndexes(EasyEntityQuery db, Class<?> entityType) {
        DynamicTableFacade.syncIndexes(db, entityType);
    }

    @Override
    public String syncPrimaryKey(EasyEntityQuery db, Class<?> entityType) {
        return DynamicTableFacade.syncPrimaryKey(db, entityType);
    }

    @Override
    public void createTable(EasyEntityQuery db, Class<?> entityType) {
        DynamicTableFacade.createTable(db, entityType);
    }
}

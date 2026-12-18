package com.openloom.core.service.impl.plugin;

import com.openloom.core.domain.plugin.SysPluginEntity;
import com.openloom.core.domain.plugin.SysPluginNodeEntity;
import com.openloom.core.domain.plugin.SysPluginVersionEntity;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import org.noear.solon.annotation.Component;

/**
 * 插件三张表的启动同步清单：实体定义在 core-model，建表由核心启动流程统一执行
 */
@Component
public class PluginSchemaProvider implements TableSyncProvider {
    /**
     * 启动同步的表清单（由 TableSchemaSyncInitializer 统一执行判存建表/补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysPluginEntity.class, SysPluginVersionEntity.class, SysPluginNodeEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }
}

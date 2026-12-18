package com.openloom.core.service.plugin;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.core.domain.dict.SysDictEntity;
import com.openloom.core.domain.menu.SysMenuEntity;
import com.openloom.core.kernel.plugin.PluginLoadScope;
import com.openloom.core.service.impl.flow.FlowNodeHandler;
import com.openloom.core.service.impl.flow.FlowNodeRegistry;
import com.openloom.core.utils.DbUtils;
import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.NodeRegistry;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

/**
 * 插件扩展点注册器实现：把插件 start() 期间的注册请求转交给工作流/数据流节点注册表，
 * 并把插件产出的菜单/字典行标注归属插件；归属插件ID取自 {@link PluginLoadScope}。
 */
@Component
@Slf4j
public class PluginExtensionRegistrar implements IPluginExtensionRegistrar {
    @Inject
    private FlowNodeRegistry flowNodeRegistry;
    @Inject
    private NodeRegistry nodeRegistry;

    @Override
    public void registerFlowNode(FlowNodeHandler handler) {
        flowNodeRegistry.register(PluginLoadScope.requireCurrent(), handler);
    }

    @Override
    public void registerDataflowNode(NodeHandler handler) {
        nodeRegistry.register(PluginLoadScope.requireCurrent(), handler);
    }

    @Override
    public void registerMenu(Long menuId) {
        AssertUtils.notNull(menuId, "菜单ID不能为空");
        String pluginId = PluginLoadScope.requireCurrent();
        long rows = DbUtils.getEasyEntityQuery().updatable(SysMenuEntity.class)
                .where(m -> m.id().eq(menuId))
                .setColumns(m -> m.pluginId().set(pluginId))
                .executeRows();
        if (rows <= 0) {
            throw new BusinessException("菜单[" + menuId + "]不存在，无法登记为插件[" + pluginId + "]资产");
        }
        log.info("插件[{}]登记菜单[{}]", pluginId, menuId);
    }

    @Override
    public void registerDict(Long dictId) {
        AssertUtils.notNull(dictId, "字典ID不能为空");
        String pluginId = PluginLoadScope.requireCurrent();
        long rows = DbUtils.getEasyEntityQuery().updatable(SysDictEntity.class)
                .where(d -> d.id().eq(dictId))
                .setColumns(d -> d.pluginId().set(pluginId))
                .executeRows();
        if (rows <= 0) {
            throw new BusinessException("字典[" + dictId + "]不存在，无法登记为插件[" + pluginId + "]资产");
        }
        log.info("插件[{}]登记字典[{}]", pluginId, dictId);
    }

    @Override
    public void unregister(String pluginId) {
        if (pluginId == null || pluginId.isBlank()) {
            return;
        }
        flowNodeRegistry.unregisterOwner(pluginId);
        nodeRegistry.unregisterOwner(pluginId);
        log.info("已注销插件[{}]注册的全部扩展点", pluginId);
    }
}

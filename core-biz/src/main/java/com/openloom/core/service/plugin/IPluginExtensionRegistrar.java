package com.openloom.core.service.plugin;

import com.openloom.core.service.impl.flow.FlowNodeHandler;
import com.openloom.dataflow.engine.node.NodeHandler;

/**
 * 插件扩展点注册器：插件在 {@code start()} 期间调用本接口注册工作流/数据流节点，
 * 并登记插件产出的菜单与字典的归属。
 * <p>归属插件ID由加载作用域（{@code PluginLoadScope}）提供，插件实现无需也不应自行声明归属；
 * 不在加载作用域内调用会直接失败，避免宿主自身误用或插件在 start 之外注册导致无法注销。</p>
 * <p>插件停用/卸载/升级时由管理器按 pluginId 统一注销它注册的全部扩展点；卸载前按 pluginId
 * 检查其菜单/字典是否仍被授权或引用，命中则阻断卸载。</p>
 */
public interface IPluginExtensionRegistrar {
    /**
     * 注册工作流节点处理器（类型必须使用 {@code biz:} 前缀）
     *
     * @param handler 节点处理器
     */
    void registerFlowNode(FlowNodeHandler handler);

    /**
     * 注册数据流节点处理器（类型必须使用 {@code biz:} 前缀）
     *
     * @param handler 节点处理器
     */
    void registerDataflowNode(NodeHandler handler);

    /**
     * 登记菜单归属当前插件（菜单行须已存在）
     *
     * @param menuId 菜单ID
     */
    void registerMenu(Long menuId);

    /**
     * 登记字典归属当前插件（字典行须已存在）
     *
     * @param dictId 字典ID
     */
    void registerDict(Long dictId);

    /**
     * 注销指定插件注册的全部扩展点
     *
     * @param pluginId 插件ID
     */
    void unregister(String pluginId);
}

package com.openloom.core.domain.plugin;

/**
 * 插件在单个节点上的实况状态：各节点只写自己的行，任何节点失败都不回写全局期望态。
 * <p>流转主线：PENDING → DOWNLOADED → ACTIVE；升级预铺进入 LOADED；停用经 DRAINING → UNLOADED；
 * 资产缺失或加载失败置 FAILED/MISSING，由对账自愈。</p>
 */
public enum PluginNodeState {
    /**
     * 期望加载但资产尚未落本地
     */
    PENDING,
    /**
     * 资产已就绪（共享卷可读或已下载到本地缓存），尚未加载
     */
    DOWNLOADED,
    /**
     * 已加载（升级"先铺后切"阶段的新版本，尚未对外服务）
     */
    LOADED,
    /**
     * 已加载并激活，对外提供服务
     */
    ACTIVE,
    /**
     * 排空中：路由已摘除，等待在途请求结束
     */
    DRAINING,
    /**
     * 本节点处理失败（只影响本节点）
     */
    FAILED,
    /**
     * 资产缺失（如本地文件被删），等待对账重新铺放
     */
    MISSING,
    /**
     * 已卸载
     */
    UNLOADED
}

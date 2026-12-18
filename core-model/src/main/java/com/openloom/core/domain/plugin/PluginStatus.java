package com.openloom.core.domain.plugin;

/**
 * 插件主状态：描述插件在本平台期望态与最近一次操作结果的组合
 */
public enum PluginStatus {
    /**
     * 已安装未启用
     */
    INSTALLED,
    /**
     * 已启用（当前节点已加载）
     */
    ENABLED,
    /**
     * 已停用（jar 保留）
     */
    DISABLED,
    /**
     * 升级中（进程中断则该状态视为升级失败，启动时回退旧版本）
     */
    UPGRADING,
    /**
     * 最近一次启用/升级失败
     */
    FAILED,
    /**
     * 已卸载（版本行保留账本，可重新安装）
     */
    UNINSTALLED
}

package com.openloom.core.domain.plugin;

/**
 * 插件版本行状态（版本账本，不做物理删除）
 */
public enum PluginVersionStatus {
    /**
     * 已上传未激活
     */
    INSTALLED,
    /**
     * 当前激活版本
     */
    ACTIVE,
    /**
     * 被更高版本取代（jar 可由清理任务回收）
     */
    SUPERSEDED,
    /**
     * 启用失败
     */
    FAILED,
    /**
     * 已随插件卸载移除（jar 可由清理任务回收）
     */
    REMOVED
}

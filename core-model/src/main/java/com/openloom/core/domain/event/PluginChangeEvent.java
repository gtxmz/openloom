package com.openloom.core.domain.event;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * 插件变更事件：仅用于唤醒各节点执行对账（DB 期望态是唯一真相）。
 * <p>集群下经事件总线跨节点广播；消费者恒以 {@code reconcile(pluginId)} 处理，天然幂等，
 * 事件丢失由启动全量对账与定时对账兜底收敛。</p>
 *
 * @param eventId       事件ID（排障用）
 * @param pluginId      插件ID
 * @param action        变更动作（见 ACTION_* 常量）
 * @param targetVersion 目标版本（安装/升级/回滚时非空）
 * @param epoch         发布时的选举纪元
 */
public record PluginChangeEvent(@NonNull String eventId, @NonNull String pluginId, @NonNull String action,
                                @Nullable String targetVersion, @Nullable Long epoch) {
    /**
     * 安装/升级：目标版本已铺放，各节点预铺（下载）并等待切换
     */
    public static final String ACTION_INSTALL = "INSTALL";
    /**
     * 升级准备：目标版本已写入版本账本，各节点预铺资产（不切换运行版本）
     */
    public static final String ACTION_PREPARE = "PREPARE";
    /**
     * 启用期望态
     */
    public static final String ACTION_ENABLE = "ENABLE";
    /**
     * 停用期望态
     */
    public static final String ACTION_DISABLE = "DISABLE";
    /**
     * 卸载期望态
     */
    public static final String ACTION_UNINSTALL = "UNINSTALL";
    /**
     * 回滚到指定版本
     */
    public static final String ACTION_ROLLBACK = "ROLLBACK";
    /**
     * 版本已切换，各节点激活
     */
    public static final String ACTION_ACTIVATE = "ACTIVATE";
    /**
     * 定时对账唤醒
     */
    public static final String ACTION_RECONCILE = "RECONCILE";
}

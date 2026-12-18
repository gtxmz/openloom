package com.openloom.core.domain.plugin;

import lombok.Data;

import java.util.List;

/**
 * 插件升级准备状态：期望激活版本与各节点预铺进度（升级「先铺后切」的阶段查询）。
 */
@Data
public class PluginPrepareStatusDTO {
    /**
     * 插件ID
     */
    private String pluginId;
    /**
     * 当前全局激活版本
     */
    private String activeVersion;
    /**
     * 待切换的期望版本（无升级进行中时为空）
     */
    private String expectedVersion;
    /**
     * 是否处于升级准备阶段
     */
    private Boolean preparing;
    /**
     * 全部在线节点是否已铺好期望版本
     */
    private Boolean prepared;
    /**
     * 各节点实况
     */
    private List<PluginNodeDTO> nodes;
}

package com.openloom.core.domain.plugin;

import com.easy.query.core.annotation.ColumnIgnore;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 插件节点矩阵行：某插件在某节点上的实况（管理端展示）。
 */
@Data
public class PluginNodeDTO {
    /**
     * 节点ID
     */
    private String nodeId;
    /**
     * 本节点铺放/加载的版本号
     */
    private String version;
    /**
     * 实况状态
     */
    private PluginNodeState state;
    /**
     * 最近失败原因
     */
    private String lastError;
    /**
     * 最近一次实况上报时间
     */
    private LocalDateTime heartbeatTime;
    /**
     * 节点当前是否在线（来自节点注册表，非库字段）
     */
    @ColumnIgnore
    private Boolean online;
}

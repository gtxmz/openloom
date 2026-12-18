package com.openloom.core.domain.plugin;

import com.easy.query.core.annotation.ColumnIgnore;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 插件列表行：管理端列表展示
 */
@Data
public class PluginListDTO {
    /**
     * 主键ID
     */
    private Long id;
    /**
     * 插件ID
     */
    private String pluginId;
    /**
     * 插件名称
     */
    private String name;
    /**
     * 插件描述
     */
    private String description;
    /**
     * 插件作者
     */
    private String author;
    /**
     * 当前选定版本号
     */
    private String activeVersion;
    /**
     * 主状态
     */
    private PluginStatus status;
    /**
     * 运行时期望态
     */
    private Boolean enabled;
    /**
     * 最近失败原因
     */
    private String lastError;
    /**
     * 最近安装时间
     */
    private LocalDateTime installedTime;
    /**
     * 最近启用时间
     */
    private LocalDateTime enabledTime;
    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
    /**
     * 本节点运行时是否已加载（非库字段，集群下区分期望态与实际态）
     */
    @ColumnIgnore
    private Boolean loaded;
}

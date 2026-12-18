package com.openloom.core.domain.plugin;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 插件版本行：管理端版本历史展示
 */
@Data
public class PluginVersionDTO {
    /**
     * 主键ID
     */
    private Long id;
    /**
     * 插件ID
     */
    private String pluginId;
    /**
     * 版本号
     */
    private String version;
    /**
     * jar 文件名
     */
    private String jarName;
    /**
     * SHA-256
     */
    private String sha256;
    /**
     * jar 字节数
     */
    private Long size;
    /**
     * 版本行状态
     */
    private PluginVersionStatus status;
    /**
     * solon.plugin 声明的启动类全名
     */
    private String pluginClasses;
    /**
     * 安装时间
     */
    private LocalDateTime installTime;
    /**
     * 激活时间
     */
    private LocalDateTime activeTime;
    /**
     * 移除时间
     */
    private LocalDateTime removeTime;
    /**
     * 最近一次失败原因
     */
    private String lastError;
}

package com.openloom.core.domain.plugin;

import lombok.Data;

/**
 * 插件上传预览：仅解析 jar 元信息，不落盘不落库
 */
@Data
public class PluginPreviewDTO {
    /**
     * 插件ID
     */
    private String pluginId;
    /**
     * 插件名称
     */
    private String name;
    /**
     * 上传 jar 的版本号
     */
    private String version;
    /**
     * 插件作者
     */
    private String author;
    /**
     * 插件描述
     */
    private String description;
    /**
     * 上传字节的 SHA-256
     */
    private String sha256;
    /**
     * 上传字节数
     */
    private Long size;
    /**
     * 当前激活版本（未安装过则为空）
     */
    private String currentVersion;
    /**
     * 是否允许安装：版本合法且高于当前激活版本（未安装过则为 true）
     */
    private boolean canUpgrade;
    /**
     * 不可安装原因（canUpgrade=false 时有值）
     */
    private String reason;
}

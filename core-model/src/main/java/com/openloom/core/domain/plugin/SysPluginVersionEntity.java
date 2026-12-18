package com.openloom.core.domain.plugin;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.domain.plugin.proxy.SysPluginVersionEntityProxy;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 插件版本账本：每个插件每个上传版本一行，记录 jar 路径与校验信息；卸载不删行
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_plugin_version", comment = "插件版本")
@TableIndex(name = "uk_plugin_version", fields = {"pluginId", "version"}, unique = true, comment = "插件ID+版本号唯一")
@EasyAlias("pluginVersion")
@EntityFileProxy
@FieldNameConstants
public class SysPluginVersionEntity extends Entity implements ProxyEntityAvailable<SysPluginVersionEntity, SysPluginVersionEntityProxy> {
    /**
     * 插件ID
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "插件ID")
    private String pluginId;
    /**
     * 版本号（MAJOR.MINOR.PATCH[-QUALIFIER]）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 32, comment = "版本号")
    private String version;
    /**
     * jar 相对插件根目录的路径：{pluginId}/{version}/{pluginId}-{version}.jar
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 255, comment = "jar相对插件根目录的路径")
    private String jarPath;
    /**
     * 统一存储键（plugins/{pluginId}/{version}/{jarName}）：shared/s3 后端据此定位资产
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 512, comment = "统一存储键")
    private String storageKey;
    /**
     * jar 文件名
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 255, comment = "jar文件名")
    private String jarName;
    /**
     * 上传字节的 SHA-256，加载前复核
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "SHA-256")
    private String sha256;
    /**
     * jar 字节数
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "jar字节数")
    private Long size;
    /**
     * 版本行状态
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "版本行状态")
    private PluginVersionStatus status;
    /**
     * solon.plugin 声明的启动类全名
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "solon.plugin启动类")
    private String pluginClasses;
    /**
     * 安装时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "安装时间")
    private LocalDateTime installTime;
    /**
     * 激活时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "激活时间")
    private LocalDateTime activeTime;
    /**
     * 移除时间（被取代或随插件卸载）
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "移除时间")
    private LocalDateTime removeTime;
    /**
     * 最近一次失败原因
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "最近失败原因")
    private String lastError;

    /**
     * 转为版本 DTO
     *
     * @return 版本 DTO
     */
    public PluginVersionDTO toVo() {
        return BeanUtils.copyProperties(this, PluginVersionDTO.class);
    }
}

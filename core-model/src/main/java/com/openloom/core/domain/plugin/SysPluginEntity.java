package com.openloom.core.domain.plugin;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.domain.plugin.proxy.SysPluginEntityProxy;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 插件主表：每个插件一行，记录期望态与当前激活版本；卸载只改状态，不做物理删除
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_plugin", comment = "插件")
@TableIndex(name = "uk_plugin_id", fields = {"pluginId"}, unique = true, comment = "插件ID唯一（业务主键）")
@EasyAlias("plugin")
@EntityFileProxy
@FieldNameConstants
public class SysPluginEntity extends Entity implements ProxyEntityAvailable<SysPluginEntity, SysPluginEntityProxy> {
    /**
     * 插件ID（业务主键，来自 plugin-info.properties 的 plugin.id）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "插件ID")
    private String pluginId;
    /**
     * 插件名称
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "插件名称")
    private String name;
    /**
     * 插件描述
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "插件描述")
    private String description;
    /**
     * 插件作者
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "插件作者")
    private String author;
    /**
     * 当前选定版本号
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 32, comment = "当前选定版本号")
    private String activeVersion;
    /**
     * 升级期望版本号：先铺后切期间各节点预铺的目标版本（与 activeVersion 不同即为升级中）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 32, comment = "升级期望版本号（先铺后切目标）")
    private String expectedVersion;
    /**
     * 最近一次回滚的来源版本号
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 32, comment = "回滚来源版本号")
    private String rollbackFrom;
    /**
     * 当前选定版本行ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "当前选定版本行ID")
    private Long activeVersionId;
    /**
     * 主状态
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "主状态")
    private PluginStatus status;
    /**
     * 运行时期望态：重启恢复依据（true 表示启动后应加载 activeVersion）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "运行时期望态（重启恢复依据）")
    private Boolean enabled;
    /**
     * 最近一次失败原因
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "最近失败原因")
    private String lastError;
    /**
     * 插件登记的节点类型（JSON 数组，运行时注册成功后回写；供卸载引用检查，插件未加载时仍可判定）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "登记节点类型（JSON数组）")
    private String nodeTypes;
    /**
     * 最近安装时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "最近安装时间")
    private LocalDateTime installedTime;
    /**
     * 最近启用时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "最近启用时间")
    private LocalDateTime enabledTime;

    /**
     * 转为列表 DTO
     *
     * @return 插件列表 DTO
     */
    public PluginListDTO toVo() {
        return BeanUtils.copyProperties(this, PluginListDTO.class);
    }
}

package com.openloom.core.domain.plugin;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.domain.plugin.proxy.SysPluginNodeEntityProxy;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 插件节点实况表：一行代表「某插件在某节点上的实际状态」。
 * <p>唯一键 (pluginId, nodeId)；各节点只写自己的行，节点失败绝不改全局期望态（sys_plugin）。</p>
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_plugin_node", comment = "插件节点实况")
@TableIndex(name = "uk_plugin_node", fields = {"pluginId", "nodeId"}, unique = true,
        comment = "同一插件同一节点唯一")
@TableIndex(name = "idx_plugin_node_state", fields = {"state", "heartbeatTime"},
        comment = "按状态与心跳扫描对账")
@EasyAlias("pluginNode")
@EntityFileProxy
@FieldNameConstants
public class SysPluginNodeEntity extends Entity implements ProxyEntityAvailable<SysPluginNodeEntity, SysPluginNodeEntityProxy> {
    /**
     * 插件ID
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, notNull = BoolDefault.TRUE, comment = "插件ID")
    private String pluginId;
    /**
     * 节点ID
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, notNull = BoolDefault.TRUE, comment = "节点ID")
    private String nodeId;
    /**
     * 本节点已铺放/加载的版本号
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 32, comment = "本节点版本号")
    private String version;
    /**
     * 实况状态
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, notNull = BoolDefault.TRUE,
            defaultValue = "'PENDING'", comment = "实况状态")
    private PluginNodeState state;
    /**
     * 最近一次失败原因
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "最近失败原因")
    private String lastError;
    /**
     * 最近一次实况上报时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "实况上报时间")
    private LocalDateTime heartbeatTime;
    /**
     * 上报时的选举纪元（fencing）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "选举纪元")
    private Long fencingEpoch;

    /**
     * 转为节点矩阵行
     *
     * @return 节点 DTO
     */
    public PluginNodeDTO toVo() {
        return BeanUtils.copyProperties(this, PluginNodeDTO.class);
    }
}

package com.openloom.core.domain.cluster;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.cluster.proxy.SysNodeEntityProxy;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;

/**
 * 集群节点表：每个节点一行，记录对外地址、主从角色与心跳时间；心跳过期即视为离线
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_node", comment = "集群节点")
@TableIndex(name = "uk_node_id", fields = {"nodeId"}, unique = true, comment = "节点ID唯一")
@EasyAlias("node")
@EntityFileProxy
@FieldNameConstants
public class SysNodeEntity extends Entity implements ProxyEntityAvailable<SysNodeEntity, SysNodeEntityProxy> {
    /**
     * 节点ID（集群内唯一）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "节点ID")
    private String nodeId;
    /**
     * 对外服务地址（protocol://host:port），供非 leader 节点透明转发
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 255, comment = "对外服务地址")
    private String advertiseUrl;
    /**
     * 主机地址
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 128, comment = "主机地址")
    private String host;
    /**
     * 服务端口
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "服务端口")
    private Integer port;
    /**
     * 主从角色
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "主从角色")
    private NodeRole role;
    /**
     * 最近任期号（按长整型存储）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "最近任期号")
    private Long epoch;
    /**
     * 节点状态
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "节点状态")
    private NodeStatus status;
    /**
     * 最近心跳时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "最近心跳时间")
    private LocalDateTime heartbeatTime;
    /**
     * 启动时间
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "启动时间")
    private LocalDateTime startTime;
    /**
     * 应用版本
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 32, comment = "应用版本")
    private String version;
}

package com.openloom.core.domain.mcp;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.domain.mcp.proxy.SysMcpKeyToolEntityProxy;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * MCP 密钥-工具授权：一条记录表示某密钥可调用某工具。
 * <p>应用层唯一（密钥ID + 工具ID），保存时先删后插；服务ID冗余存储，供按服务统计密钥数</p>
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_mcp_key_tool", comment = "MCP密钥工具授权")
@TableIndex(name = "idx_mcp_key_tool_key", fields = {"keyId"}, comment = "按密钥取授权工具清单")
@TableIndex(name = "idx_mcp_key_tool_server", fields = {"serverId"}, comment = "按服务统计授权密钥数")
@TableIndex(name = "idx_mcp_key_tool_tool", fields = {"toolId"}, comment = "工具删除时清理授权")
@EasyAlias("mcpKeyTool")
@EntityFileProxy
@FieldNameConstants
public class SysMcpKeyToolEntity extends Entity implements ProxyEntityAvailable<SysMcpKeyToolEntity, SysMcpKeyToolEntityProxy> {
    /**
     * 密钥ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "密钥ID")
    private Long keyId;
    /**
     * 所属MCP服务ID（冗余，供按服务统计）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属MCP服务ID")
    private Long serverId;
    /**
     * 工具ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "工具ID")
    private Long toolId;
}
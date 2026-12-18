package com.openloom.core.domain.mcp;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.domain.mcp.proxy.SysMcpServerEntityProxy;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * MCP（Model Context Protocol）服务：一组对外暴露的工具的接入单元，
 * 端点地址由服务键决定（{@code /mcp/{serverKey}}），鉴权走绑定的 API 密钥
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_mcp_server", comment = "MCP服务")
@TableIndex(name = "idx_mcp_server_key", fields = {"serverKey"}, comment = "按服务键取服务（端点解析热路径）")
@EasyAlias("mcpServer")
@EntityFileProxy
@FieldNameConstants
public class SysMcpServerEntity extends Entity implements ProxyEntityAvailable<SysMcpServerEntity, SysMcpServerEntityProxy> {
    /**
     * 服务键（URL 路径段，客户端接入地址 {@code /api/mcp/{serverKey}}）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "服务键（URL路径段）")
    private String serverKey;
    /**
     * 服务名称
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "服务名称")
    private String name;
    /**
     * 备注说明
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 255, comment = "备注说明")
    private String remark;
    /**
     * 是否启用（停用后端点返回服务不可用）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用")
    private Boolean enable;
    /**
     * 是否对内供给平台 AI（默认否；开启后该服务的工具才进入平台内模型的工具列表）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否对内供给平台AI（默认否）")
    private Boolean aiEnabled;
    /**
     * 工具名前缀（空=不加前缀；配置后工具对外名称统一加前缀，避免跨服务同名冲突）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 50, comment = "工具名前缀（空=不加前缀）")
    private String toolNamePrefix;

    /**
     * 转为 DTO
     *
     * @return 服务 DTO
     */
    public SysMcpServerDTO toVo() {
        return BeanUtils.copyProperties(this, SysMcpServerDTO.class);
    }
}
package com.openloom.core.domain.mcp;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.domain.mcp.proxy.SysMcpKeyEntityProxy;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.time.LocalDateTime;
import java.util.List;

/**
 * MCP 密钥：客户端调用 MCP 端点时使用的凭据，与令牌管理（sys_token）完全解耦。
 * <p>归属账号只作为租户、数据权限与审计的身份锚点，不要求该账号持有令牌；
 * 密钥能访问哪些工具由 {@link SysMcpKeyToolEntity} 授权清单决定。环境本地资源，不参与配置同步</p>
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_mcp_key", comment = "MCP密钥")
@TableIndex(name = "idx_mcp_key_access", fields = {"accessKey"}, comment = "按密钥凭据定位（端点鉴权热路径）")
@TableIndex(name = "idx_mcp_key_user", fields = {"userId"}, comment = "按归属账号检索密钥")
@EasyAlias("mcpKey")
@EntityFileProxy
@FieldNameConstants
public class SysMcpKeyEntity extends Entity implements ProxyEntityAvailable<SysMcpKeyEntity, SysMcpKeyEntityProxy> {
    /**
     * 密钥名称（应用层唯一，忽略已删除行）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "密钥名称")
    private String name;
    /**
     * 密钥凭据摘要（sha256，生成后不可修改，明文仅创建时返回一次）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 64, comment = "密钥凭据摘要")
    private String accessKey;
    /**
     * 归属账号ID（租户、数据权限与日志归属的身份锚点）
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "归属账号ID")
    private Long userId;
    /**
     * 允许访问的IP列表（空=不限）
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "允许访问的IP列表（空=不限）")
    private List<String> allowedIpList;
    /**
     * 过期时间（空=长期有效）
     */
    @TableColumn(kind = DynamicColumnKind.DATETIME, comment = "过期时间（空=长期有效）")
    private LocalDateTime overdueTime;
    /**
     * 是否启用（停用后端点鉴权直接拒绝）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用")
    private Boolean enable;
    /**
     * 备注
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 255, comment = "备注")
    private String remark;

    /**
     * 转为 DTO
     *
     * @return 密钥 DTO
     */
    public McpKeyDTO toVo() {
        return BeanUtils.copyProperties(this, McpKeyDTO.class);
    }
}
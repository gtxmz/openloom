package com.openloom.core.domain.mcp;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.domain.mcp.proxy.SysMcpToolEntityProxy;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * MCP 工具：把一条已发布的动态接口登记为某个 MCP 服务可调用的工具，
 * 调用时复用动态接口的执行语义（鉴权、平台写保护、三类执行器）
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_mcp_tool", comment = "MCP工具（绑定动态接口）")
@TableIndex(name = "idx_mcp_tool_server", fields = {"serverId"}, comment = "按服务取工具清单")
@TableIndex(name = "idx_mcp_tool_api", fields = {"apiId"}, comment = "按动态接口反查挂载的工具")
@EasyAlias("mcpTool")
@EntityFileProxy
@FieldNameConstants
public class SysMcpToolEntity extends Entity implements ProxyEntityAvailable<SysMcpToolEntity, SysMcpToolEntityProxy> {
    /**
     * 所属 MCP 服务ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "所属MCP服务ID")
    private Long serverId;
    /**
     * 绑定的动态接口ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "绑定的动态接口ID")
    private Long apiId;
    /**
     * 工具名（服务内唯一；对外名称=服务前缀+工具名）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "工具名（服务内唯一）")
    private String toolName;
    /**
     * 工具标题（供客户端展示）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "工具标题")
    private String title;
    /**
     * 工具说明（进 MCP inputSchema 的工具描述，供模型判断何时调用）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 500, comment = "工具说明")
    private String description;
    /**
     * 是否只读（默认是；只读工具拒绝执行被判定的写操作）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否只读（默认是）")
    private Boolean readonly;
    /**
     * 单次调用最大返回行数（仅约束列表类结果）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "单次调用最大返回行数")
    private Integer maxRows;
    /**
     * 调用超时秒数（空=按接口配置与平台上限取较小值）
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "调用超时秒数（空=取接口配置与平台上限的较小值）")
    private Integer timeout;
    /**
     * 排序号
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "排序号")
    private Integer sort;
    /**
     * 是否启用（停用后不出现在 tools/list）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用")
    private Boolean enable;

    /**
     * 转为 DTO
     *
     * @return 工具 DTO
     */
    public SysMcpToolDTO toVo() {
        return BeanUtils.copyProperties(this, SysMcpToolDTO.class);
    }
}
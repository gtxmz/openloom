package com.openloom.core.domain.mcp;

import lombok.Data;

import java.util.List;

/**
 * MCP 密钥授权树：服务为父节点，工具为子节点，供前端勾选授权范围
 */
@Data
public class McpKeyGrantTreeDTO {
    /**
     * 服务ID
     */
    private Long serverId;
    /**
     * 服务键
     */
    private String serverKey;
    /**
     * 服务名称
     */
    private String name;
    /**
     * 服务下的工具清单
     */
    private List<McpKeyGrantToolDTO> tools;
}
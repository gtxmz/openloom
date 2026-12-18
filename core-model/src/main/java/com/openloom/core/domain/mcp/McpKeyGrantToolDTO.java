package com.openloom.core.domain.mcp;

import lombok.Data;

/**
 * MCP 密钥授权树节点：工具对外名称与服务前缀已拼接，published 标记绑定接口是否处于发布状态
 */
@Data
public class McpKeyGrantToolDTO {
    /**
     * 工具ID
     */
    private Long id;
    /**
     * 工具名（服务内名称）
     */
    private String toolName;
    /**
     * 对外工具名（服务前缀 + 工具名）
     */
    private String externalName;
    /**
     * 绑定接口是否已发布且在启用状态（未发布不可授权）
     */
    private Boolean published;
}
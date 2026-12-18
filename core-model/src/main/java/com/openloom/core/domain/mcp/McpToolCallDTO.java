package com.openloom.core.domain.mcp;

import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;

import java.util.Map;

/**
 * MCP 工具试调请求（管理端 /mcpApi/tools/call）
 */
@Data
public class McpToolCallDTO {
    /**
     * 服务键
     */
    @NotBlank(message = "服务键不能为空")
    private String serverKey;
    /**
     * 工具对外名称（含服务前缀）
     */
    @NotBlank(message = "工具名不能为空")
    private String toolName;
    /**
     * 工具参数（对齐 MCP tools/call 的 arguments 对象）
     */
    private Map<String, Object> arguments;
}
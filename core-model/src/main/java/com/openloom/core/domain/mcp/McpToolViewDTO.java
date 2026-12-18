package com.openloom.core.domain.mcp;

import lombok.Data;

import java.util.Map;

/**
 * MCP 工具视图：对齐 MCP 协议 tools/list 的单个工具结构（管理态试调与模型注入共用）
 */
@Data
public class McpToolViewDTO {
    /**
     * 工具对外名称（含服务前缀）
     */
    private String name;
    /**
     * 工具标题
     */
    private String title;
    /**
     * 工具说明
     */
    private String description;
    /**
     * 入参 JSON Schema（properties/required；来自动态接口的入参定义）
     */
    private Map<String, Object> inputSchema;
    /**
     * 所属服务键（管理态试调返回，协议响应不下发）
     */
    private String serverKey;
    /**
     * 是否只读
     */
    private Boolean readonly;
}
package com.openloom.core.domain.dyapi;

/**
 * 动态接口来源
 */
public enum DyApiOriginEnum {
    /**
     * 动态接口（在动态接口菜单中维护，可被外部 HTTP 路径调用）
     */
    HTTP,
    /**
     * MCP 服务内建接口（在 MCP 工具挂载时创建，只能由 MCP 调用，不可被外部 HTTP 路径访问）
     */
    MCP
}
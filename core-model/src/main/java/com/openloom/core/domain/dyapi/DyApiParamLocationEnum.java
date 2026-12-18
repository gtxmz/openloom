package com.openloom.core.domain.dyapi;

/**
 * 动态接口入参的传递位置（HTTP 调试与 MCP arguments 桥接共用）
 */
public enum DyApiParamLocationEnum {
    /**
     * URL 查询参数（默认；MCP 调用时并入 query）
     */
    QUERY,
    /**
     * 请求体（MCP 调用时并入 body 与 jsonBody）
     */
    BODY,
    /**
     * 请求头（MCP 调用时并入 header）
     */
    HEADER
}